package com.billingengine.pricing.repository;

import com.billingengine.pricing.entity.PricingPlan;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PricingPlanRepository extends JpaRepository<PricingPlan, UUID> {
    List<PricingPlan> findByApplicationIdOrderByCreatedAtDesc(UUID applicationId);
    Optional<PricingPlan> findByIdAndApplicationId(UUID id, UUID applicationId);
    Optional<PricingPlan> findByApplicationIdAndCodeIgnoreCase(UUID applicationId, String code);
    boolean existsByApplicationIdAndCodeIgnoreCase(UUID applicationId, String code);
}
