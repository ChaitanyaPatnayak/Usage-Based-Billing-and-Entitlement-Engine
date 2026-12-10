package com.billingengine.payment.dto;

import com.billingengine.payment.entity.PaymentAttemptStatus;
import com.billingengine.payment.entity.PaymentPurpose;
import com.billingengine.payment.entity.PaymentRecordStatus;
import com.billingengine.payment.entity.RefundStatus;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class PaymentDtos {

    private PaymentDtos() {}

    public record CreateCheckoutRequest(
            @NotNull(message = "purpose is required")
            PaymentPurpose purpose,

            @DecimalMin(value = "1.00", message = "Minimum payment amount is 1.00")
            BigDecimal amount,

            UUID invoiceId,

            @NotBlank(message = "idempotencyKey is required")
            @Size(max = 128)
            String idempotencyKey
    ) {}

    public record VerifyPaymentRequest(
            @NotBlank(message = "providerOrderId is required")
            String providerOrderId,

            @NotBlank(message = "providerPaymentId is required")
            String providerPaymentId,

            @NotBlank(message = "providerSignature is required")
            String providerSignature
    ) {}

    public record InitiateRefundRequest(
            @NotBlank(message = "idempotencyKey is required")
            @Size(max = 128)
            String idempotencyKey,

            @Size(max = 255)
            String reason
    ) {}

    public record SimulatePaymentRequest(
            @NotBlank(message = "outcome is required")
            @Pattern(regexp = "^(SUCCESS|FAILED)$", message = "outcome must be SUCCESS or FAILED")
            String outcome
    ) {}

    public record PaymentAttemptResponse(
            UUID id,
            String providerPaymentId,
            PaymentAttemptStatus status,
            String failureCode,
            String failureReason,
            Instant createdAt
    ) {}

    public record RefundResponse(
            UUID id,
            UUID paymentId,
            String provider,
            String providerPaymentId,
            String providerRefundId,
            BigDecimal amount,
            String currency,
            RefundStatus status,
            String reason,
            String idempotencyKey,
            Instant createdAt,
            Instant processedAt,
            boolean duplicate
    ) {}

    public record PaymentResponse(
            UUID id,
            UUID applicationId,
            UUID customerId,
            PaymentPurpose purpose,
            UUID invoiceId,
            String provider,
            String providerOrderId,
            String successfulProviderPaymentId,
            String razorpayKeyId,
            BigDecimal amount,
            long amountInPaise,
            String currency,
            PaymentRecordStatus status,
            String lastFailureReason,
            Instant expiresAt,
            Instant createdAt,
            List<PaymentAttemptResponse> attempts,
            List<RefundResponse> refunds,
            boolean duplicate
    ) {}
}
