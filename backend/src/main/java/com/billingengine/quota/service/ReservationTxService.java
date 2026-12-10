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
import com.billingengine.quota.dto.QuotaDtos.*;
import com.billingengine.quota.entity.ReservationStatus;
import com.billingengine.quota.entity.UsageReservation;
import com.billingengine.quota.repository.UsageReservationRepository;
import com.billingengine.subscription.entity.Subscription;
import com.billingengine.subscription.entity.SubscriptionStatus;
import com.billingengine.subscription.repository.SubscriptionRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Handles atomic reserve -> commit -> release -> expire transitions.
 * Canonical lock ordering is ALWAYS:
 *   1. usage_reservations (FOR UPDATE)
 *   2. usage_aggregates (FOR UPDATE)
 *   3. credit_wallets (FOR UPDATE, Phase 4)
 */
@Service
public class ReservationTxService {

    private final CustomerRepository customerRepository;
    private final BillableMetricRepository metricRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final PricingPlanVersionRepository versionRepository;
    private final PricingPlanRepository planRepository;
    private final PlanMetricPricingRepository metricPricingRepository;
    private final PricingTierRepository tierRepository;
    private final PricingCalculatorService calculatorService;
    private final EntitlementService entitlementService;
    private final UsageAggregateRepository aggregateRepository;
    private final UsageReservationRepository reservationRepository;
    private final UsageEventRepository eventRepository;
    private final Optional<PrepaidHoldPort> prepaidHoldPort;
    private final int defaultTtlSeconds;

    public ReservationTxService(CustomerRepository customerRepository,
                                BillableMetricRepository metricRepository,
                                SubscriptionRepository subscriptionRepository,
                                PricingPlanVersionRepository versionRepository,
                                PricingPlanRepository planRepository,
                                PlanMetricPricingRepository metricPricingRepository,
                                PricingTierRepository tierRepository,
                                PricingCalculatorService calculatorService,
                                EntitlementService entitlementService,
                                UsageAggregateRepository aggregateRepository,
                                UsageReservationRepository reservationRepository,
                                UsageEventRepository eventRepository,
                                @Autowired(required = false) PrepaidHoldPort prepaidHoldPort,
                                @Value("${app.reservations.default-ttl-seconds:300}") int defaultTtlSeconds) {
        this.customerRepository = customerRepository;
        this.metricRepository = metricRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.versionRepository = versionRepository;
        this.planRepository = planRepository;
        this.metricPricingRepository = metricPricingRepository;
        this.tierRepository = tierRepository;
        this.calculatorService = calculatorService;
        this.entitlementService = entitlementService;
        this.aggregateRepository = aggregateRepository;
        this.reservationRepository = reservationRepository;
        this.eventRepository = eventRepository;
        this.prepaidHoldPort = Optional.ofNullable(prepaidHoldPort);
        this.defaultTtlSeconds = defaultTtlSeconds;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ReservationResponse reserveInNewTx(UUID appId, CreateReservationRequest req) {
        Customer customer = customerRepository
                .findByApplicationIdAndExternalCustomerId(appId, req.externalCustomerId().trim())
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));
        BillableMetric metric = metricRepository
                .findByApplicationIdAndCodeIgnoreCase(appId, req.metricCode().trim())
                .orElseThrow(() -> BillingException.notFound("METRIC_NOT_FOUND", "Metric not found"));

        BigDecimal estimatedQty = req.estimatedQuantity().setScale(4, RoundingMode.HALF_UP);
        String idempKey = req.idempotencyKey().trim();

        var existingOpt = reservationRepository.findByApplicationIdAndIdempotencyKey(appId, idempKey);
        if (existingOpt.isPresent()) {
            return buildDuplicateReservationResponse(existingOpt.get(), customer, metric, estimatedQty);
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

        if (!agg.tryReserve(estimatedQty, pmp.getHardLimit(), now)) {
            throw BillingException.forbidden("QUOTA_EXCEEDED",
                    "Insufficient quota to reserve " + estimatedQty + " for metric '" + metric.getCode() + "'");
        }

        BigDecimal reservedAmount = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        BigDecimal walletBalance = null;
        UUID walletId = null;
        if (plan.getBillingMode() == BillingMode.PREPAID) {
            PrepaidHoldPort wallet = prepaidHoldPort.orElseThrow(() ->
                    BillingException.unprocessable("PREPAID_WALLET_UNAVAILABLE", "Prepaid credit wallet is not enabled"));
            List<PricingTier> tiers = tierRepository.findByPlanMetricPricingIdOrderByTierOrderAsc(pmp.getId());
            BigDecimal baseUsedAndReserved = agg.getTotalQuantity().add(agg.getReservedQuantity().subtract(estimatedQty));
            reservedAmount = calculatorService.roundCurrency(
                    calculatorService.calculateMarginalCharge(pmp, tiers, baseUsedAndReserved, estimatedQty)
            ).setScale(4, RoundingMode.HALF_UP);
            PrepaidHoldPort.WalletHoldResult holdResult = wallet.reserveCredits(appId, customer.getId(), reservedAmount);
            walletId = holdResult.walletId();
            walletBalance = holdResult.balance();
        }

        int ttl = req.ttlSeconds() != null ? req.ttlSeconds() : defaultTtlSeconds;
        UsageReservation reservation = new UsageReservation(
                UUID.randomUUID(),
                appId,
                customer.getId(),
                sub.getId(),
                metric.getId(),
                sub.getCurrentPeriodStart(),
                sub.getCurrentPeriodEnd(),
                idempKey,
                estimatedQty,
                reservedAmount,
                now.plusSeconds(ttl),
                now
        );
        if (walletId != null) {
            reservation.attachWallet(walletId);
        }
        reservationRepository.saveAndFlush(reservation);
        aggregateRepository.save(agg);

        BigDecimal remaining = pmp.getHardLimit() != null
                ? pmp.getHardLimit().subtract(agg.getTotalQuantity()).subtract(agg.getReservedQuantity()).max(BigDecimal.ZERO)
                : null;

        return new ReservationResponse(
                reservation.getId(), customer.getId(), customer.getExternalCustomerId(), metric.getCode(),
                reservation.getStatus(), reservation.getReservedQuantity(), null,
                reservation.getReservedAmount(), null, remaining, walletBalance,
                null, reservation.getExpiresAt(), null, false
        );
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ReservationResponse commitInNewTx(UUID appId, UUID reservationId, CommitReservationRequest req) {
        // Canonical Lock 1: usage_reservations FOR UPDATE
        UsageReservation res = reservationRepository.findByIdAndApplicationIdForUpdate(reservationId, appId)
                .orElseThrow(() -> BillingException.notFound("RESERVATION_NOT_FOUND", "Reservation not found"));

        Customer customer = customerRepository.findByIdAndApplicationId(res.getCustomerId(), appId).orElseThrow();
        BillableMetric metric = metricRepository.findById(res.getMetricId()).orElseThrow();
        BigDecimal actualQty = req.actualQuantity().setScale(4, RoundingMode.HALF_UP);
        String commitKey = req.commitIdempotencyKey().trim();

        if (res.getStatus() == ReservationStatus.COMMITTED) {
            if (commitKey.equals(res.getResolutionIdempotencyKey())
                    && res.getCommittedQuantity() != null
                    && res.getCommittedQuantity().compareTo(actualQty) == 0) {
                UUID existingEventId = eventRepository.findByApplicationIdAndIdempotencyKey(appId, commitKey)
                        .map(UsageEvent::getId).orElse(null);
                return new ReservationResponse(
                        res.getId(), customer.getId(), customer.getExternalCustomerId(), metric.getCode(),
                        res.getStatus(), res.getReservedQuantity(), res.getCommittedQuantity(),
                        res.getReservedAmount(), res.getCommittedAmount(), null, null,
                        existingEventId, res.getExpiresAt(), res.getResolvedAt(), true
                );
            }
            throw BillingException.conflict("RESERVATION_ALREADY_COMMITTED", "Reservation already committed with different parameters");
        }

        if (res.getStatus() != ReservationStatus.RESERVED) {
            throw BillingException.conflict("RESERVATION_NOT_ACTIVE", "Reservation is already " + res.getStatus());
        }

        Instant now = Instant.now();
        if (res.getExpiresAt().isBefore(now)) {
            throw BillingException.conflict("RESERVATION_EXPIRED", "Reservation has expired");
        }

        // Canonical Lock 2: usage_aggregates FOR UPDATE
        UsageAggregate agg = aggregateRepository.findForUpdate(
                appId, res.getCustomerId(), res.getMetricId(), res.getPeriodStart()
        ).orElseThrow();

        Subscription sub = subscriptionRepository.findByIdAndApplicationId(res.getSubscriptionId(), appId).orElseThrow();
        PricingPlanVersion version = versionRepository.findByIdAndApplicationId(sub.getPlanVersionId(), appId).orElseThrow();
        PricingPlan plan = planRepository.findByIdAndApplicationId(version.getPlanId(), appId).orElseThrow();
        PlanMetricPricing pmp = metricPricingRepository.findByPlanVersionIdAndMetricId(version.getId(), res.getMetricId()).orElseThrow();

        BigDecimal prevTotal = agg.getTotalQuantity();
        if (!agg.tryCommitReservation(metric.getAggregationType(), res.getReservedQuantity(), actualQty, pmp.getHardLimit(), now)) {
            throw BillingException.forbidden("QUOTA_EXCEEDED_ON_COMMIT",
                    "Actual usage exceeds available hard quota; release reservation or reduce committed quantity before expiration");
        }

        UUID eventId = UUID.randomUUID();
        BigDecimal actualAmount = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        BigDecimal walletBalance = null;
        if (plan.getBillingMode() == BillingMode.PREPAID) {
            PrepaidHoldPort wallet = prepaidHoldPort.orElseThrow(() ->
                    BillingException.unprocessable("PREPAID_WALLET_UNAVAILABLE", "Prepaid credit wallet is not enabled"));
            List<PricingTier> tiers = tierRepository.findByPlanMetricPricingIdOrderByTierOrderAsc(pmp.getId());
            actualAmount = calculatorService.roundCurrency(
                    calculatorService.calculateMarginalCharge(pmp, tiers, prevTotal, actualQty)
            ).setScale(4, RoundingMode.HALF_UP);
            walletBalance = wallet.commitReservedCredits(appId, customer.getId(), res.getReservedAmount(), actualAmount,
                    commitKey, eventId, "Reservation commit for " + metric.getCode());
        }

        UsageEvent event = new UsageEvent(
                eventId,
                appId,
                customer.getId(),
                metric.getId(),
                commitKey,
                actualQty,
                now,
                now,
                res.getPeriodStart(),
                res.getPeriodEnd(),
                AttributionStatus.ON_TIME,
                "AUTHORIZED",
                sub.getId(),
                res.getId(),
                null
        );
        eventRepository.saveAndFlush(event);
        aggregateRepository.save(agg);

        res.markCommitted(actualQty, actualAmount, commitKey, now);
        reservationRepository.save(res);

        BigDecimal remaining = pmp.getHardLimit() != null
                ? pmp.getHardLimit().subtract(agg.getTotalQuantity()).subtract(agg.getReservedQuantity()).max(BigDecimal.ZERO)
                : null;

        return new ReservationResponse(
                res.getId(), customer.getId(), customer.getExternalCustomerId(), metric.getCode(),
                res.getStatus(), res.getReservedQuantity(), res.getCommittedQuantity(),
                res.getReservedAmount(), res.getCommittedAmount(), remaining, walletBalance,
                event.getId(), res.getExpiresAt(), res.getResolvedAt(), false
        );
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ReservationResponse releaseInNewTx(UUID appId, UUID reservationId, ReleaseReservationRequest req) {
        // Canonical Lock 1: usage_reservations FOR UPDATE
        UsageReservation res = reservationRepository.findByIdAndApplicationIdForUpdate(reservationId, appId)
                .orElseThrow(() -> BillingException.notFound("RESERVATION_NOT_FOUND", "Reservation not found"));

        Customer customer = customerRepository.findByIdAndApplicationId(res.getCustomerId(), appId).orElseThrow();
        BillableMetric metric = metricRepository.findById(res.getMetricId()).orElseThrow();

        if (res.getStatus() == ReservationStatus.RELEASED || res.getStatus() == ReservationStatus.EXPIRED) {
            return new ReservationResponse(
                    res.getId(), customer.getId(), customer.getExternalCustomerId(), metric.getCode(),
                    res.getStatus(), res.getReservedQuantity(), res.getCommittedQuantity(),
                    res.getReservedAmount(), res.getCommittedAmount(), null, null,
                    null, res.getExpiresAt(), res.getResolvedAt(), true
            );
        }

        if (res.getStatus() == ReservationStatus.COMMITTED) {
            throw BillingException.conflict("RESERVATION_ALREADY_COMMITTED", "Cannot release an already committed reservation");
        }

        // Canonical Lock 2: usage_aggregates FOR UPDATE
        UsageAggregate agg = aggregateRepository.findForUpdate(
                appId, res.getCustomerId(), res.getMetricId(), res.getPeriodStart()
        ).orElseThrow();

        Instant now = Instant.now();
        agg.releaseReservation(res.getReservedQuantity(), now);
        aggregateRepository.save(agg);

        if (res.getReservedAmount().compareTo(BigDecimal.ZERO) > 0 && prepaidHoldPort.isPresent()) {
            prepaidHoldPort.get().releaseReservedCredits(appId, customer.getId(), res.getReservedAmount());
        }

        String releaseKey = (req != null && req.releaseIdempotencyKey() != null) ? req.releaseIdempotencyKey().trim() : null;
        res.markReleased(releaseKey, now);
        reservationRepository.save(res);

        return new ReservationResponse(
                res.getId(), customer.getId(), customer.getExternalCustomerId(), metric.getCode(),
                res.getStatus(), res.getReservedQuantity(), null,
                res.getReservedAmount(), null, null, null,
                null, res.getExpiresAt(), res.getResolvedAt(), false
        );
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean expireSingleInNewTx(UUID reservationId, Instant now) {
        // Canonical Lock 1: usage_reservations FOR UPDATE SKIP LOCKED
        Optional<UsageReservation> lockedOpt = reservationRepository.lockExpiredForUpdateSkipLocked(reservationId, now);
        if (lockedOpt.isEmpty()) {
            return false;
        }
        UsageReservation res = lockedOpt.get();

        // Canonical Lock 2: usage_aggregates FOR UPDATE
        UsageAggregate agg = aggregateRepository.findForUpdate(
                res.getApplicationId(), res.getCustomerId(), res.getMetricId(), res.getPeriodStart()
        ).orElseThrow();

        agg.releaseReservation(res.getReservedQuantity(), now);
        aggregateRepository.save(agg);

        if (res.getReservedAmount().compareTo(BigDecimal.ZERO) > 0 && prepaidHoldPort.isPresent()) {
            prepaidHoldPort.get().releaseReservedCredits(res.getApplicationId(), res.getCustomerId(), res.getReservedAmount());
        }

        res.markExpired(now);
        reservationRepository.save(res);
        return true;
    }

    @Transactional(readOnly = true)
    public ReservationResponse findDuplicateReservationAfterConflict(UUID appId, CreateReservationRequest req) {
        Customer customer = customerRepository
                .findByApplicationIdAndExternalCustomerId(appId, req.externalCustomerId().trim())
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));
        BillableMetric metric = metricRepository
                .findByApplicationIdAndCodeIgnoreCase(appId, req.metricCode().trim())
                .orElseThrow(() -> BillingException.notFound("METRIC_NOT_FOUND", "Metric not found"));
        UsageReservation existing = reservationRepository
                .findByApplicationIdAndIdempotencyKey(appId, req.idempotencyKey().trim())
                .orElseThrow(() -> BillingException.conflict("IDEMPOTENCY_CONFLICT", "Conflicting reservation request"));
        return buildDuplicateReservationResponse(existing, customer, metric, req.estimatedQuantity().setScale(4, RoundingMode.HALF_UP));
    }

    private ReservationResponse buildDuplicateReservationResponse(UsageReservation existing,
                                                                  Customer customer,
                                                                  BillableMetric metric,
                                                                  BigDecimal requestedQty) {
        boolean same = existing.getCustomerId().equals(customer.getId())
                && existing.getMetricId().equals(metric.getId())
                && existing.getReservedQuantity().compareTo(requestedQty) == 0;
        if (!same) {
            throw BillingException.conflict("IDEMPOTENCY_CONFLICT",
                    "Reservation idempotency key already used with a different payload");
        }
        return new ReservationResponse(
                existing.getId(), customer.getId(), customer.getExternalCustomerId(), metric.getCode(),
                existing.getStatus(), existing.getReservedQuantity(), existing.getCommittedQuantity(),
                existing.getReservedAmount(), existing.getCommittedAmount(), null, null,
                null, existing.getExpiresAt(), existing.getResolvedAt(), true
        );
    }
}
