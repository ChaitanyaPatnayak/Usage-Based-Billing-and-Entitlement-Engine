package com.billingengine.quota.dto;

import com.billingengine.quota.entity.ReservationStatus;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class QuotaDtos {

    private QuotaDtos() {}

    public record AuthorizeAndConsumeRequest(
            @NotBlank(message = "externalCustomerId is required")
            @Size(max = 120)
            String externalCustomerId,

            @NotBlank(message = "metricCode is required")
            @Size(max = 80)
            String metricCode,

            @NotNull(message = "quantity is required")
            @DecimalMin(value = "0.0001", message = "quantity must be >= 0.0001")
            @Digits(integer = 15, fraction = 4)
            BigDecimal quantity,

            @Size(max = 80)
            String featureCode,

            @NotBlank(message = "idempotencyKey is required")
            @Size(max = 128)
            String idempotencyKey
    ) {}

    public record AuthorizeAndConsumeResponse(
            boolean authorized,
            UUID eventId,
            UUID customerId,
            String metricCode,
            BigDecimal consumedQuantity,
            BigDecimal totalUsed,
            BigDecimal hardLimit,
            BigDecimal remainingQuota,
            BigDecimal walletBalance,
            boolean duplicate
    ) {}

    public record CreateReservationRequest(
            @NotBlank(message = "externalCustomerId is required")
            @Size(max = 120)
            String externalCustomerId,

            @NotBlank(message = "metricCode is required")
            @Size(max = 80)
            String metricCode,

            @NotNull(message = "estimatedQuantity is required")
            @DecimalMin(value = "0.0001", message = "estimatedQuantity must be >= 0.0001")
            @Digits(integer = 15, fraction = 4)
            BigDecimal estimatedQuantity,

            @Size(max = 80)
            String featureCode,

            @NotBlank(message = "idempotencyKey is required")
            @Size(max = 128)
            String idempotencyKey,

            @Min(value = 10, message = "ttlSeconds must be >= 10")
            @Max(value = 3600, message = "ttlSeconds must be <= 3600")
            Integer ttlSeconds
    ) {}

    public record CommitReservationRequest(
            @NotNull(message = "actualQuantity is required")
            @DecimalMin(value = "0.0001", message = "actualQuantity must be >= 0.0001")
            @Digits(integer = 15, fraction = 4)
            BigDecimal actualQuantity,

            @NotBlank(message = "commitIdempotencyKey is required")
            @Size(max = 128)
            String commitIdempotencyKey
    ) {}

    public record ReleaseReservationRequest(
            @Size(max = 128)
            String releaseIdempotencyKey,

            @Size(max = 255)
            String reason
    ) {}

    public record ReservationResponse(
            UUID reservationId,
            UUID customerId,
            String externalCustomerId,
            String metricCode,
            ReservationStatus status,
            BigDecimal reservedQuantity,
            BigDecimal committedQuantity,
            BigDecimal reservedAmount,
            BigDecimal committedAmount,
            BigDecimal remainingQuota,
            BigDecimal walletBalance,
            UUID eventId,
            Instant expiresAt,
            Instant resolvedAt,
            boolean duplicate
    ) {}
}
