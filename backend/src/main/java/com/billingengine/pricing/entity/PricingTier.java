package com.billingengine.pricing.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "pricing_tiers")
public class PricingTier {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "plan_metric_pricing_id", nullable = false)
    private UUID planMetricPricingId;

    @Column(name = "tier_order", nullable = false)
    private int tierOrder;

    @Column(name = "up_to_quantity", precision = 19, scale = 4)
    private BigDecimal upToQuantity;

    @Column(name = "unit_price", nullable = false, precision = 19, scale = 4)
    private BigDecimal unitPrice;

    protected PricingTier() {}

    public PricingTier(UUID id, UUID applicationId, UUID planMetricPricingId,
                       int tierOrder, BigDecimal upToQuantity, BigDecimal unitPrice) {
        this.id = id;
        this.applicationId = applicationId;
        this.planMetricPricingId = planMetricPricingId;
        this.tierOrder = tierOrder;
        this.upToQuantity = upToQuantity;
        this.unitPrice = unitPrice;
    }

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getPlanMetricPricingId() { return planMetricPricingId; }
    public int getTierOrder() { return tierOrder; }
    public BigDecimal getUpToQuantity() { return upToQuantity; }
    public BigDecimal getUnitPrice() { return unitPrice; }
}
