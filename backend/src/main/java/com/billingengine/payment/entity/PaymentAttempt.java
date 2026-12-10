package com.billingengine.payment.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payment_attempts")
public class PaymentAttempt {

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

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private PaymentAttemptStatus status;

    @Column(name = "failure_code", length = 64)
    private String failureCode;

    @Column(name = "failure_reason", length = 255)
    private String failureReason;

    @Column(name = "raw_event_id", length = 128)
    private String rawEventId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PaymentAttempt() {}

    public PaymentAttempt(UUID id, UUID applicationId, UUID paymentId, String provider,
                          String providerPaymentId, PaymentAttemptStatus status,
                          String failureCode, String failureReason, String rawEventId, Instant createdAt) {
        this.id = id;
        this.applicationId = applicationId;
        this.paymentId = paymentId;
        this.provider = provider;
        this.providerPaymentId = providerPaymentId;
        this.status = status;
        this.failureCode = failureCode;
        this.failureReason = failureReason;
        this.rawEventId = rawEventId;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getPaymentId() { return paymentId; }
    public String getProvider() { return provider; }
    public String getProviderPaymentId() { return providerPaymentId; }
    public PaymentAttemptStatus getStatus() { return status; }
    public String getFailureCode() { return failureCode; }
    public String getFailureReason() { return failureReason; }
    public String getRawEventId() { return rawEventId; }
    public Instant getCreatedAt() { return createdAt; }
}
