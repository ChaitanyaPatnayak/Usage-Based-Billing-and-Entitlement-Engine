package com.billingengine.pricing.service;

import com.billingengine.application.service.ApplicationService;
import com.billingengine.audit.service.AuditService;
import com.billingengine.common.exception.BillingException;
import com.billingengine.metering.entity.BillableMetric;
import com.billingengine.metering.repository.BillableMetricRepository;
import com.billingengine.pricing.dto.PlanDtos.*;
import com.billingengine.pricing.entity.*;
import com.billingengine.pricing.repository.*;
import com.billingengine.pricing.service.PricingCalculatorService.TierSpec;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class PlanService {

    private final ApplicationService applicationService;
    private final PricingPlanRepository planRepository;
    private final PricingPlanVersionRepository versionRepository;
    private final PlanFeatureRepository featureRepository;
    private final PlanMetricPricingRepository metricPricingRepository;
    private final PricingTierRepository tierRepository;
    private final BillableMetricRepository metricRepository;
    private final PricingCalculatorService calculatorService;
    private final AuditService auditService;

    public PlanService(ApplicationService applicationService,
                       PricingPlanRepository planRepository,
                       PricingPlanVersionRepository versionRepository,
                       PlanFeatureRepository featureRepository,
                       PlanMetricPricingRepository metricPricingRepository,
                       PricingTierRepository tierRepository,
                       BillableMetricRepository metricRepository,
                       PricingCalculatorService calculatorService,
                       AuditService auditService) {
        this.applicationService = applicationService;
        this.planRepository = planRepository;
        this.versionRepository = versionRepository;
        this.featureRepository = featureRepository;
        this.metricPricingRepository = metricPricingRepository;
        this.tierRepository = tierRepository;
        this.metricRepository = metricRepository;
        this.calculatorService = calculatorService;
        this.auditService = auditService;
    }

    @Transactional
    public PlanResponse createPlan(UUID developerId, UUID appId, CreatePlanRequest req) {
        applicationService.getOwnedApplication(developerId, appId);

        String code = req.code().trim().toLowerCase();
        if (planRepository.existsByApplicationIdAndCodeIgnoreCase(appId, code)) {
            throw BillingException.conflict("PLAN_EXISTS", "Pricing plan '" + code + "' already exists");
        }

        Instant now = Instant.now();
        PricingPlan plan = new PricingPlan(
                UUID.randomUUID(),
                appId,
                code,
                req.name().trim(),
                req.billingMode(),
                req.billingInterval(),
                true,
                now
        );
        planRepository.save(plan);

        PricingPlanVersion v1 = persistVersion(appId, plan.getId(), 1, req.basePrice(),
                req.features(), req.metricPricings(), now);

        auditService.record(
                appId,
                "DEVELOPER",
                developerId.toString(),
                "PLAN_CREATED",
                "PRICING_PLAN",
                plan.getId().toString(),
                Map.of("code", code, "billingMode", req.billingMode().name(), "versionNumber", 1)
        );

        return buildPlanResponse(plan, v1);
    }

    @Transactional
    public PlanResponse publishNewVersion(UUID developerId, UUID appId, UUID planId, PublishPlanVersionRequest req) {
        applicationService.getOwnedApplication(developerId, appId);

        PricingPlan plan = planRepository.findByIdAndApplicationId(planId, appId)
                .orElseThrow(() -> BillingException.notFound("PLAN_NOT_FOUND", "Pricing plan not found"));

        int nextVersion = versionRepository.findTopByPlanIdAndPublishedTrueOrderByVersionNumberDesc(plan.getId())
                .map(v -> v.getVersionNumber() + 1)
                .orElse(1);

        PricingPlanVersion version = persistVersion(appId, plan.getId(), nextVersion, req.basePrice(),
                req.features(), req.metricPricings(), Instant.now());

        auditService.record(
                appId,
                "DEVELOPER",
                developerId.toString(),
                "PLAN_VERSION_PUBLISHED",
                "PRICING_PLAN_VERSION",
                version.getId().toString(),
                Map.of("planCode", plan.getCode(), "versionNumber", nextVersion)
        );

        return buildPlanResponse(plan, version);
    }

    @Transactional(readOnly = true)
    public List<PlanResponse> listPlans(UUID developerId, UUID appId) {
        applicationService.getOwnedApplication(developerId, appId);
        return planRepository.findByApplicationIdOrderByCreatedAtDesc(appId).stream()
                .map(plan -> {
                    PricingPlanVersion latest = versionRepository
                            .findTopByPlanIdAndPublishedTrueOrderByVersionNumberDesc(plan.getId())
                            .orElse(null);
                    return buildPlanResponse(plan, latest);
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public PlanResponse getPlan(UUID developerId, UUID appId, UUID planId) {
        applicationService.getOwnedApplication(developerId, appId);
        PricingPlan plan = planRepository.findByIdAndApplicationId(planId, appId)
                .orElseThrow(() -> BillingException.notFound("PLAN_NOT_FOUND", "Pricing plan not found"));
        PricingPlanVersion latest = versionRepository
                .findTopByPlanIdAndPublishedTrueOrderByVersionNumberDesc(plan.getId())
                .orElse(null);
        return buildPlanResponse(plan, latest);
    }

    private PricingPlanVersion persistVersion(UUID appId,
                                              UUID planId,
                                              int versionNumber,
                                              BigDecimal basePrice,
                                              List<FeatureInput> features,
                                              List<MetricPricingInput> metricPricings,
                                              Instant now) {
        PricingPlanVersion version = new PricingPlanVersion(
                UUID.randomUUID(),
                appId,
                planId,
                versionNumber,
                basePrice.setScale(4, RoundingMode.HALF_UP),
                true,
                now
        );
        versionRepository.save(version);

        if (features != null) {
            Set<String> seenFeatures = new HashSet<>();
            for (FeatureInput fi : features) {
                String fCode = fi.featureCode().trim().toLowerCase();
                if (!seenFeatures.add(fCode)) {
                    throw BillingException.badRequest("DUPLICATE_FEATURE", "Duplicate featureCode: " + fCode);
                }
                featureRepository.save(new PlanFeature(
                        UUID.randomUUID(), appId, version.getId(), fCode, fi.featureName().trim(), fi.enabled()
                ));
            }
        }

        if (metricPricings != null) {
            Set<UUID> seenMetrics = new HashSet<>();
            for (MetricPricingInput mpi : metricPricings) {
                BillableMetric metric = metricRepository
                        .findByApplicationIdAndCodeIgnoreCase(appId, mpi.metricCode().trim())
                        .orElseThrow(() -> BillingException.notFound("METRIC_NOT_FOUND", "Metric not found: " + mpi.metricCode()));

                if (!seenMetrics.add(metric.getId())) {
                    throw BillingException.badRequest("DUPLICATE_METRIC_PRICING", "Duplicate metric pricing for " + mpi.metricCode());
                }

                List<TierSpec> tierSpecs = mpi.tiers() == null ? List.of() : mpi.tiers().stream()
                        .map(t -> new TierSpec(t.upToQuantity(), t.unitPrice()))
                        .toList();
                calculatorService.validateTiers(mpi.pricingModel(), tierSpecs);

                BigDecimal included = mpi.includedQuantity() != null
                        ? mpi.includedQuantity().setScale(4, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
                BigDecimal hardLimit = mpi.hardLimit() != null
                        ? mpi.hardLimit().setScale(4, RoundingMode.HALF_UP)
                        : null;
                BigDecimal unitPrice = mpi.unitPrice() != null
                        ? mpi.unitPrice().setScale(4, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

                PlanMetricPricing pmp = new PlanMetricPricing(
                        UUID.randomUUID(),
                        appId,
                        version.getId(),
                        metric.getId(),
                        mpi.pricingModel(),
                        included,
                        hardLimit,
                        unitPrice
                );
                metricPricingRepository.save(pmp);

                if (mpi.pricingModel() == PricingModel.GRADUATED && mpi.tiers() != null) {
                    for (int i = 0; i < mpi.tiers().size(); i++) {
                        TierInput ti = mpi.tiers().get(i);
                        BigDecimal upTo = ti.upToQuantity() != null ? ti.upToQuantity().setScale(4, RoundingMode.HALF_UP) : null;
                        tierRepository.save(new PricingTier(
                                UUID.randomUUID(),
                                appId,
                                pmp.getId(),
                                i + 1,
                                upTo,
                                ti.unitPrice().setScale(4, RoundingMode.HALF_UP)
                        ));
                    }
                }
            }
        }

        return version;
    }

    public PlanVersionResponse buildVersionResponse(UUID appId, PricingPlanVersion version) {
        List<FeatureResponse> features = featureRepository.findByPlanVersionId(version.getId()).stream()
                .map(f -> new FeatureResponse(f.getId(), f.getFeatureCode(), f.getFeatureName(), f.isEnabled()))
                .toList();

        Map<UUID, BillableMetric> metricsById = metricRepository.findByApplicationIdOrderByCreatedAtDesc(appId)
                .stream().collect(Collectors.toMap(BillableMetric::getId, Function.identity()));

        List<MetricPricingResponse> pricings = metricPricingRepository.findByPlanVersionId(version.getId()).stream()
                .map(pmp -> {
                    BillableMetric m = metricsById.get(pmp.getMetricId());
                    List<TierResponse> tiers = tierRepository.findByPlanMetricPricingIdOrderByTierOrderAsc(pmp.getId())
                            .stream()
                            .map(t -> new TierResponse(t.getTierOrder(), t.getUpToQuantity(), t.getUnitPrice()))
                            .toList();
                    return new MetricPricingResponse(
                            pmp.getId(),
                            pmp.getMetricId(),
                            m != null ? m.getCode() : "",
                            pmp.getPricingModel(),
                            pmp.getIncludedQuantity(),
                            pmp.getHardLimit(),
                            pmp.getUnitPrice(),
                            tiers
                    );
                })
                .toList();

        return new PlanVersionResponse(
                version.getId(),
                version.getPlanId(),
                version.getVersionNumber(),
                version.getBasePrice(),
                version.isPublished(),
                features,
                pricings,
                version.getCreatedAt()
        );
    }

    private PlanResponse buildPlanResponse(PricingPlan plan, PricingPlanVersion version) {
        PlanVersionResponse versionDto = version != null ? buildVersionResponse(plan.getApplicationId(), version) : null;
        return new PlanResponse(
                plan.getId(),
                plan.getApplicationId(),
                plan.getCode(),
                plan.getName(),
                plan.getBillingMode(),
                plan.getBillingInterval(),
                plan.isActive(),
                versionDto,
                plan.getCreatedAt()
        );
    }
}
