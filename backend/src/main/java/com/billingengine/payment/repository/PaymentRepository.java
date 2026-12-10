package com.billingengine.payment.repository;

import com.billingengine.payment.entity.Payment;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    Optional<Payment> findByApplicationIdAndIdempotencyKey(UUID applicationId, String idempotencyKey);

    Optional<Payment> findByIdAndApplicationId(UUID id, UUID applicationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.id = :id AND p.applicationId = :appId")
    Optional<Payment> findByIdAndApplicationIdForUpdate(@Param("id") UUID id, @Param("appId") UUID appId);

    Optional<Payment> findByProviderAndProviderOrderIdAndApplicationId(String provider, String providerOrderId, UUID applicationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.provider = :provider AND p.providerOrderId = :orderId")
    Optional<Payment> findByProviderAndOrderIdForUpdate(@Param("provider") String provider, @Param("orderId") String orderId);

    @Query("""
            SELECT p FROM Payment p
            WHERE p.applicationId = :appId
              AND p.invoiceId = :invoiceId
              AND p.status IN (
                  com.billingengine.payment.entity.PaymentRecordStatus.INITIATING,
                  com.billingengine.payment.entity.PaymentRecordStatus.PENDING,
                  com.billingengine.payment.entity.PaymentRecordStatus.ATTEMPTED
              )
            """)
    Optional<Payment> findActiveForInvoice(@Param("appId") UUID appId, @Param("invoiceId") UUID invoiceId);

    @Query(value = """
            SELECT id FROM payments
            WHERE status IN ('INITIATING', 'PENDING', 'ATTEMPTED') AND expires_at <= :now
            ORDER BY expires_at ASC
            LIMIT :limit
            """, nativeQuery = true)
    List<UUID> findExpiredCandidateIds(@Param("now") Instant now, @Param("limit") int limit);

    @Query(value = """
            SELECT * FROM payments
            WHERE id = :id AND status IN ('INITIATING', 'PENDING', 'ATTEMPTED') AND expires_at <= :now
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<Payment> lockExpiredForUpdateSkipLocked(@Param("id") UUID id, @Param("now") Instant now);

    List<Payment> findByApplicationIdOrderByCreatedAtDesc(UUID applicationId);

    List<Payment> findByApplicationIdAndCustomerIdOrderByCreatedAtDesc(UUID applicationId, UUID customerId);
}
