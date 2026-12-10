package com.billingengine.entitlement.service;

import com.billingengine.common.exception.BillingException;
import com.billingengine.customer.entity.Customer;
import com.billingengine.customer.repository.CustomerRepository;
import com.billingengine.entitlement.dto.EntitlementDtos.*;
import com.billingengine.event.entity.UsageAggregate;
import com.billingengine.event.repository.UsageAggregateRepository;
import com.billingengine.metering.entity.BillableMetric;
import com.billingengine.metering.repository.BillableMetricRepository;
import com.billingengine.pricing.entity.PlanFeature;
import com.billingengine.pricing.entity.PlanMetricPricing;
import com.billingengine.pricing.entity.PricingPlan;
import com.billingengine.pricing.entity.PricingPlanVersion;
import com.billingengine.pricing.repository.PlanFeatureRepository;
import com.billingengine.pricing.repository.PlanMetricPricingRepository;
import com.billingengine.pricing.repository.PricingPlanRepository;
import com.billingengine.pricing.repository.PricingPlanVersionRepository;
import com.billingengine.subscription.entity.Subscription;
import com.billingengine.subscription.entity.SubscriptionStatus;
import com.billingengine.subscription.repository.SubscriptionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class EntitlementService {

    private final CustomerRepository customerRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final PricingPlanVersionRepository versionRepository;
    private final PricingPlanRepository planRepository;
    private final PlanFeatureRepository featureRepository;
    private final PlanMetricPricingRepository metricPricingRepository;
    private final BillableMetricRepository metricRepository;
    private final UsageAggregateRepository aggregateRepository;

    public EntitlementService(CustomerRepository customerRepository,
                              SubscriptionRepository subscriptionRepository,
                              PricingPlanVersionRepository versionRepository,
                              PricingPlanRepository planRepository,
                              PlanFeatureRepository featureRepository,
                              PlanMetricPricingRepository metricPricingRepository,
                              BillableMetricRepository metricRepository,
                              UsageAggregateRepository aggregateRepository) {
        this.customerRepository = customerRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.versionRepository = versionRepository;
        this.planRepository = planRepository;
        this.featureRepository = featureRepository;
        this.metricPricingRepository = metricPricingRepository;
        this.metricRepository = metricRepository;
        this.aggregateRepository = aggregateRepository;
    }

    @Transactional(readOnly = true)
    public EntitlementCheckResponse evaluate(UUID appId, String externalCustomerId, String featureCode) {
        Customer customer = customerRepository
                .findByApplicationIdAndExternalCustomerId(appId, externalCustomerId.trim())
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));
        return evaluateCustomer(appId, customer, featureCode);
    }

    @Transactional(readOnly = true)
    public EntitlementCheckResponse evaluateForCustomer(UUID appId, UUID customerId, String featureCode) {
        Customer customer = customerRepository
                .findByIdAndApplicationId(customerId, appId)
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));
        return evaluateCustomer(appId, customer, featureCode);
    }

    private EntitlementCheckResponse evaluateCustomer(UUID appId, Customer customer, String featureCode) {
        Instant now = Instant.now();
        Optional<Subscription> activeSubOpt = subscriptionRepository
                .findByApplicationIdAndCustomerIdAndStatus(appId, customer.getId(), SubscriptionStatus.ACTIVE)
                .filter(s -> s.isActiveAt(now));

        if (activeSubOpt.isEmpty()) {
            return new EntitlementCheckResponse(
                    customer.getId(),
                    customer.getExternalCustomerId(),
                    false,
                    null,
                    null,
                    null,
                    null,
                    null,
                    false,
                    "NO_ACTIVE_SUBSCRIPTION",
                    Map.of(),
                    List.of()
            );
        }

        Subscription sub = activeSubOpt.get();
        PricingPlanVersion version = versionRepository.findByIdAndApplicationId(sub.getPlanVersionId(), appId).orElseThrow();
        PricingPlan plan = planRepository.findByIdAndApplicationId(version.getPlanId(), appId).orElseThrow();

        Map<String, Boolean> features = new LinkedHashMap<>();
        for (PlanFeature pf : featureRepository.findByPlanVersionId(version.getId())) {
            features.put(pf.getFeatureCode(), pf.isEnabled());
        }

        boolean allowed = true;
        String denialReason = null;
        if (featureCode != null && !featureCode.isBlank()) {
            String normalizedFeature = featureCode.trim().toLowerCase();
            if (!Boolean.TRUE.equals(features.get(normalizedFeature))) {
                allowed = false;
                denialReason = "FEATURE_NOT_ENTITLED";
            }
        }

        Map<UUID, BillableMetric> metricsById = metricRepository.findByApplicationIdOrderByCreatedAtDesc(appId)
                .stream().collect(Collectors.toMap(BillableMetric::getId, Function.identity()));

        Map<UUID, UsageAggregate> aggsByMetric = aggregateRepository
                .findByApplicationIdAndCustomerIdAndPeriodStart(appId, customer.getId(), sub.getCurrentPeriodStart())
                .stream().collect(Collectors.toMap(UsageAggregate::getMetricId, Function.identity()));

        List<QuotaStatusItem> quotas = new ArrayList<>();
        for (PlanMetricPricing pmp : metricPricingRepository.findByPlanVersionId(version.getId())) {
            BillableMetric metric = metricsById.get(pmp.getMetricId());
            UsageAggregate agg = aggsByMetric.get(pmp.getMetricId());
            BigDecimal used = agg != null ? agg.getTotalQuantity() : BigDecimal.ZERO;
            BigDecimal reserved = agg != null ? agg.getReservedQuantity() : BigDecimal.ZERO;
            BigDecimal remaining = pmp.getHardLimit() != null
                    ? pmp.getHardLimit().subtract(used).subtract(reserved).max(BigDecimal.ZERO)
                    : null;

            quotas.add(new QuotaStatusItem(
                    metric != null ? metric.getCode() : "",
                    used,
                    reserved,
                    pmp.getIncludedQuantity(),
                    pmp.getHardLimit(),
                    remaining
            ));
        }

        return new EntitlementCheckResponse(
                customer.getId(),
                customer.getExternalCustomerId(),
                true,
                plan.getCode(),
                plan.getName(),
                plan.getBillingMode(),
                sub.getCurrentPeriodStart(),
                sub.getCurrentPeriodEnd(),
                allowed,
                denialReason,
                features,
                quotas
        );
    }

    /**
     * Reusable guard invoked by quota/reservation enforcement inside an active transaction.
     */
    @Transactional(readOnly = true)
    public void assertFeatureEntitled(UUID appId, UUID planVersionId, String featureCode) {
        if (featureCode == null || featureCode.isBlank()) {
            return;
        }
        String normalized = featureCode.trim().toLowerCase();
        boolean enabled = featureRepository.findByPlanVersionIdAndFeatureCodeIgnoreCase(planVersionId, normalized)
                .map(PlanFeature::isEnabled)
                .orElse(false);
        if (!enabled) {
            throw BillingException.forbidden("FEATURE_NOT_ENTITLED", "Feature '" + normalized + "' is not enabled on current plan");
        }
    }
}
