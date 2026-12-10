package com.billingengine.quota.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "usage_reservations")
public class UsageReservation {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "subscription_id", nullable = false)
    private UUID subscriptionId;

    @Column(name = "metric_id", nullable = false)
    private UUID metricId;

    @Column(name = "wallet_id")
    private UUID walletId;

    @Column(name = "period_start", nullable = false)
    private Instant periodStart;

    @Column(name = "period_end", nullable = false)
    private Instant periodEnd;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "resolution_idempotency_key", length = 128)
    private String resolutionIdempotencyKey;

    @Column(name = "reserved_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal reservedQuantity;

    @Column(name = "committed_quantity", precision = 19, scale = 4)
    private BigDecimal committedQuantity;

    @Column(name = "reserved_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal reservedAmount;

    @Column(name = "committed_amount", precision = 19, scale = 4)
    private BigDecimal committedAmount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReservationStatus status;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    protected UsageReservation() {}

    public UsageReservation(UUID id, UUID applicationId, UUID customerId, UUID subscriptionId,
                            UUID metricId, Instant periodStart, Instant periodEnd,
                            String idempotencyKey, BigDecimal reservedQuantity,
                            BigDecimal reservedAmount, Instant expiresAt, Instant createdAt) {
        this.id = id;
        this.applicationId = applicationId;
        this.customerId = customerId;
        this.subscriptionId = subscriptionId;
        this.metricId = metricId;
        this.periodStart = periodStart;
        this.periodEnd = periodEnd;
        this.idempotencyKey = idempotencyKey;
        this.reservedQuantity = reservedQuantity;
        this.reservedAmount = reservedAmount;
        this.status = ReservationStatus.RESERVED;
        this.expiresAt = expiresAt;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getCustomerId() { return customerId; }
    public UUID getSubscriptionId() { return subscriptionId; }
    public UUID getMetricId() { return metricId; }
    public UUID getWalletId() { return walletId; }
    public Instant getPeriodStart() { return periodStart; }
    public Instant getPeriodEnd() { return periodEnd; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getResolutionIdempotencyKey() { return resolutionIdempotencyKey; }
    public BigDecimal getReservedQuantity() { return reservedQuantity; }
    public BigDecimal getCommittedQuantity() { return committedQuantity; }
    public BigDecimal getReservedAmount() { return reservedAmount; }
    public BigDecimal getCommittedAmount() { return committedAmount; }
    public ReservationStatus getStatus() { return status; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getResolvedAt() { return resolvedAt; }

    public void markCommitted(BigDecimal actualQuantity, BigDecimal actualAmount, String commitIdempotencyKey, Instant now) {
        this.status = ReservationStatus.COMMITTED;
        this.committedQuantity = actualQuantity;
        this.committedAmount = actualAmount;
        this.resolutionIdempotencyKey = commitIdempotencyKey;
        this.resolvedAt = now;
    }

    public void markReleased(String releaseIdempotencyKey, Instant now) {
        this.status = ReservationStatus.RELEASED;
        this.resolutionIdempotencyKey = releaseIdempotencyKey;
        this.resolvedAt = now;
    }

    public void attachWallet(UUID walletId) {
        this.walletId = walletId;
    }

    public void markExpired(Instant now) {
        this.status = ReservationStatus.EXPIRED;
        this.resolvedAt = now;
    }
}
