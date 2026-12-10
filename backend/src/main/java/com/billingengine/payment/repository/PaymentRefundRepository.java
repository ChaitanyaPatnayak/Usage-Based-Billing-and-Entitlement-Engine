package com.billingengine.payment.repository;

import com.billingengine.payment.entity.PaymentRefund;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentRefundRepository extends JpaRepository<PaymentRefund, UUID> {

    Optional<PaymentRefund> findByApplicationIdAndIdempotencyKey(UUID applicationId, String idempotencyKey);

    Optional<PaymentRefund> findByApplicationIdAndProviderPaymentId(UUID applicationId, String providerPaymentId);

    Optional<PaymentRefund> findByProviderAndProviderRefundId(String provider, String providerRefundId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM PaymentRefund r WHERE r.id = :id AND r.applicationId = :appId")
    Optional<PaymentRefund> findByIdAndApplicationIdForUpdate(@Param("id") UUID id, @Param("appId") UUID appId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM PaymentRefund r WHERE r.provider = :provider AND r.providerRefundId = :refundId")
    Optional<PaymentRefund> findByProviderAndProviderRefundIdForUpdate(@Param("provider") String provider, @Param("refundId") String refundId);

    List<PaymentRefund> findByPaymentIdOrderByCreatedAtDesc(UUID paymentId);

    List<PaymentRefund> findByApplicationIdOrderByCreatedAtDesc(UUID applicationId);
}
