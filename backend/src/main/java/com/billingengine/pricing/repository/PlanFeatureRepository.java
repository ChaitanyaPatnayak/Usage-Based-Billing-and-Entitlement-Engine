package com.billingengine.pricing.repository;

import com.billingengine.pricing.entity.PlanFeature;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PlanFeatureRepository extends JpaRepository<PlanFeature, UUID> {
    List<PlanFeature> findByPlanVersionId(UUID planVersionId);
    Optional<PlanFeature> findByPlanVersionIdAndFeatureCodeIgnoreCase(UUID planVersionId, String featureCode);
}
