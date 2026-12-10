package com.billingengine.pricing.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "pricing_plan_versions")
public class PricingPlanVersion {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "plan_id", nullable = false)
    private UUID planId;

    @Column(name = "version_number", nullable = false)
    private int versionNumber;

    @Column(name = "base_price", nullable = false, precision = 19, scale = 4)
    private BigDecimal basePrice;

    @Column(name = "is_published", nullable = false)
    private boolean published;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PricingPlanVersion() {}

    public PricingPlanVersion(UUID id, UUID applicationId, UUID planId, int versionNumber,
                              BigDecimal basePrice, boolean published, Instant createdAt) {
        this.id = id;
        this.applicationId = applicationId;
        this.planId = planId;
        this.versionNumber = versionNumber;
        this.basePrice = basePrice;
        this.published = published;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getPlanId() { return planId; }
    public int getVersionNumber() { return versionNumber; }
    public BigDecimal getBasePrice() { return basePrice; }
    public boolean isPublished() { return published; }
    public Instant getCreatedAt() { return createdAt; }
}
