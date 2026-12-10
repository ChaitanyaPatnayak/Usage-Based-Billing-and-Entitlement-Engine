package com.billingengine.subscription.repository;

import com.billingengine.subscription.entity.Subscription;
import com.billingengine.subscription.entity.SubscriptionStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SubscriptionRepository extends JpaRepository<Subscription, UUID> {
    Optional<Subscription> findByIdAndApplicationId(UUID id, UUID applicationId);
    Optional<Subscription> findByApplicationIdAndCustomerIdAndStatus(UUID applicationId, UUID customerId, SubscriptionStatus status);
    List<Subscription> findByApplicationIdOrderByCreatedAtDesc(UUID applicationId);
    List<Subscription> findByApplicationIdAndCustomerIdOrderByCreatedAtDesc(UUID applicationId, UUID customerId);
}
