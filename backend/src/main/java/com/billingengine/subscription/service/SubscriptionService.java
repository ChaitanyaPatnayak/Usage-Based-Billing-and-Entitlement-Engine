package com.billingengine.subscription.service;

import com.billingengine.application.service.ApplicationService;
import com.billingengine.audit.service.AuditService;
import com.billingengine.common.exception.BillingException;
import com.billingengine.customer.entity.Customer;
import com.billingengine.customer.repository.CustomerRepository;
import com.billingengine.event.repository.UsageAggregateRepository;
import com.billingengine.pricing.entity.BillingInterval;
import com.billingengine.pricing.entity.PlanMetricPricing;
import com.billingengine.pricing.entity.PricingPlan;
import com.billingengine.pricing.entity.PricingPlanVersion;
import com.billingengine.pricing.repository.PlanMetricPricingRepository;
import com.billingengine.pricing.repository.PricingPlanRepository;
import com.billingengine.pricing.repository.PricingPlanVersionRepository;
import com.billingengine.subscription.dto.SubscriptionDtos.*;
import com.billingengine.subscription.entity.Subscription;
import com.billingengine.subscription.entity.SubscriptionHistory;
import com.billingengine.subscription.entity.SubscriptionStatus;
import com.billingengine.subscription.repository.SubscriptionHistoryRepository;
import com.billingengine.subscription.repository.SubscriptionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class SubscriptionService {

    private final ApplicationService applicationService;
    private final CustomerRepository customerRepository;
    private final PricingPlanRepository planRepository;
    private final PricingPlanVersionRepository versionRepository;
    private final PlanMetricPricingRepository metricPricingRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final SubscriptionHistoryRepository historyRepository;
    private final UsageAggregateRepository aggregateRepository;
    private final AuditService auditService;

    public SubscriptionService(ApplicationService applicationService,
                               CustomerRepository customerRepository,
                               PricingPlanRepository planRepository,
                               PricingPlanVersionRepository versionRepository,
                               PlanMetricPricingRepository metricPricingRepository,
                               SubscriptionRepository subscriptionRepository,
                               SubscriptionHistoryRepository historyRepository,
                               UsageAggregateRepository aggregateRepository,
                               AuditService auditService) {
        this.applicationService = applicationService;
        this.customerRepository = customerRepository;
        this.planRepository = planRepository;
        this.versionRepository = versionRepository;
        this.metricPricingRepository = metricPricingRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.historyRepository = historyRepository;
        this.aggregateRepository = aggregateRepository;
        this.auditService = auditService;
    }

    @Transactional
    public SubscriptionResponse assignOrChangePlan(UUID developerId, UUID appId, UUID customerId, AssignPlanRequest req) {
        applicationService.getOwnedApplication(developerId, appId);

        Customer customer = customerRepository.findByIdAndApplicationId(customerId, appId)
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));

        PricingPlan plan = planRepository.findByIdAndApplicationId(req.planId(), appId)
                .orElseThrow(() -> BillingException.notFound("PLAN_NOT_FOUND", "Pricing plan not found"));

        PricingPlanVersion latestVersion = versionRepository
                .findTopByPlanIdAndPublishedTrueOrderByVersionNumberDesc(plan.getId())
                .orElseThrow(() -> BillingException.badRequest("PLAN_NO_VERSION", "Pricing plan has no published version"));

        Instant now = Instant.now();
        var activeOpt = subscriptionRepository.findByApplicationIdAndCustomerIdAndStatus(
                appId, customer.getId(), SubscriptionStatus.ACTIVE
        );

        Subscription sub;
        if (activeOpt.isPresent()) {
            sub = activeOpt.get();
            UUID prevVersionId = sub.getPlanVersionId();
            Instant newStart = null;
            Instant newEnd = null;
            if (req.resetPeriodOnChange()) {
                newStart = req.startAt() != null ? req.startAt() : now;
                newEnd = computePeriodEnd(newStart, plan.getBillingInterval());
            }
            sub.changePlanVersion(latestVersion.getId(), newStart, newEnd, now);
            subscriptionRepository.save(sub);

            historyRepository.save(new SubscriptionHistory(
                    UUID.randomUUID(), appId, sub.getId(), prevVersionId, latestVersion.getId(), "PLAN_CHANGED", now
            ));
            auditService.record(appId, "DEVELOPER", developerId.toString(),
                    "SUBSCRIPTION_PLAN_CHANGED", "SUBSCRIPTION", sub.getId().toString(),
                    Map.of("planCode", plan.getCode(), "versionNumber", latestVersion.getVersionNumber()));
        } else {
            Instant start = req.startAt() != null ? req.startAt() : now;
            Instant end = computePeriodEnd(start, plan.getBillingInterval());
            sub = new Subscription(
                    UUID.randomUUID(), appId, customer.getId(), latestVersion.getId(),
                    SubscriptionStatus.ACTIVE, start, end, start, now
            );
            subscriptionRepository.save(sub);

            historyRepository.save(new SubscriptionHistory(
                    UUID.randomUUID(), appId, sub.getId(), null, latestVersion.getId(), "CREATED", now
            ));
            auditService.record(appId, "DEVELOPER", developerId.toString(),
                    "SUBSCRIPTION_CREATED", "SUBSCRIPTION", sub.getId().toString(),
                    Map.of("planCode", plan.getCode(), "versionNumber", latestVersion.getVersionNumber()));
        }

        preInitializeAggregates(appId, customer.getId(), latestVersion.getId(),
                sub.getCurrentPeriodStart(), sub.getCurrentPeriodEnd());

        return toResponse(sub, plan, latestVersion);
    }

    @Transactional
    public SubscriptionResponse renewSubscription(UUID developerId, UUID appId, UUID subscriptionId) {
        applicationService.getOwnedApplication(developerId, appId);
        Subscription sub = subscriptionRepository.findByIdAndApplicationId(subscriptionId, appId)
                .orElseThrow(() -> BillingException.notFound("SUBSCRIPTION_NOT_FOUND", "Subscription not found"));

        if (sub.getStatus() != SubscriptionStatus.ACTIVE) {
            throw BillingException.conflict("SUBSCRIPTION_NOT_ACTIVE", "Only active subscriptions can be renewed");
        }

        PricingPlanVersion version = versionRepository.findByIdAndApplicationId(sub.getPlanVersionId(), appId)
                .orElseThrow(() -> BillingException.notFound("PLAN_VERSION_NOT_FOUND", "Plan version not found"));
        PricingPlan plan = planRepository.findByIdAndApplicationId(version.getPlanId(), appId)
                .orElseThrow(() -> BillingException.notFound("PLAN_NOT_FOUND", "Pricing plan not found"));

        Instant now = Instant.now();
        Instant nextStart = sub.getCurrentPeriodEnd();
        Instant nextEnd = computePeriodEnd(nextStart, plan.getBillingInterval());
        sub.renew(nextStart, nextEnd, now);
        subscriptionRepository.save(sub);

        historyRepository.save(new SubscriptionHistory(
                UUID.randomUUID(), appId, sub.getId(), version.getId(), version.getId(), "RENEWED", now
        ));
        preInitializeAggregates(appId, sub.getCustomerId(), version.getId(), nextStart, nextEnd);

        auditService.record(appId, "DEVELOPER", developerId.toString(),
                "SUBSCRIPTION_RENEWED", "SUBSCRIPTION", sub.getId().toString(),
                Map.of("periodStart", nextStart.toString(), "periodEnd", nextEnd.toString()));

        return toResponse(sub, plan, version);
    }

    @Transactional
    public SubscriptionResponse cancelSubscription(UUID developerId, UUID appId, UUID subscriptionId) {
        applicationService.getOwnedApplication(developerId, appId);
        Subscription sub = subscriptionRepository.findByIdAndApplicationId(subscriptionId, appId)
                .orElseThrow(() -> BillingException.notFound("SUBSCRIPTION_NOT_FOUND", "Subscription not found"));

        if (sub.getStatus() == SubscriptionStatus.CANCELLED) {
            throw BillingException.conflict("SUBSCRIPTION_ALREADY_CANCELLED", "Subscription is already cancelled");
        }

        Instant now = Instant.now();
        sub.cancel(now);
        subscriptionRepository.save(sub);

        historyRepository.save(new SubscriptionHistory(
                UUID.randomUUID(), appId, sub.getId(), sub.getPlanVersionId(), sub.getPlanVersionId(), "CANCELLED", now
        ));
        auditService.record(appId, "DEVELOPER", developerId.toString(),
                "SUBSCRIPTION_CANCELLED", "SUBSCRIPTION", sub.getId().toString(), Map.of());

        PricingPlanVersion version = versionRepository.findByIdAndApplicationId(sub.getPlanVersionId(), appId).orElseThrow();
        PricingPlan plan = planRepository.findByIdAndApplicationId(version.getPlanId(), appId).orElseThrow();
        return toResponse(sub, plan, version);
    }

    @Transactional(readOnly = true)
    public List<SubscriptionDetailResponse> listCustomerSubscriptions(UUID developerId, UUID appId, UUID customerId) {
        applicationService.getOwnedApplication(developerId, appId);
        customerRepository.findByIdAndApplicationId(customerId, appId)
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));
        return mapSubscriptionDetails(appId,
                subscriptionRepository.findByApplicationIdAndCustomerIdOrderByCreatedAtDesc(appId, customerId));
    }

    @Transactional(readOnly = true)
    public List<SubscriptionDetailResponse> listAppSubscriptions(UUID developerId, UUID appId) {
        applicationService.getOwnedApplication(developerId, appId);
        return mapSubscriptionDetails(appId,
                subscriptionRepository.findByApplicationIdOrderByCreatedAtDesc(appId));
    }

    @Transactional(readOnly = true)
    public List<SubscriptionDetailResponse> listCustomerSubscriptionsForPortal(UUID appId, UUID customerId) {
        customerRepository.findByIdAndApplicationId(customerId, appId)
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));
        return mapSubscriptionDetails(appId,
                subscriptionRepository.findByApplicationIdAndCustomerIdOrderByCreatedAtDesc(appId, customerId));
    }

    private List<SubscriptionDetailResponse> mapSubscriptionDetails(UUID appId, List<Subscription> subscriptions) {
        return subscriptions.stream()
                .map(sub -> {
                    PricingPlanVersion version = versionRepository.findByIdAndApplicationId(sub.getPlanVersionId(), appId).orElseThrow();
                    PricingPlan plan = planRepository.findByIdAndApplicationId(version.getPlanId(), appId).orElseThrow();
                    List<SubscriptionHistoryResponse> hist = historyRepository
                            .findBySubscriptionIdOrderByChangedAtDesc(sub.getId())
                            .stream()
                            .map(h -> new SubscriptionHistoryResponse(
                                    h.getId(), h.getSubscriptionId(), h.getFromPlanVersionId(),
                                    h.getToPlanVersionId(), h.getAction(), h.getChangedAt()))
                            .toList();
                    return new SubscriptionDetailResponse(toResponse(sub, plan, version), hist);
                })
                .toList();
    }

    private void preInitializeAggregates(UUID appId, UUID customerId, UUID planVersionId,
                                         Instant periodStart, Instant periodEnd) {
        List<PlanMetricPricing> pricings = metricPricingRepository.findByPlanVersionId(planVersionId);
        for (PlanMetricPricing pmp : pricings) {
            aggregateRepository.insertIfAbsent(
                    UUID.randomUUID(), appId, customerId, pmp.getMetricId(), periodStart, periodEnd
            );
        }
    }

    private Instant computePeriodEnd(Instant start, BillingInterval interval) {
        ZonedDateTime zdt = start.atZone(ZoneOffset.UTC);
        return (interval == BillingInterval.YEARLY ? zdt.plusYears(1) : zdt.plusMonths(1)).toInstant();
    }

    private SubscriptionResponse toResponse(Subscription sub, PricingPlan plan, PricingPlanVersion version) {
        return new SubscriptionResponse(
                sub.getId(),
                sub.getApplicationId(),
                sub.getCustomerId(),
                plan.getId(),
                plan.getCode(),
                plan.getName(),
                version.getId(),
                version.getVersionNumber(),
                plan.getBillingMode(),
                plan.getBillingInterval(),
                sub.getStatus(),
                sub.getCurrentPeriodStart(),
                sub.getCurrentPeriodEnd(),
                sub.getStartedAt(),
                sub.getCancelledAt()
        );
    }
}
