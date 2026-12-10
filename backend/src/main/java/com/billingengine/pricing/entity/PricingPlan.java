package com.billingengine.pricing.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "pricing_plans")
public class PricingPlan {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(nullable = false, length = 80)
    private String code;

    @Column(nullable = false, length = 120)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "billing_mode", nullable = false, length = 20)
    private BillingMode billingMode;

    @Enumerated(EnumType.STRING)
    @Column(name = "billing_interval", nullable = false, length = 20)
    private BillingInterval billingInterval;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PricingPlan() {}

    public PricingPlan(UUID id, UUID applicationId, String code, String name,
                       BillingMode billingMode, BillingInterval billingInterval,
                       boolean active, Instant createdAt) {
        this.id = id;
        this.applicationId = applicationId;
        this.code = code;
        this.name = name;
        this.billingMode = billingMode;
        this.billingInterval = billingInterval;
        this.active = active;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public BillingMode getBillingMode() { return billingMode; }
    public BillingInterval getBillingInterval() { return billingInterval; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
}
