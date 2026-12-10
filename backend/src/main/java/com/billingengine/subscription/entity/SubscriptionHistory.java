package com.billingengine.subscription.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "subscription_history")
public class SubscriptionHistory {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "subscription_id", nullable = false)
    private UUID subscriptionId;

    @Column(name = "from_plan_version_id")
    private UUID fromPlanVersionId;

    @Column(name = "to_plan_version_id", nullable = false)
    private UUID toPlanVersionId;

    @Column(nullable = false, length = 30)
    private String action;

    @Column(name = "changed_at", nullable = false, updatable = false)
    private Instant changedAt;

    protected SubscriptionHistory() {}

    public SubscriptionHistory(UUID id, UUID applicationId, UUID subscriptionId,
                               UUID fromPlanVersionId, UUID toPlanVersionId,
                               String action, Instant changedAt) {
        this.id = id;
        this.applicationId = applicationId;
        this.subscriptionId = subscriptionId;
        this.fromPlanVersionId = fromPlanVersionId;
        this.toPlanVersionId = toPlanVersionId;
        this.action = action;
        this.changedAt = changedAt;
    }

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getSubscriptionId() { return subscriptionId; }
    public UUID getFromPlanVersionId() { return fromPlanVersionId; }
    public UUID getToPlanVersionId() { return toPlanVersionId; }
    public String getAction() { return action; }
    public Instant getChangedAt() { return changedAt; }
}
