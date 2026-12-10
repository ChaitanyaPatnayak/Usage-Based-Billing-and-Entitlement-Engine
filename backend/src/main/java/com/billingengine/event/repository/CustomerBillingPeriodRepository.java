package com.billingengine.event.repository;

import com.billingengine.event.entity.CustomerBillingPeriod;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface CustomerBillingPeriodRepository extends JpaRepository<CustomerBillingPeriod, UUID> {
    Optional<CustomerBillingPeriod> findByApplicationIdAndCustomerIdAndPeriodStart(
            UUID applicationId, UUID customerId, Instant periodStart
    );
}
