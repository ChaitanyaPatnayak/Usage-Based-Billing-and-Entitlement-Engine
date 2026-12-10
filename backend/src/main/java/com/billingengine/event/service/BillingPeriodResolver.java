package com.billingengine.event.service;

import com.billingengine.application.entity.Application;
import com.billingengine.common.exception.BillingException;
import com.billingengine.customer.entity.Customer;
import com.billingengine.event.entity.AttributionStatus;
import com.billingengine.event.entity.CustomerBillingPeriod;
import com.billingengine.event.repository.CustomerBillingPeriodRepository;
import com.billingengine.subscription.entity.Subscription;
import com.billingengine.subscription.entity.SubscriptionStatus;
import com.billingengine.subscription.repository.SubscriptionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

@Service
public class BillingPeriodResolver {

    private static final long MAX_FUTURE_SKEW_SECONDS = 300;

    private final CustomerBillingPeriodRepository periodRepository;
    private final SubscriptionRepository subscriptionRepository;

    public BillingPeriodResolver(CustomerBillingPeriodRepository periodRepository,
                                 SubscriptionRepository subscriptionRepository) {
        this.periodRepository = periodRepository;
        this.subscriptionRepository = subscriptionRepository;
    }

    public PeriodWindow calendarMonth(Instant instant) {
        ZonedDateTime utc = instant.atZone(ZoneOffset.UTC);
        ZonedDateTime startZdt = utc.withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS);
        return new PeriodWindow(startZdt.toInstant(), startZdt.plusMonths(1).toInstant());
    }

    /**
     * Resolves current open billing period: uses the customer's ACTIVE subscription period if present,
     * falling back to UTC calendar months to preserve Phase 2 subscriptionless metering behavior.
     */
    @Transactional(readOnly = true)
    public PeriodWindow resolveCurrentOpenPeriod(UUID appId, UUID customerId, Instant now) {
        return subscriptionRepository
                .findByApplicationIdAndCustomerIdAndStatus(appId, customerId, SubscriptionStatus.ACTIVE)
                .filter(sub -> sub.isActiveAt(now))
                .map(sub -> new PeriodWindow(sub.getCurrentPeriodStart(), sub.getCurrentPeriodEnd()))
                .orElseGet(() -> calendarMonth(now));
    }

    @Transactional(readOnly = true)
    public AttributionDecision resolveForEvent(Application app, Customer customer, Instant occurredAt, Instant now) {
        if (occurredAt.isAfter(now.plusSeconds(MAX_FUTURE_SKEW_SECONDS))) {
            throw BillingException.badRequest(
                    "FUTURE_EVENT_REJECTED",
                    "occurredAt cannot be more than 5 minutes in the future"
            );
        }

        Optional<Subscription> activeSubOpt = subscriptionRepository
                .findByApplicationIdAndCustomerIdAndStatus(app.getId(), customer.getId(), SubscriptionStatus.ACTIVE)
                .filter(sub -> sub.isActiveAt(now));

        PeriodWindow currentPeriod = activeSubOpt
                .map(sub -> new PeriodWindow(sub.getCurrentPeriodStart(), sub.getCurrentPeriodEnd()))
                .orElseGet(() -> calendarMonth(now));

        if (!occurredAt.isBefore(currentPeriod.start())) {
            return new AttributionDecision(currentPeriod, AttributionStatus.ON_TIME,
                    activeSubOpt.map(Subscription::getId).orElse(null));
        }

        long ageDays = ChronoUnit.DAYS.between(occurredAt, now);
        if (ageDays > app.getLateEventMaxDays()) {
            throw BillingException.unprocessable(
                    "LATE_EVENT_EXPIRED",
                    "Event occurred " + ageDays + " days ago, exceeding lateEventMaxDays (" + app.getLateEventMaxDays() + ")"
            );
        }

        PeriodWindow eventPeriod = calendarMonth(occurredAt);
        Optional<CustomerBillingPeriod> historical = periodRepository
                .findByApplicationIdAndCustomerIdAndPeriodStart(app.getId(), customer.getId(), eventPeriod.start());

        if (historical.isPresent() && historical.get().isFinalized()) {
            if ("REJECT_AFTER_FINALIZATION".equals(app.getLateEventPolicy())) {
                throw BillingException.unprocessable(
                        "BILLING_PERIOD_FINALIZED",
                        "Billing period starting " + eventPeriod.start() + " is already finalized"
                );
            }
            return new AttributionDecision(currentPeriod, AttributionStatus.LATE_ROLLED_OVER,
                    activeSubOpt.map(Subscription::getId).orElse(null));
        }

        return new AttributionDecision(eventPeriod, AttributionStatus.DELAYED_OPEN_PERIOD, null);
    }

    @Transactional
    public CustomerBillingPeriod finalizePeriod(UUID appId, UUID customerId, Instant anyInstantInPeriod) {
        PeriodWindow window = calendarMonth(anyInstantInPeriod);
        return finalizeWindow(appId, customerId, window.start(), window.end());
    }

    @Transactional
    public CustomerBillingPeriod finalizeWindow(UUID appId, UUID customerId, Instant periodStart, Instant periodEnd) {
        Instant now = Instant.now();
        CustomerBillingPeriod period = periodRepository
                .findByApplicationIdAndCustomerIdAndPeriodStart(appId, customerId, periodStart)
                .orElseGet(() -> new CustomerBillingPeriod(
                        UUID.randomUUID(), appId, customerId, periodStart, periodEnd, "OPEN", now
                ));
        period.finalizePeriod(now);
        return periodRepository.save(period);
    }

    public record PeriodWindow(Instant start, Instant end) {}

    public record AttributionDecision(PeriodWindow period, AttributionStatus status, UUID subscriptionId) {}
}
