package com.billingengine.metering.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "billable_metrics")
public class BillableMetric {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(nullable = false, length = 80)
    private String code;

    @Column(nullable = false, length = 120)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "aggregation_type", nullable = false, length = 20)
    private AggregationType aggregationType;

    @Column(name = "unit_label", nullable = false, length = 40)
    private String unitLabel;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected BillableMetric() {}

    public BillableMetric(UUID id, UUID applicationId, String code, String name,
                          AggregationType aggregationType, String unitLabel, Instant createdAt) {
        this.id = id;
        this.applicationId = applicationId;
        this.code = code;
        this.name = name;
        this.aggregationType = aggregationType;
        this.unitLabel = unitLabel;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public AggregationType getAggregationType() { return aggregationType; }
    public String getUnitLabel() { return unitLabel; }
    public Instant getCreatedAt() { return createdAt; }
}
