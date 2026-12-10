package com.billingengine.payment.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payment_refunds")
public class PaymentRefund {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "payment_id", nullable = false)
    private UUID paymentId;

    @Column(nullable = false, length = 30)
    private String provider;

    @Column(name = "provider_payment_id", nullable = false, length = 128)
    private String providerPaymentId;

    @Column(name = "provider_refund_id", length = 128)
    private String providerRefundId;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private RefundStatus status;

    @Column(length = 255)
    private String reason;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "processed_at")
    private Instant processedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PaymentRefund() {}

    public PaymentRefund(UUID id, UUID applicationId, UUID paymentId, String provider,
                         String providerPaymentId, BigDecimal amount, String currency,
                         String reason, String idempotencyKey, Instant now) {
        this.id = id;
        this.applicationId = applicationId;
        this.paymentId = paymentId;
        this.provider = provider;
        this.providerPaymentId = providerPaymentId;
        this.amount = amount;
        this.currency = currency;
        this.status = RefundStatus.INITIATING;
        this.reason = reason;
        this.idempotencyKey = idempotencyKey;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getPaymentId() { return paymentId; }
    public String getProvider() { return provider; }
    public String getProviderPaymentId() { return providerPaymentId; }
    public String getProviderRefundId() { return providerRefundId; }
    public BigDecimal getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public RefundStatus getStatus() { return status; }
    public String getReason() { return reason; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getProcessedAt() { return processedAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void markPending(String providerRefundId, Instant now) {
        this.providerRefundId = providerRefundId;
        this.status = RefundStatus.PENDING;
        this.updatedAt = now;
    }

    public void markProcessed(String providerRefundId, Instant now) {
        if (providerRefundId != null) {
            this.providerRefundId = providerRefundId;
        }
        this.status = RefundStatus.PROCESSED;
        this.processedAt = now;
        this.updatedAt = now;
    }

    public void markFailed(String reason, Instant now) {
        this.status = RefundStatus.FAILED;
        if (reason != null) {
            this.reason = reason.length() > 255 ? reason.substring(0, 255) : reason;
        }
        this.updatedAt = now;
    }
}
