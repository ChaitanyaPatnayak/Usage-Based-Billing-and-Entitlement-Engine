package com.billingengine.pricing.repository;

import com.billingengine.pricing.entity.PricingTier;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PricingTierRepository extends JpaRepository<PricingTier, UUID> {
    List<PricingTier> findByPlanMetricPricingIdOrderByTierOrderAsc(UUID planMetricPricingId);
}
