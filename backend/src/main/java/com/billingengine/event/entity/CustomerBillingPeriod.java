package com.billingengine.event.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "customer_billing_periods")
public class CustomerBillingPeriod {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "period_start", nullable = false)
    private Instant periodStart;

    @Column(name = "period_end", nullable = false)
    private Instant periodEnd;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "finalized_at")
    private Instant finalizedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CustomerBillingPeriod() {}

    public CustomerBillingPeriod(UUID id, UUID applicationId, UUID customerId,
                                 Instant periodStart, Instant periodEnd, String status, Instant createdAt) {
        this.id = id;
        this.applicationId = applicationId;
        this.customerId = customerId;
        this.periodStart = periodStart;
        this.periodEnd = periodEnd;
        this.status = status;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getCustomerId() { return customerId; }
    public Instant getPeriodStart() { return periodStart; }
    public Instant getPeriodEnd() { return periodEnd; }
    public String getStatus() { return status; }
    public Instant getFinalizedAt() { return finalizedAt; }
    public Instant getCreatedAt() { return createdAt; }

    public boolean isFinalized() {
        return "FINALIZED".equals(status);
    }

    public void finalizePeriod(Instant now) {
        this.status = "FINALIZED";
        this.finalizedAt = now;
    }
}
