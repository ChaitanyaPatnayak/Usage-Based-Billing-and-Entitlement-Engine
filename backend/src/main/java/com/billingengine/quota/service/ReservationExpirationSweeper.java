package com.billingengine.quota.service;

import com.billingengine.quota.repository.UsageReservationRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
public class ReservationExpirationSweeper {

    private static final int BATCH_SIZE = 50;

    private final UsageReservationRepository reservationRepository;
    private final ReservationTxService reservationTxService;

    public ReservationExpirationSweeper(UsageReservationRepository reservationRepository,
                                        ReservationTxService reservationTxService) {
        this.reservationRepository = reservationRepository;
        this.reservationTxService = reservationTxService;
    }

    @Scheduled(fixedDelayString = "${app.reservations.sweeper-delay-ms:30000}")
    public void scheduledSweep() {
        sweepExpired();
    }

    public int sweepExpired() {
        Instant now = Instant.now();
        List<UUID> candidateIds = reservationRepository.findExpiredCandidateIds(now, BATCH_SIZE);
        int expiredCount = 0;
        for (UUID id : candidateIds) {
            try {
                if (reservationTxService.expireSingleInNewTx(id, now)) {
                    expiredCount++;
                }
            } catch (Exception ignored) {
                // Skip locked/contested rows; next sweep will pick up remaining expired holds
            }
        }
        return expiredCount;
    }
}
