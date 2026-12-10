package com.billingengine.quota.service;

import com.billingengine.common.exception.BillingException;
import com.billingengine.customer.entity.Customer;
import com.billingengine.customer.repository.CustomerRepository;
import com.billingengine.entitlement.service.EntitlementService;
import com.billingengine.event.entity.AttributionStatus;
import com.billingengine.event.entity.UsageAggregate;
import com.billingengine.event.entity.UsageEvent;
import com.billingengine.event.repository.UsageAggregateRepository;
import com.billingengine.event.repository.UsageEventRepository;
import com.billingengine.metering.entity.BillableMetric;
import com.billingengine.metering.repository.BillableMetricRepository;
import com.billingengine.pricing.entity.BillingMode;
import com.billingengine.pricing.entity.PlanMetricPricing;
import com.billingengine.pricing.entity.PricingPlan;
import com.billingengine.pricing.entity.PricingPlanVersion;
import com.billingengine.pricing.entity.PricingTier;
import com.billingengine.pricing.repository.PlanMetricPricingRepository;
import com.billingengine.pricing.repository.PricingPlanRepository;
import com.billingengine.pricing.repository.PricingPlanVersionRepository;
import com.billingengine.pricing.repository.PricingTierRepository;
import com.billingengine.pricing.service.PricingCalculatorService;
import com.billingengine.quota.dto.QuotaDtos.AuthorizeAndConsumeRequest;
import com.billingengine.quota.dto.QuotaDtos.AuthorizeAndConsumeResponse;
import com.billingengine.subscription.entity.Subscription;
import com.billingengine.subscription.entity.SubscriptionStatus;
import com.billingengine.subscription.repository.SubscriptionRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class QuotaEnforcementTxService {

    private final CustomerRepository customerRepository;
    private final BillableMetricRepository metricRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final PricingPlanVersionRepository versionRepository;
    private final PricingPlanRepository planRepository;
    private final PlanMetricPricingRepository metricPricingRepository;
    private final PricingTierRepository tierRepository;
    private final PricingCalculatorService calculatorService;
    private final EntitlementService entitlementService;
    private final UsageEventRepository eventRepository;
    private final UsageAggregateRepository aggregateRepository;
    private final Optional<PrepaidHoldPort> prepaidHoldPort;

    public QuotaEnforcementTxService(CustomerRepository customerRepository,
                                     BillableMetricRepository metricRepository,
                                     SubscriptionRepository subscriptionRepository,
                                     PricingPlanVersionRepository versionRepository,
                                     PricingPlanRepository planRepository,
                                     PlanMetricPricingRepository metricPricingRepository,
                                     PricingTierRepository tierRepository,
                                     PricingCalculatorService calculatorService,
                                     EntitlementService entitlementService,
                                     UsageEventRepository eventRepository,
                                     UsageAggregateRepository aggregateRepository,
                                     @Autowired(required = false) PrepaidHoldPort prepaidHoldPort) {
        this.customerRepository = customerRepository;
        this.metricRepository = metricRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.versionRepository = versionRepository;
        this.planRepository = planRepository;
        this.metricPricingRepository = metricPricingRepository;
        this.tierRepository = tierRepository;
        this.calculatorService = calculatorService;
        this.entitlementService = entitlementService;
        this.eventRepository = eventRepository;
        this.aggregateRepository = aggregateRepository;
        this.prepaidHoldPort = Optional.ofNullable(prepaidHoldPort);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AuthorizeAndConsumeResponse authorizeInNewTx(UUID appId, AuthorizeAndConsumeRequest req) {
        Customer customer = customerRepository
                .findByApplicationIdAndExternalCustomerId(appId, req.externalCustomerId().trim())
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));

        BillableMetric metric = metricRepository
                .findByApplicationIdAndCodeIgnoreCase(appId, req.metricCode().trim())
                .orElseThrow(() -> BillingException.notFound("METRIC_NOT_FOUND", "Metric not found"));

        BigDecimal qty = req.quantity().setScale(4, RoundingMode.HALF_UP);
        String idempKey = req.idempotencyKey().trim();

        var existingEventOpt = eventRepository.findByApplicationIdAndIdempotencyKey(appId, idempKey);
        if (existingEventOpt.isPresent()) {
            return buildDuplicateResponse(existingEventOpt.get(), customer, metric, qty);
        }

        Instant now = Instant.now();
        Subscription sub = subscriptionRepository
                .findByApplicationIdAndCustomerIdAndStatus(appId, customer.getId(), SubscriptionStatus.ACTIVE)
                .filter(s -> s.isActiveAt(now))
                .orElseThrow(() -> BillingException.forbidden("SUBSCRIPTION_INACTIVE", "Customer has no active subscription"));

        entitlementService.assertFeatureEntitled(appId, sub.getPlanVersionId(), req.featureCode());

        PricingPlanVersion version = versionRepository.findByIdAndApplicationId(sub.getPlanVersionId(), appId).orElseThrow();
        PricingPlan plan = planRepository.findByIdAndApplicationId(version.getPlanId(), appId).orElseThrow();
        PlanMetricPricing pmp = metricPricingRepository.findByPlanVersionIdAndMetricId(version.getId(), metric.getId())
                .orElseThrow(() -> BillingException.forbidden("METRIC_NOT_IN_PLAN", "Metric is not configured on customer's plan"));

        aggregateRepository.insertIfAbsent(
                UUID.randomUUID(), appId, customer.getId(), metric.getId(),
                sub.getCurrentPeriodStart(), sub.getCurrentPeriodEnd()
        );
        UsageAggregate agg = aggregateRepository.findForUpdate(
                appId, customer.getId(), metric.getId(), sub.getCurrentPeriodStart()
        ).orElseThrow();

        BigDecimal prevTotal = agg.getTotalQuantity();
        if (!agg.tryAuthorizeAndConsume(metric.getAggregationType(), qty, pmp.getHardLimit(), now)) {
            throw BillingException.forbidden("QUOTA_EXCEEDED",
                    "Quota exceeded for metric '" + metric.getCode() + "'");
        }

        UUID eventId = UUID.randomUUID();
        BigDecimal walletBalance = null;
        if (plan.getBillingMode() == BillingMode.PREPAID) {
            PrepaidHoldPort wallet = prepaidHoldPort.orElseThrow(() ->
                    BillingException.unprocessable("PREPAID_WALLET_UNAVAILABLE", "Prepaid credit wallet is not enabled"));
            List<PricingTier> tiers = tierRepository.findByPlanMetricPricingIdOrderByTierOrderAsc(pmp.getId());
            BigDecimal marginalCost = calculatorService.roundCurrency(
                    calculatorService.calculateMarginalCharge(pmp, tiers, prevTotal, qty)
            );
            walletBalance = wallet.debitDirect(appId, customer.getId(), marginalCost, idempKey, eventId,
                    "Usage charge for " + metric.getCode());
        }

        UsageEvent event = new UsageEvent(
                eventId,
                appId,
                customer.getId(),
                metric.getId(),
                idempKey,
                qty,
                now,
                now,
                sub.getCurrentPeriodStart(),
                sub.getCurrentPeriodEnd(),
                AttributionStatus.ON_TIME,
                "AUTHORIZED",
                sub.getId(),
                null,
                null
        );
        eventRepository.saveAndFlush(event);
        aggregateRepository.save(agg);

        BigDecimal remaining = pmp.getHardLimit() != null
                ? pmp.getHardLimit().subtract(agg.getTotalQuantity()).subtract(agg.getReservedQuantity()).max(BigDecimal.ZERO)
                : null;

        return new AuthorizeAndConsumeResponse(
                true,
                event.getId(),
                customer.getId(),
                metric.getCode(),
                qty,
                agg.getTotalQuantity(),
                pmp.getHardLimit(),
                remaining,
                walletBalance,
                false
        );
    }

    @Transactional(readOnly = true)
    public AuthorizeAndConsumeResponse findDuplicateAfterConflict(UUID appId, AuthorizeAndConsumeRequest req) {
        Customer customer = customerRepository
                .findByApplicationIdAndExternalCustomerId(appId, req.externalCustomerId().trim())
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));
        BillableMetric metric = metricRepository
                .findByApplicationIdAndCodeIgnoreCase(appId, req.metricCode().trim())
                .orElseThrow(() -> BillingException.notFound("METRIC_NOT_FOUND", "Metric not found"));
        UsageEvent existing = eventRepository
                .findByApplicationIdAndIdempotencyKey(appId, req.idempotencyKey().trim())
                .orElseThrow(() -> BillingException.conflict("IDEMPOTENCY_CONFLICT", "Conflicting concurrent request"));
        return buildDuplicateResponse(existing, customer, metric, req.quantity().setScale(4, RoundingMode.HALF_UP));
    }

    private AuthorizeAndConsumeResponse buildDuplicateResponse(UsageEvent existing,
                                                               Customer customer,
                                                               BillableMetric metric,
                                                               BigDecimal requestedQty) {
        boolean same = existing.getCustomerId().equals(customer.getId())
                && existing.getMetricId().equals(metric.getId())
                && existing.getQuantity().compareTo(requestedQty) == 0;
        if (!same) {
            throw BillingException.conflict("IDEMPOTENCY_CONFLICT",
                    "Idempotency key already used with a different payload");
        }
        return new AuthorizeAndConsumeResponse(
                true,
                existing.getId(),
                customer.getId(),
                metric.getCode(),
                existing.getQuantity(),
                null,
                null,
                null,
                null,
                true
        );
    }
}
