package com.billingengine.quota.service;

import com.billingengine.common.exception.BillingException;
import com.billingengine.quota.dto.QuotaDtos.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class ReservationCoordinator {

    private static final int MAX_LOCK_RETRIES = 3;

    private final ReservationTxService txService;

    public ReservationCoordinator(ReservationTxService txService) {
        this.txService = txService;
    }

    public ReservationResponse reserve(UUID appId, CreateReservationRequest request) {
        for (int attempt = 1; attempt <= MAX_LOCK_RETRIES; attempt++) {
            try {
                return txService.reserveInNewTx(appId, request);
            } catch (DataIntegrityViolationException ex) {
                if (isConstraintViolation(ex, "uq_res_app_idemp")) {
                    return txService.findDuplicateReservationAfterConflict(appId, request);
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

    public ReservationResponse commit(UUID appId, UUID reservationId, CommitReservationRequest request) {
        for (int attempt = 1; attempt <= MAX_LOCK_RETRIES; attempt++) {
            try {
                return txService.commitInNewTx(appId, reservationId, request);
            } catch (BillingException ex) {
                if ("RESERVATION_EXPIRED".equals(ex.getCode())) {
                    txService.expireSingleInNewTx(reservationId, java.time.Instant.now());
                }
                throw ex;
            } catch (DataIntegrityViolationException ex) {
                throw BillingException.conflict("IDEMPOTENCY_CONFLICT", "Commit idempotencyKey conflicts with an existing usage event");
            } catch (PessimisticLockingFailureException ex) {
                if (attempt == MAX_LOCK_RETRIES) {
                    throw BillingException.conflict("LOCK_CONTENTION", "Concurrent lock contention; please retry");
                }
                sleepJitter();
            }
        }
        throw BillingException.conflict("LOCK_CONTENTION", "Concurrent lock contention; please retry");
    }

    public ReservationResponse release(UUID appId, UUID reservationId, ReleaseReservationRequest request) {
        for (int attempt = 1; attempt <= MAX_LOCK_RETRIES; attempt++) {
            try {
                return txService.releaseInNewTx(appId, reservationId, request);
            } catch (PessimisticLockingFailureException ex) {
                if (attempt == MAX_LOCK_RETRIES) {
                    throw BillingException.conflict("LOCK_CONTENTION", "Concurrent lock contention; please retry");
                }
                sleepJitter();
            }
        }
        throw BillingException.conflict("LOCK_CONTENTION", "Concurrent lock contention; please retry");
    }

    private boolean isConstraintViolation(DataIntegrityViolationException ex, String constraintName) {
        Throwable cause = ex;
        while (cause != null) {
            String msg = cause.getMessage();
            if (msg != null && (msg.contains(constraintName) || msg.contains("23505"))) {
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
