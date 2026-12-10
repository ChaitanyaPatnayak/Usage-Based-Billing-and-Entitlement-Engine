package com.billingengine.pricing.repository;

import com.billingengine.pricing.entity.PlanMetricPricing;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PlanMetricPricingRepository extends JpaRepository<PlanMetricPricing, UUID> {
    List<PlanMetricPricing> findByPlanVersionId(UUID planVersionId);
    Optional<PlanMetricPricing> findByPlanVersionIdAndMetricId(UUID planVersionId, UUID metricId);
}
