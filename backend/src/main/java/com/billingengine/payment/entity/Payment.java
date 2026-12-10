package com.billingengine.payment.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payments")
public class Payment {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private PaymentPurpose purpose;

    @Column(name = "invoice_id")
    private UUID invoiceId;

    @Column(nullable = false, length = 30)
    private String provider;

    @Column(name = "provider_order_id", length = 128)
    private String providerOrderId;

    @Column(name = "successful_provider_payment_id", length = 128)
    private String successfulProviderPaymentId;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private PaymentRecordStatus status;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "last_failure_reason", length = 255)
    private String lastFailureReason;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Payment() {}

    public Payment(UUID id, UUID applicationId, UUID customerId, PaymentPurpose purpose,
                   UUID invoiceId, String provider, BigDecimal amount, String currency,
                   String idempotencyKey, Instant expiresAt, Instant now) {
        this.id = id;
        this.applicationId = applicationId;
        this.customerId = customerId;
        this.purpose = purpose;
        this.invoiceId = invoiceId;
        this.provider = provider;
        this.amount = amount;
        this.currency = currency;
        this.status = PaymentRecordStatus.INITIATING;
        this.idempotencyKey = idempotencyKey;
        this.expiresAt = expiresAt;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getCustomerId() { return customerId; }
    public PaymentPurpose getPurpose() { return purpose; }
    public UUID getInvoiceId() { return invoiceId; }
    public String getProvider() { return provider; }
    public String getProviderOrderId() { return providerOrderId; }
    public String getSuccessfulProviderPaymentId() { return successfulProviderPaymentId; }
    public BigDecimal getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public PaymentRecordStatus getStatus() { return status; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getLastFailureReason() { return lastFailureReason; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void activateOrder(String providerOrderId, Instant now) {
        this.providerOrderId = providerOrderId;
        this.status = PaymentRecordStatus.PENDING;
        this.updatedAt = now;
    }

    public void markFailedInit(String reason, Instant now) {
        this.status = PaymentRecordStatus.FAILED_INIT;
        this.lastFailureReason = truncate(reason);
        this.updatedAt = now;
    }

    public void markAttemptFailed(String reason, Instant now) {
        if (this.status == PaymentRecordStatus.PENDING || this.status == PaymentRecordStatus.ATTEMPTED) {
            this.status = PaymentRecordStatus.ATTEMPTED;
        }
        this.lastFailureReason = truncate(reason);
        this.updatedAt = now;
    }

    public void markSucceeded(String providerPaymentId, Instant now) {
        this.successfulProviderPaymentId = providerPaymentId;
        this.status = PaymentRecordStatus.SUCCEEDED;
        this.updatedAt = now;
    }

    public void markRefundPending(String providerPaymentId, String reason, Instant now) {
        this.successfulProviderPaymentId = providerPaymentId;
        this.status = PaymentRecordStatus.REFUND_PENDING;
        this.lastFailureReason = truncate(reason);
        this.updatedAt = now;
    }

    public void markRefunded(Instant now) {
        this.status = PaymentRecordStatus.REFUNDED;
        this.updatedAt = now;
    }

    public void markCancelled(Instant now) {
        this.status = PaymentRecordStatus.CANCELLED;
        this.updatedAt = now;
    }

    public void markExpired(Instant now) {
        this.status = PaymentRecordStatus.EXPIRED;
        this.updatedAt = now;
    }

    private String truncate(String s) {
        if (s == null) return null;
        return s.length() > 255 ? s.substring(0, 255) : s;
    }
}
