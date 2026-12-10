package com.billingengine.quota.service;

import com.billingengine.common.exception.BillingException;
import com.billingengine.quota.dto.QuotaDtos.AuthorizeAndConsumeRequest;
import com.billingengine.quota.dto.QuotaDtos.AuthorizeAndConsumeResponse;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class QuotaEnforcementCoordinator {

    private static final int MAX_LOCK_RETRIES = 3;

    private final QuotaEnforcementTxService txService;

    public QuotaEnforcementCoordinator(QuotaEnforcementTxService txService) {
        this.txService = txService;
    }

    public AuthorizeAndConsumeResponse authorizeAndConsume(UUID appId, AuthorizeAndConsumeRequest request) {
        for (int attempt = 1; attempt <= MAX_LOCK_RETRIES; attempt++) {
            try {
                return txService.authorizeInNewTx(appId, request);
            } catch (DataIntegrityViolationException ex) {
                if (isIdempotencyConstraintViolation(ex)) {
                    return txService.findDuplicateAfterConflict(appId, request);
                }
                throw ex;
            } catch (PessimisticLockingFailureException ex) {
                if (attempt == MAX_LOCK_RETRIES) {
                    throw BillingException.conflict("LOCK_CONTENTION", "Concurrent lock contention; please retry");
                }
                sleepJitter();
            }
        }
        throw BillingException.conflict("LOCK_CONTENTION", "Concurrent lock contention; please retry");
    }

    private boolean isIdempotencyConstraintViolation(DataIntegrityViolationException ex) {
        Throwable cause = ex;
        while (cause != null) {
            String msg = cause.getMessage();
            if (msg != null && (msg.contains("uq_usage_events_app_idemp") || msg.contains("23505"))) {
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
