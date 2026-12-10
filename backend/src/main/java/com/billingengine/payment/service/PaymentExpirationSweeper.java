package com.billingengine.payment.service;

import com.billingengine.payment.entity.Payment;
import com.billingengine.payment.entity.PaymentRecordStatus;
import com.billingengine.payment.repository.PaymentRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
public class PaymentExpirationSweeper {

    private static final int BATCH_SIZE = 50;

    private final PaymentRepository paymentRepository;
    private final PaymentCheckoutService checkoutService;

    public PaymentExpirationSweeper(PaymentRepository paymentRepository,
                                    PaymentCheckoutService checkoutService) {
        this.paymentRepository = paymentRepository;
        this.checkoutService = checkoutService;
    }

    @Scheduled(fixedDelayString = "${app.payments.sweeper-delay-ms:60000}")
    public void scheduledSweep() {
        sweepExpired();
    }

    public int sweepExpired() {
        Instant now = Instant.now();
        List<UUID> candidateIds = paymentRepository.findExpiredCandidateIds(now, BATCH_SIZE);
        int expiredCount = 0;
        for (UUID id : candidateIds) {
            try {
                Payment p = paymentRepository.findById(id).orElse(null);
                if (p == null) continue;
                if (p.getStatus() == PaymentRecordStatus.INITIATING) {
                    checkoutService.reconcileInitiatingOrder(p.getApplicationId(), p.getId());
                    expiredCount++;
                } else if (checkoutService.expireSingleOrderInNewTx(id, now)) {
                    expiredCount++;
                }
            } catch (Exception ignored) {
                // Contested/locked rows will be revisited on next sweep
            }
        }
        return expiredCount;
    }
}
