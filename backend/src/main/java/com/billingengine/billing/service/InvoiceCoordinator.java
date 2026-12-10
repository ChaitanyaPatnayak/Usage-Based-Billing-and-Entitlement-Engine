package com.billingengine.billing.service;

import com.billingengine.billing.dto.InvoiceDtos.GenerateInvoiceRequest;
import com.billingengine.billing.dto.InvoiceDtos.InvoiceResponse;
import com.billingengine.common.exception.BillingException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class InvoiceCoordinator {

    private static final int MAX_LOCK_RETRIES = 3;

    private final InvoiceTxService txService;

    public InvoiceCoordinator(InvoiceTxService txService) {
        this.txService = txService;
    }

    public InvoiceResponse generateInvoice(UUID developerId, UUID appId, UUID customerId, GenerateInvoiceRequest req) {
        for (int attempt = 1; attempt <= MAX_LOCK_RETRIES; attempt++) {
            try {
                return txService.generateInNewTx(developerId, appId, customerId, req);
            } catch (DataIntegrityViolationException ex) {
                if (isPeriodUniqueViolation(ex)) {
                    return txService.findExistingForPeriod(appId, customerId, req);
                }
                throw ex;
            } catch (PessimisticLockingFailureException ex) {
                if (attempt == MAX_LOCK_RETRIES) {
                    throw BillingException.conflict("LOCK_CONTENTION", "Concurrent invoice lock contention; please retry");
                }
                sleepJitter();
            }
        }
        throw BillingException.conflict("LOCK_CONTENTION", "Concurrent invoice lock contention; please retry");
    }

    private boolean isPeriodUniqueViolation(DataIntegrityViolationException ex) {
        Throwable cause = ex;
        while (cause != null) {
            String msg = cause.getMessage();
            if (msg != null && (msg.contains("uq_invoices_sub_period") || msg.contains("23505"))) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private void sleepJitter() {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(25, 100));
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }
}
