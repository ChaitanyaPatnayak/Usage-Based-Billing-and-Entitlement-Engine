package com.billingengine.quota.repository;

import com.billingengine.quota.entity.UsageReservation;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UsageReservationRepository extends JpaRepository<UsageReservation, UUID> {

    Optional<UsageReservation> findByApplicationIdAndIdempotencyKey(UUID applicationId, String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM UsageReservation r WHERE r.id = :id AND r.applicationId = :appId")
    Optional<UsageReservation> findByIdAndApplicationIdForUpdate(@Param("id") UUID id, @Param("appId") UUID appId);

    @Query(value = """
            SELECT id FROM usage_reservations
            WHERE status = 'RESERVED' AND expires_at <= :now
            ORDER BY expires_at ASC
            LIMIT :limit
            """, nativeQuery = true)
    List<UUID> findExpiredCandidateIds(@Param("now") Instant now, @Param("limit") int limit);

    @Query(value = """
            SELECT * FROM usage_reservations
            WHERE id = :id AND status = 'RESERVED' AND expires_at <= :now
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<UsageReservation> lockExpiredForUpdateSkipLocked(@Param("id") UUID id, @Param("now") Instant now);
}
