package com.billingengine.metering.dto;

import com.billingengine.metering.entity.AggregationType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

public final class MetricDtos {

    private MetricDtos() {}

    public record CreateMetricRequest(
            @NotBlank(message = "Metric code is required")
            @Pattern(regexp = "^[a-z0-9_]+$", message = "Metric code must contain lowercase letters, digits, or underscores")
            @Size(min = 2, max = 80)
            String code,

            @NotBlank(message = "Metric name is required")
            @Size(max = 120)
            String name,

            @NotNull(message = "aggregationType is required")
            AggregationType aggregationType,

            @NotBlank(message = "unitLabel is required")
            @Size(max = 40)
            String unitLabel
    ) {}

    public record MetricResponse(
            UUID id,
            UUID applicationId,
            String code,
            String name,
            AggregationType aggregationType,
            String unitLabel,
            Instant createdAt
    ) {}
}
