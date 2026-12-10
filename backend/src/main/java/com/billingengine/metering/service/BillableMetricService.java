package com.billingengine.metering.service;

import com.billingengine.application.service.ApplicationService;
import com.billingengine.audit.service.AuditService;
import com.billingengine.common.exception.BillingException;
import com.billingengine.metering.dto.MetricDtos.*;
import com.billingengine.metering.entity.BillableMetric;
import com.billingengine.metering.repository.BillableMetricRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class BillableMetricService {

    private final BillableMetricRepository metricRepository;
    private final ApplicationService applicationService;
    private final AuditService auditService;

    public BillableMetricService(BillableMetricRepository metricRepository,
                                 ApplicationService applicationService,
                                 AuditService auditService) {
        this.metricRepository = metricRepository;
        this.applicationService = applicationService;
        this.auditService = auditService;
    }

    @Transactional
    public MetricResponse createMetric(UUID developerId, UUID appId, CreateMetricRequest req) {
        applicationService.getOwnedApplication(developerId, appId);

        String code = req.code().trim().toLowerCase();
        if (metricRepository.existsByApplicationIdAndCodeIgnoreCase(appId, code)) {
            throw BillingException.conflict("METRIC_EXISTS", "Metric with code '" + code + "' already exists");
        }

        BillableMetric metric = new BillableMetric(
                UUID.randomUUID(),
                appId,
                code,
                req.name().trim(),
                req.aggregationType(),
                req.unitLabel().trim(),
                Instant.now()
        );
        metricRepository.save(metric);

        auditService.record(
                appId,
                "DEVELOPER",
                developerId.toString(),
                "METRIC_CREATED",
                "BILLABLE_METRIC",
                metric.getId().toString(),
                Map.of("code", code, "aggregationType", req.aggregationType().name())
        );

        return toResponse(metric);
    }

    @Transactional(readOnly = true)
    public List<MetricResponse> listMetrics(UUID developerId, UUID appId) {
        applicationService.getOwnedApplication(developerId, appId);
        return metricRepository.findByApplicationIdOrderByCreatedAtDesc(appId).stream()
                .map(this::toResponse)
                .toList();
    }

    private MetricResponse toResponse(BillableMetric m) {
        return new MetricResponse(
                m.getId(),
                m.getApplicationId(),
                m.getCode(),
                m.getName(),
                m.getAggregationType(),
                m.getUnitLabel(),
                m.getCreatedAt()
        );
    }
}
