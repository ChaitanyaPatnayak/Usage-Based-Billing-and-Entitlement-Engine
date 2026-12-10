package com.billingengine.billing.service;

import com.billingengine.application.entity.Application;
import com.billingengine.application.repository.ApplicationRepository;
import com.billingengine.application.service.ApplicationService;
import com.billingengine.billing.dto.InvoiceDtos.EstimatedChargeResponse;
import com.billingengine.billing.dto.InvoiceDtos.EstimatedLineItemResponse;
import com.billingengine.billing.entity.InvoiceLineType;
import com.billingengine.common.exception.BillingException;
import com.billingengine.customer.entity.Customer;
import com.billingengine.customer.repository.CustomerRepository;
import com.billingengine.event.entity.UsageAggregate;
import com.billingengine.event.repository.UsageAggregateRepository;
import com.billingengine.metering.entity.BillableMetric;
import com.billingengine.metering.repository.BillableMetricRepository;
import com.billingengine.pricing.entity.*;
import com.billingengine.pricing.repository.*;
import com.billingengine.pricing.service.PricingCalculatorService;
import com.billingengine.subscription.entity.Subscription;
import com.billingengine.subscription.entity.SubscriptionStatus;
import com.billingengine.subscription.repository.SubscriptionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Computes read-only, non-mutating billing estimates for the active subscription billing window
 * by reusing PricingCalculatorService with exact parity to InvoiceTxService.
 */
@Service
public class EstimatedChargeService {

    private final ApplicationService applicationService;
    private final ApplicationRepository applicationRepository;
    private final CustomerRepository customerRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final PricingPlanVersionRepository versionRepository;
    private final PricingPlanRepository planRepository;
    private final PlanMetricPricingRepository metricPricingRepository;
    private final PricingTierRepository tierRepository;
    private final BillableMetricRepository metricRepository;
    private final UsageAggregateRepository aggregateRepository;
    private final PricingCalculatorService calculatorService;

    public EstimatedChargeService(ApplicationService applicationService,
                                  ApplicationRepository applicationRepository,
                                  CustomerRepository customerRepository,
                                  SubscriptionRepository subscriptionRepository,
                                  PricingPlanVersionRepository versionRepository,
                                  PricingPlanRepository planRepository,
                                  PlanMetricPricingRepository metricPricingRepository,
                                  PricingTierRepository tierRepository,
                                  BillableMetricRepository metricRepository,
                                  UsageAggregateRepository aggregateRepository,
                                  PricingCalculatorService calculatorService) {
        this.applicationService = applicationService;
        this.applicationRepository = applicationRepository;
        this.customerRepository = customerRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.versionRepository = versionRepository;
        this.planRepository = planRepository;
        this.metricPricingRepository = metricPricingRepository;
        this.tierRepository = tierRepository;
        this.metricRepository = metricRepository;
        this.aggregateRepository = aggregateRepository;
        this.calculatorService = calculatorService;
    }

    @Transactional(readOnly = true)
    public EstimatedChargeResponse estimateForDeveloper(UUID developerId, UUID appId, UUID customerId,
                                                        Instant periodStart, Instant periodEnd) {
        Application app = applicationService.getOwnedApplication(developerId, appId);
        Customer customer = customerRepository.findByIdAndApplicationId(customerId, appId)
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));
        return computeEstimate(app, customer, periodStart, periodEnd);
    }

    @Transactional(readOnly = true)
    public EstimatedChargeResponse estimateForCustomerPortal(UUID appId, UUID customerId,
                                                             Instant periodStart, Instant periodEnd) {
        Application app = applicationRepository.findById(appId)
                .orElseThrow(() -> BillingException.notFound("APPLICATION_NOT_FOUND", "Application not found"));
        Customer customer = customerRepository.findByIdAndApplicationId(customerId, appId)
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));
        return computeEstimate(app, customer, periodStart, periodEnd);
    }

    private EstimatedChargeResponse computeEstimate(Application app, Customer customer,
                                                    Instant reqPeriodStart, Instant reqPeriodEnd) {
        if ((reqPeriodStart == null) != (reqPeriodEnd == null)) {
            throw BillingException.badRequest("INVALID_PERIOD_RANGE", "Both periodStart and periodEnd must be provided together");
        }
        if (reqPeriodStart != null && !reqPeriodEnd.isAfter(reqPeriodStart)) {
            throw BillingException.badRequest("INVALID_PERIOD_RANGE", "periodEnd must be after periodStart");
        }

        UUID appId = app.getId();
        Instant now = Instant.now();
        Optional<Subscription> activeSubOpt = subscriptionRepository
                .findByApplicationIdAndCustomerIdAndStatus(appId, customer.getId(), SubscriptionStatus.ACTIVE);

        if (activeSubOpt.isEmpty()) {
            BigDecimal zero = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
            return new EstimatedChargeResponse(
                    false, customer.getId(), null, null, null, null, null, null,
                    app.getCurrency(), null, null, false, zero, zero, zero, List.of(), now
            );
        }

        Subscription sub = activeSubOpt.get();
        Instant periodStart = reqPeriodStart != null ? reqPeriodStart : sub.getCurrentPeriodStart();
        Instant periodEnd = reqPeriodEnd != null ? reqPeriodEnd : sub.getCurrentPeriodEnd();

        PricingPlanVersion version = versionRepository.findByIdAndApplicationId(sub.getPlanVersionId(), appId).orElseThrow();
        PricingPlan plan = planRepository.findByIdAndApplicationId(version.getPlanId(), appId).orElseThrow();

        List<EstimatedLineItemResponse> items = new ArrayList<>();
        BigDecimal baseAmount = calculatorService.roundCurrency(version.getBasePrice()).setScale(4, RoundingMode.HALF_UP);
        items.add(new EstimatedLineItemResponse(
                InvoiceLineType.SUBSCRIPTION_BASE,
                null,
                plan.getName() + " Base Subscription (v" + version.getVersionNumber() + ")",
                null,
                BigDecimal.ONE.setScale(4, RoundingMode.HALF_UP),
                BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP),
                null,
                null,
                version.getBasePrice(),
                baseAmount
        ));

        Map<UUID, BillableMetric> metricsById = metricRepository.findByApplicationIdOrderByCreatedAtDesc(appId)
                .stream().collect(Collectors.toMap(BillableMetric::getId, Function.identity()));
        Map<UUID, UsageAggregate> aggsByMetric = aggregateRepository
                .findByApplicationIdAndCustomerIdAndPeriodStart(appId, customer.getId(), periodStart)
                .stream().collect(Collectors.toMap(UsageAggregate::getMetricId, Function.identity()));

        BigDecimal subtotal = baseAmount;
        BigDecimal prepaidApplied = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

        for (PlanMetricPricing pmp : metricPricingRepository.findByPlanVersionId(version.getId())) {
            BillableMetric metric = metricsById.get(pmp.getMetricId());
            UsageAggregate agg = aggsByMetric.get(pmp.getMetricId());
            BigDecimal qty = agg != null ? agg.getTotalQuantity() : BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
            BigDecimal reservedQty = agg != null ? agg.getReservedQuantity() : BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
            List<PricingTier> tiers = tierRepository.findByPlanMetricPricingIdOrderByTierOrderAsc(pmp.getId());

            BigDecimal rawCharge = calculatorService.calculateMetricCharge(pmp, tiers, qty);
            BigDecimal roundedCharge = calculatorService.roundCurrency(rawCharge).setScale(4, RoundingMode.HALF_UP);

            InvoiceLineType lineType;
            String desc;
            if (plan.getBillingMode() == BillingMode.PREPAID) {
                lineType = InvoiceLineType.PREPAID_SETTLED;
                desc = (metric != null ? metric.getName() : "Usage") + " (Settled via Prepaid Wallet)";
                prepaidApplied = prepaidApplied.add(roundedCharge);
            } else if (pmp.getPricingModel() == PricingModel.INCLUDED_WITH_OVERAGE
                    && qty.compareTo(pmp.getIncludedQuantity()) <= 0) {
                lineType = InvoiceLineType.USAGE_INCLUDED;
                desc = (metric != null ? metric.getName() : "Usage") + " (Included in Plan Quota)";
            } else {
                lineType = InvoiceLineType.USAGE_CHARGE;
                desc = (metric != null ? metric.getName() : "Usage") + " (" + pmp.getPricingModel().name() + ")";
            }

            subtotal = subtotal.add(roundedCharge);
            items.add(new EstimatedLineItemResponse(
                    lineType,
                    metric != null ? metric.getCode() : null,
                    desc,
                    pmp.getPricingModel(),
                    qty,
                    reservedQty,
                    pmp.getIncludedQuantity(),
                    pmp.getHardLimit(),
                    pmp.getUnitPrice(),
                    roundedCharge
            ));
        }

        BigDecimal estimatedTotalDue = subtotal.subtract(prepaidApplied).max(BigDecimal.ZERO).setScale(4, RoundingMode.HALF_UP);
        return new EstimatedChargeResponse(
                true,
                customer.getId(),
                sub.getId(),
                plan.getCode(),
                plan.getName(),
                version.getVersionNumber(),
                plan.getBillingMode(),
                plan.getBillingInterval(),
                app.getCurrency(),
                periodStart,
                periodEnd,
                sub.isActiveAt(now),
                subtotal,
                prepaidApplied,
                estimatedTotalDue,
                items,
                now
        );
    }
}
