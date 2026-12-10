package com.billingengine.pricing.repository;

import com.billingengine.pricing.entity.PricingPlanVersion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PricingPlanVersionRepository extends JpaRepository<PricingPlanVersion, UUID> {
    Optional<PricingPlanVersion> findByIdAndApplicationId(UUID id, UUID applicationId);
    List<PricingPlanVersion> findByApplicationId(UUID applicationId);
    List<PricingPlanVersion> findByPlanIdOrderByVersionNumberDesc(UUID planId);
    Optional<PricingPlanVersion> findTopByPlanIdAndPublishedTrueOrderByVersionNumberDesc(UUID planId);
}
