package com.billingengine.payment.repository;

import com.billingengine.payment.entity.PaymentAttempt;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentAttemptRepository extends JpaRepository<PaymentAttempt, UUID> {
    Optional<PaymentAttempt> findByProviderAndProviderPaymentId(String provider, String providerPaymentId);
    List<PaymentAttempt> findByPaymentIdOrderByCreatedAtDesc(UUID paymentId);
}
