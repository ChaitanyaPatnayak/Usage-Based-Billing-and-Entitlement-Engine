package com.billingengine.wallet.service;

import com.billingengine.application.service.ApplicationService;
import com.billingengine.common.exception.BillingException;
import com.billingengine.wallet.dto.WalletDtos.CreditWalletRequest;
import com.billingengine.wallet.dto.WalletDtos.WalletCreditResponse;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class WalletCoordinator {

    private static final int MAX_LOCK_RETRIES = 3;

    private final ApplicationService applicationService;
    private final PrepaidWalletService walletService;

    public WalletCoordinator(ApplicationService applicationService, PrepaidWalletService walletService) {
        this.applicationService = applicationService;
        this.walletService = walletService;
    }

    public WalletCreditResponse grantOrAdjustByDeveloper(UUID developerId, UUID appId, UUID customerId, CreditWalletRequest request) {
        applicationService.getOwnedApplication(developerId, appId);
        return executeIdempotentEntry(appId, customerId, "DEVELOPER", developerId.toString(), request, "MANUAL_GRANT", null);
    }

    public WalletCreditResponse executeIdempotentEntry(UUID appId, UUID customerId, String actorType, String actorId,
                                                       CreditWalletRequest request, String referenceType, UUID referenceId) {
        for (int attempt = 1; attempt <= MAX_LOCK_RETRIES; attempt++) {
            try {
                return walletService.applyWalletEntryInNewTx(appId, customerId, actorType, actorId, request, referenceType, referenceId);
            } catch (DataIntegrityViolationException ex) {
                if (isIdempotencyConstraintViolation(ex)) {
                    return walletService.findDuplicateEntryAfterConflict(appId, customerId, request);
                }
                throw ex;
            } catch (PessimisticLockingFailureException ex) {
                if (attempt == MAX_LOCK_RETRIES) {
                    throw BillingException.conflict("LOCK_CONTENTION", "Concurrent wallet lock contention; please retry");
                }
                sleepJitter();
            }
        }
        throw BillingException.conflict("LOCK_CONTENTION", "Concurrent wallet lock contention; please retry");
    }

    private boolean isIdempotencyConstraintViolation(DataIntegrityViolationException ex) {
        Throwable cause = ex;
        while (cause != null) {
            String msg = cause.getMessage();
            if (msg != null && (msg.contains("uq_wallet_tx_app_idemp") || msg.contains("23505"))) {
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
