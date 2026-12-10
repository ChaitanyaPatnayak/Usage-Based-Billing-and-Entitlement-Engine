package com.billingengine.event.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "usage_events")
public class UsageEvent {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "metric_id", nullable = false)
    private UUID metricId;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    @Column(name = "attributed_period_start", nullable = false)
    private Instant attributedPeriodStart;

    @Column(name = "attributed_period_end", nullable = false)
    private Instant attributedPeriodEnd;

    @Enumerated(EnumType.STRING)
    @Column(name = "attribution_status", nullable = false, length = 32)
    private AttributionStatus attributionStatus;

    @Column(name = "auth_status", nullable = false, length = 20)
    private String authStatus;

    @Column(name = "subscription_id")
    private UUID subscriptionId;

    @Column(name = "reservation_id")
    private UUID reservationId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> metadata;

    protected UsageEvent() {}

    public UsageEvent(UUID id, UUID applicationId, UUID customerId, UUID metricId,
                      String idempotencyKey, BigDecimal quantity, Instant occurredAt,
                      Instant receivedAt, Instant attributedPeriodStart, Instant attributedPeriodEnd,
                      AttributionStatus attributionStatus, String authStatus, Map<String, Object> metadata) {
        this(id, applicationId, customerId, metricId, idempotencyKey, quantity, occurredAt, receivedAt,
                attributedPeriodStart, attributedPeriodEnd, attributionStatus, authStatus, null, null, metadata);
    }

    public UsageEvent(UUID id, UUID applicationId, UUID customerId, UUID metricId,
                      String idempotencyKey, BigDecimal quantity, Instant occurredAt,
                      Instant receivedAt, Instant attributedPeriodStart, Instant attributedPeriodEnd,
                      AttributionStatus attributionStatus, String authStatus,
                      UUID subscriptionId, UUID reservationId, Map<String, Object> metadata) {
        this.id = id;
        this.applicationId = applicationId;
        this.customerId = customerId;
        this.metricId = metricId;
        this.idempotencyKey = idempotencyKey;
        this.quantity = quantity;
        this.occurredAt = occurredAt;
        this.receivedAt = receivedAt;
        this.attributedPeriodStart = attributedPeriodStart;
        this.attributedPeriodEnd = attributedPeriodEnd;
        this.attributionStatus = attributionStatus;
        this.authStatus = authStatus;
        this.subscriptionId = subscriptionId;
        this.reservationId = reservationId;
        this.metadata = metadata;
    }

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getCustomerId() { return customerId; }
    public UUID getMetricId() { return metricId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public BigDecimal getQuantity() { return quantity; }
    public Instant getOccurredAt() { return occurredAt; }
    public Instant getReceivedAt() { return receivedAt; }
    public Instant getAttributedPeriodStart() { return attributedPeriodStart; }
    public Instant getAttributedPeriodEnd() { return attributedPeriodEnd; }
    public AttributionStatus getAttributionStatus() { return attributionStatus; }
    public String getAuthStatus() { return authStatus; }
    public UUID getSubscriptionId() { return subscriptionId; }
    public UUID getReservationId() { return reservationId; }
    public Map<String, Object> getMetadata() { return metadata; }
}
