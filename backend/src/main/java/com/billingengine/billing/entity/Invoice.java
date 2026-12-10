package com.billingengine.billing.entity;

import com.billingengine.pricing.entity.BillingMode;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "invoices")
public class Invoice {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "subscription_id", nullable = false)
    private UUID subscriptionId;

    @Column(name = "invoice_number", nullable = false, unique = true, length = 50)
    private String invoiceNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "billing_mode", nullable = false, length = 20)
    private BillingMode billingMode;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "period_start", nullable = false)
    private Instant periodStart;

    @Column(name = "period_end", nullable = false)
    private Instant periodEnd;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal subtotal;

    @Column(name = "prepaid_applied", nullable = false, precision = 19, scale = 4)
    private BigDecimal prepaidApplied;

    @Column(name = "total_due", nullable = false, precision = 19, scale = 4)
    private BigDecimal totalDue;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private InvoiceStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false, length = 20)
    private PaymentStatus paymentStatus;

    @Column(name = "finalized_at")
    private Instant finalizedAt;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Invoice() {}

    public Invoice(UUID id, UUID applicationId, UUID customerId, UUID subscriptionId,
                   String invoiceNumber, BillingMode billingMode, String currency,
                   Instant periodStart, Instant periodEnd, BigDecimal subtotal,
                   BigDecimal prepaidApplied, BigDecimal totalDue, InvoiceStatus status,
                   PaymentStatus paymentStatus, Instant createdAt) {
        this.id = id;
        this.applicationId = applicationId;
        this.customerId = customerId;
        this.subscriptionId = subscriptionId;
        this.invoiceNumber = invoiceNumber;
        this.billingMode = billingMode;
        this.currency = currency;
        this.periodStart = periodStart;
        this.periodEnd = periodEnd;
        this.subtotal = subtotal;
        this.prepaidApplied = prepaidApplied;
        this.totalDue = totalDue;
        this.status = status;
        this.paymentStatus = paymentStatus;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getCustomerId() { return customerId; }
    public UUID getSubscriptionId() { return subscriptionId; }
    public String getInvoiceNumber() { return invoiceNumber; }
    public BillingMode getBillingMode() { return billingMode; }
    public String getCurrency() { return currency; }
    public Instant getPeriodStart() { return periodStart; }
    public Instant getPeriodEnd() { return periodEnd; }
    public BigDecimal getSubtotal() { return subtotal; }
    public BigDecimal getPrepaidApplied() { return prepaidApplied; }
    public BigDecimal getTotalDue() { return totalDue; }
    public InvoiceStatus getStatus() { return status; }
    public PaymentStatus getPaymentStatus() { return paymentStatus; }
    public Instant getFinalizedAt() { return finalizedAt; }
    public Instant getPaidAt() { return paidAt; }
    public Instant getCreatedAt() { return createdAt; }

    public void finalizeInvoice(Instant now) {
        this.status = InvoiceStatus.FINALIZED;
        this.finalizedAt = now;
        if (this.totalDue.compareTo(BigDecimal.ZERO) == 0) {
            this.paymentStatus = PaymentStatus.NOT_REQUIRED;
        }
    }

    public void markPendingPayment() {
        this.paymentStatus = PaymentStatus.PENDING;
    }

    public void revertPendingToUnpaid() {
        if (this.paymentStatus == PaymentStatus.PENDING) {
            this.paymentStatus = PaymentStatus.UNPAID;
        }
    }

    public void markPaid(Instant now) {
        this.paymentStatus = PaymentStatus.PAID;
        this.paidAt = now;
    }

    public void voidInvoice() {
        this.status = InvoiceStatus.VOID;
    }
}
