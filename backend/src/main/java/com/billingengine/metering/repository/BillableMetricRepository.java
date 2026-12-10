package com.billingengine.metering.repository;

import com.billingengine.metering.entity.BillableMetric;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BillableMetricRepository extends JpaRepository<BillableMetric, UUID> {
    List<BillableMetric> findByApplicationIdOrderByCreatedAtDesc(UUID applicationId);
    Optional<BillableMetric> findByApplicationIdAndCodeIgnoreCase(UUID applicationId, String code);
    boolean existsByApplicationIdAndCodeIgnoreCase(UUID applicationId, String code);
}
