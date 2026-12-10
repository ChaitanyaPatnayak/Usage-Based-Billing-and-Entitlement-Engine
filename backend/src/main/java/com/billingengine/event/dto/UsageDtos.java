package com.billingengine.event.dto;

import com.billingengine.event.entity.AttributionStatus;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class UsageDtos {

    private UsageDtos() {}

    public record IngestUsageEventRequest(
            @NotBlank(message = "externalCustomerId is required")
            @Size(max = 120)
            String externalCustomerId,

            @NotBlank(message = "metricCode is required")
            @Size(max = 80)
            String metricCode,

            @NotNull(message = "quantity is required")
            @DecimalMin(value = "0.0001", message = "quantity must be >= 0.0001")
            @Digits(integer = 15, fraction = 4, message = "quantity supports at most 4 decimal places")
            BigDecimal quantity,

            @NotBlank(message = "idempotencyKey is required")
            @Size(max = 128)
            String idempotencyKey,

            Instant occurredAt,

            Map<String, Object> metadata
    ) {}

    public record UsageEventResponse(
            UUID eventId,
            UUID applicationId,
            UUID customerId,
            String externalCustomerId,
            String metricCode,
            BigDecimal quantity,
            Instant occurredAt,
            Instant receivedAt,
            Instant attributedPeriodStart,
            Instant attributedPeriodEnd,
            AttributionStatus attributionStatus,
            boolean duplicate
    ) {}

    public record UsageAggregateResponse(
            UUID id,
            UUID customerId,
            String externalCustomerId,
            String metricCode,
            String metricName,
            String unitLabel,
            Instant periodStart,
            Instant periodEnd,
            BigDecimal totalQuantity,
            BigDecimal reservedQuantity,
            long eventCount,
            Instant updatedAt
    ) {}

    public record PagedUsageEvents(
            List<UsageEventResponse> content,
            int page,
            int size,
            long totalElements,
            int totalPages
    ) {}

    public record FinalizePeriodRequest(
            @NotBlank(message = "externalCustomerId is required")
            String externalCustomerId,

            @NotNull(message = "periodStart is required")
            Instant periodStart
    ) {}

    public record BillingPeriodResponse(
            UUID id,
            UUID customerId,
            Instant periodStart,
            Instant periodEnd,
            String status,
            Instant finalizedAt
    ) {}
}
