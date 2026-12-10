package com.billingengine.subscription.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "subscriptions")
public class Subscription {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "plan_version_id", nullable = false)
    private UUID planVersionId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SubscriptionStatus status;

    @Column(name = "current_period_start", nullable = false)
    private Instant currentPeriodStart;

    @Column(name = "current_period_end", nullable = false)
    private Instant currentPeriodEnd;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Subscription() {}

    public Subscription(UUID id, UUID applicationId, UUID customerId, UUID planVersionId,
                        SubscriptionStatus status, Instant currentPeriodStart, Instant currentPeriodEnd,
                        Instant startedAt, Instant now) {
        this.id = id;
        this.applicationId = applicationId;
        this.customerId = customerId;
        this.planVersionId = planVersionId;
        this.status = status;
        this.currentPeriodStart = currentPeriodStart;
        this.currentPeriodEnd = currentPeriodEnd;
        this.startedAt = startedAt;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getCustomerId() { return customerId; }
    public UUID getPlanVersionId() { return planVersionId; }
    public SubscriptionStatus getStatus() { return status; }
    public Instant getCurrentPeriodStart() { return currentPeriodStart; }
    public Instant getCurrentPeriodEnd() { return currentPeriodEnd; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getCancelledAt() { return cancelledAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public boolean isActiveAt(Instant now) {
        return status == SubscriptionStatus.ACTIVE && currentPeriodEnd.isAfter(now);
    }

    public void changePlanVersion(UUID newPlanVersionId, Instant newStart, Instant newEnd, Instant now) {
        this.planVersionId = newPlanVersionId;
        if (newStart != null && newEnd != null) {
            this.currentPeriodStart = newStart;
            this.currentPeriodEnd = newEnd;
        }
        this.updatedAt = now;
    }

    public void renew(Instant newStart, Instant newEnd, Instant now) {
        this.currentPeriodStart = newStart;
        this.currentPeriodEnd = newEnd;
        this.updatedAt = now;
    }

    public void cancel(Instant now) {
        this.status = SubscriptionStatus.CANCELLED;
        this.cancelledAt = now;
        this.updatedAt = now;
    }
}
