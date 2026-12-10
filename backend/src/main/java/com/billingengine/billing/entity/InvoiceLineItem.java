package com.billingengine.billing.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "invoice_line_items")
public class InvoiceLineItem {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "invoice_id", nullable = false)
    private UUID invoiceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "line_type", nullable = false, length = 30)
    private InvoiceLineType lineType;

    @Column(name = "metric_code", length = 80)
    private String metricCode;

    @Column(nullable = false, length = 255)
    private String description;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(name = "unit_price_snapshot", nullable = false, precision = 19, scale = 4)
    private BigDecimal unitPriceSnapshot;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "pricing_snapshot_json", columnDefinition = "jsonb")
    private Map<String, Object> pricingSnapshotJson;

    protected InvoiceLineItem() {}

    public InvoiceLineItem(UUID id, UUID applicationId, UUID invoiceId, InvoiceLineType lineType,
                           String metricCode, String description, BigDecimal quantity,
                           BigDecimal unitPriceSnapshot, BigDecimal amount,
                           Map<String, Object> pricingSnapshotJson) {
        this.id = id;
        this.applicationId = applicationId;
        this.invoiceId = invoiceId;
        this.lineType = lineType;
        this.metricCode = metricCode;
        this.description = description;
        this.quantity = quantity;
        this.unitPriceSnapshot = unitPriceSnapshot;
        this.amount = amount;
        this.pricingSnapshotJson = pricingSnapshotJson;
    }

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getInvoiceId() { return invoiceId; }
    public InvoiceLineType getLineType() { return lineType; }
    public String getMetricCode() { return metricCode; }
    public String getDescription() { return description; }
    public BigDecimal getQuantity() { return quantity; }
    public BigDecimal getUnitPriceSnapshot() { return unitPriceSnapshot; }
    public BigDecimal getAmount() { return amount; }
    public Map<String, Object> getPricingSnapshotJson() { return pricingSnapshotJson; }
}
