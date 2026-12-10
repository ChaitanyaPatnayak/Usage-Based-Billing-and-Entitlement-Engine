package com.billingengine.pricing.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "plan_metric_pricings")
public class PlanMetricPricing {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "plan_version_id", nullable = false)
    private UUID planVersionId;

    @Column(name = "metric_id", nullable = false)
    private UUID metricId;

    @Enumerated(EnumType.STRING)
    @Column(name = "pricing_model", nullable = false, length = 30)
    private PricingModel pricingModel;

    @Column(name = "included_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal includedQuantity;

    @Column(name = "hard_limit", precision = 19, scale = 4)
    private BigDecimal hardLimit;

    @Column(name = "unit_price", nullable = false, precision = 19, scale = 4)
    private BigDecimal unitPrice;

    protected PlanMetricPricing() {}

    public PlanMetricPricing(UUID id, UUID applicationId, UUID planVersionId, UUID metricId,
                             PricingModel pricingModel, BigDecimal includedQuantity,
                             BigDecimal hardLimit, BigDecimal unitPrice) {
        this.id = id;
        this.applicationId = applicationId;
        this.planVersionId = planVersionId;
        this.metricId = metricId;
        this.pricingModel = pricingModel;
        this.includedQuantity = includedQuantity;
        this.hardLimit = hardLimit;
        this.unitPrice = unitPrice;
    }

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getPlanVersionId() { return planVersionId; }
    public UUID getMetricId() { return metricId; }
    public PricingModel getPricingModel() { return pricingModel; }
    public BigDecimal getIncludedQuantity() { return includedQuantity; }
    public BigDecimal getHardLimit() { return hardLimit; }
    public BigDecimal getUnitPrice() { return unitPrice; }
}
