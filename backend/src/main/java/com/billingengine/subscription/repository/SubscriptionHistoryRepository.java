package com.billingengine.subscription.repository;

import com.billingengine.subscription.entity.SubscriptionHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface SubscriptionHistoryRepository extends JpaRepository<SubscriptionHistory, UUID> {
    List<SubscriptionHistory> findBySubscriptionIdOrderByChangedAtDesc(UUID subscriptionId);
}
