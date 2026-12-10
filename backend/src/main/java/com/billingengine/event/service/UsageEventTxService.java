package com.billingengine.event.service;

import com.billingengine.application.entity.Application;
import com.billingengine.application.repository.ApplicationRepository;
import com.billingengine.common.exception.BillingException;
import com.billingengine.customer.entity.Customer;
import com.billingengine.customer.repository.CustomerRepository;
import com.billingengine.event.dto.UsageDtos.IngestUsageEventRequest;
import com.billingengine.event.dto.UsageDtos.UsageEventResponse;
import com.billingengine.event.entity.UsageAggregate;
import com.billingengine.event.entity.UsageEvent;
import com.billingengine.event.repository.UsageAggregateRepository;
import com.billingengine.event.repository.UsageEventRepository;
import com.billingengine.event.service.BillingPeriodResolver.AttributionDecision;
import com.billingengine.metering.entity.BillableMetric;
import com.billingengine.metering.repository.BillableMetricRepository;
import com.billingengine.pricing.entity.BillingMode;
import com.billingengine.pricing.repository.PricingPlanRepository;
import com.billingengine.pricing.repository.PricingPlanVersionRepository;
import com.billingengine.subscription.repository.SubscriptionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

@Service
public class UsageEventTxService {

    private final ApplicationRepository applicationRepository;
    private final CustomerRepository customerRepository;
    private final BillableMetricRepository metricRepository;
    private final UsageEventRepository usageEventRepository;
    private final UsageAggregateRepository usageAggregateRepository;
    private final BillingPeriodResolver periodResolver;
    private final SubscriptionRepository subscriptionRepository;
    private final PricingPlanVersionRepository versionRepository;
    private final PricingPlanRepository planRepository;

    public UsageEventTxService(ApplicationRepository applicationRepository,
                               CustomerRepository customerRepository,
                               BillableMetricRepository metricRepository,
                               UsageEventRepository usageEventRepository,
                               UsageAggregateRepository usageAggregateRepository,
                               BillingPeriodResolver periodResolver,
                               SubscriptionRepository subscriptionRepository,
                               PricingPlanVersionRepository versionRepository,
                               PricingPlanRepository planRepository) {
        this.applicationRepository = applicationRepository;
        this.customerRepository = customerRepository;
        this.metricRepository = metricRepository;
        this.usageEventRepository = usageEventRepository;
        this.usageAggregateRepository = usageAggregateRepository;
        this.periodResolver = periodResolver;
        this.subscriptionRepository = subscriptionRepository;
        this.versionRepository = versionRepository;
        this.planRepository = planRepository;
    }

    /**
     * Executes event validation, attribution, persistence, and atomic aggregate update in a fresh transaction.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UsageEventResponse ingestInNewTransaction(UUID appId, IngestUsageEventRequest req) {
        Application app = applicationRepository.findById(appId)
                .orElseThrow(() -> BillingException.notFound("APPLICATION_NOT_FOUND", "Application not found"));

        Customer customer = customerRepository
                .findByApplicationIdAndExternalCustomerId(appId, req.externalCustomerId().trim())
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found for application"));

        BillableMetric metric = metricRepository
                .findByApplicationIdAndCodeIgnoreCase(appId, req.metricCode().trim())
                .orElseThrow(() -> BillingException.notFound("METRIC_NOT_FOUND", "Billable metric not found"));

        BigDecimal normalizedQty = req.quantity().setScale(4, RoundingMode.HALF_UP);
        String idempKey = req.idempotencyKey().trim();

        var existingOpt = usageEventRepository.findByApplicationIdAndIdempotencyKey(appId, idempKey);
        if (existingOpt.isPresent()) {
            return verifyAndBuildDuplicate(existingOpt.get(), customer, metric, normalizedQty);
        }

        Instant now = Instant.now();
        Instant occurredAt = req.occurredAt() != null ? req.occurredAt() : now;
        AttributionDecision decision = periodResolver.resolveForEvent(app, customer, occurredAt, now);

        if (decision.subscriptionId() != null) {
            subscriptionRepository.findByIdAndApplicationId(decision.subscriptionId(), appId)
                    .flatMap(sub -> versionRepository.findByIdAndApplicationId(sub.getPlanVersionId(), appId))
                    .flatMap(ver -> planRepository.findByIdAndApplicationId(ver.getPlanId(), appId))
                    .ifPresent(plan -> {
                        if (plan.getBillingMode() == BillingMode.PREPAID) {
                            throw BillingException.unprocessable(
                                    "PREPAID_REQUIRES_AUTHORIZATION",
                                    "Prepaid plans must record usage through /sdk/usage/authorize-and-consume or /sdk/usage/reservations"
                            );
                        }
                    });
        }

        UsageEvent event = new UsageEvent(
                UUID.randomUUID(),
                appId,
                customer.getId(),
                metric.getId(),
                idempKey,
                normalizedQty,
                occurredAt,
                now,
                decision.period().start(),
                decision.period().end(),
                decision.status(),
                "RECORDED",
                decision.subscriptionId(),
                null,
                req.metadata()
        );
        usageEventRepository.saveAndFlush(event);

        usageAggregateRepository.insertIfAbsent(
                UUID.randomUUID(),
                appId,
                customer.getId(),
                metric.getId(),
                decision.period().start(),
                decision.period().end()
        );

        UsageAggregate aggregate = usageAggregateRepository.findForUpdate(
                        appId, customer.getId(), metric.getId(), decision.period().start())
                .orElseThrow(() -> new IllegalStateException("UsageAggregate missing after insertIfAbsent"));

        aggregate.applyEvent(metric.getAggregationType(), normalizedQty, now);
        usageAggregateRepository.save(aggregate);

        return new UsageEventResponse(
                event.getId(),
                appId,
                customer.getId(),
                customer.getExternalCustomerId(),
                metric.getCode(),
                event.getQuantity(),
                event.getOccurredAt(),
                event.getReceivedAt(),
                event.getAttributedPeriodStart(),
                event.getAttributedPeriodEnd(),
                event.getAttributionStatus(),
                false
        );
    }

    @Transactional(readOnly = true)
    public UsageEventResponse findDuplicateAfterConflict(UUID appId, IngestUsageEventRequest req) {
        UsageEvent existing = usageEventRepository
                .findByApplicationIdAndIdempotencyKey(appId, req.idempotencyKey().trim())
                .orElseThrow(() -> BillingException.conflict("IDEMPOTENCY_CONFLICT", "Conflicting concurrent event"));

        Customer customer = customerRepository
                .findByApplicationIdAndExternalCustomerId(appId, req.externalCustomerId().trim())
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));

        BillableMetric metric = metricRepository
                .findByApplicationIdAndCodeIgnoreCase(appId, req.metricCode().trim())
                .orElseThrow(() -> BillingException.notFound("METRIC_NOT_FOUND", "Billable metric not found"));

        BigDecimal normalizedQty = req.quantity().setScale(4, RoundingMode.HALF_UP);
        return verifyAndBuildDuplicate(existing, customer, metric, normalizedQty);
    }

    private UsageEventResponse verifyAndBuildDuplicate(UsageEvent existing,
                                                       Customer customer,
                                                       BillableMetric metric,
                                                       BigDecimal requestedQty) {
        boolean samePayload = existing.getCustomerId().equals(customer.getId())
                && existing.getMetricId().equals(metric.getId())
                && existing.getQuantity().compareTo(requestedQty) == 0;

        if (!samePayload) {
            throw BillingException.conflict(
                    "IDEMPOTENCY_CONFLICT",
                    "Idempotency key '" + existing.getIdempotencyKey() + "' was already used with a different payload"
            );
        }

        return new UsageEventResponse(
                existing.getId(),
                existing.getApplicationId(),
                existing.getCustomerId(),
                customer.getExternalCustomerId(),
                metric.getCode(),
                existing.getQuantity(),
                existing.getOccurredAt(),
                existing.getReceivedAt(),
                existing.getAttributedPeriodStart(),
                existing.getAttributedPeriodEnd(),
                existing.getAttributionStatus(),
                true
        );
    }
}
