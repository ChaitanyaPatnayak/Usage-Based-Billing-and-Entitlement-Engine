package com.billingengine.pricing.dto;

import com.billingengine.pricing.entity.BillingInterval;
import com.billingengine.pricing.entity.BillingMode;
import com.billingengine.pricing.entity.PricingModel;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class PlanDtos {

    private PlanDtos() {}

    public record CreatePlanRequest(
            @NotBlank(message = "Plan code is required")
            @Pattern(regexp = "^[a-z0-9_-]+$", message = "Plan code must be lowercase letters, digits, hyphens, or underscores")
            @Size(min = 2, max = 80)
            String code,

            @NotBlank(message = "Plan name is required")
            @Size(max = 120)
            String name,

            @NotNull(message = "billingMode is required")
            BillingMode billingMode,

            @NotNull(message = "billingInterval is required")
            BillingInterval billingInterval,

            @NotNull(message = "basePrice is required")
            @DecimalMin(value = "0.0000", message = "basePrice must be >= 0")
            BigDecimal basePrice,

            @Valid
            List<FeatureInput> features,

            @Valid
            List<MetricPricingInput> metricPricings
    ) {}

    public record PublishPlanVersionRequest(
            @NotNull(message = "basePrice is required")
            @DecimalMin(value = "0.0000", message = "basePrice must be >= 0")
            BigDecimal basePrice,

            @Valid
            List<FeatureInput> features,

            @Valid
            List<MetricPricingInput> metricPricings
    ) {}

    public record FeatureInput(
            @NotBlank(message = "featureCode is required")
            @Pattern(regexp = "^[a-z0-9_]+$")
            @Size(max = 80)
            String featureCode,

            @NotBlank(message = "featureName is required")
            @Size(max = 120)
            String featureName,

            boolean enabled
    ) {}

    public record MetricPricingInput(
            @NotBlank(message = "metricCode is required")
            String metricCode,

            @NotNull(message = "pricingModel is required")
            PricingModel pricingModel,

            @DecimalMin("0.0000")
            BigDecimal includedQuantity,

            @DecimalMin("0.0000")
            BigDecimal hardLimit,

            @DecimalMin("0.0000")
            BigDecimal unitPrice,

            @Valid
            List<TierInput> tiers
    ) {}

    public record TierInput(
            @DecimalMin(value = "0.0001", message = "upToQuantity must be > 0")
            BigDecimal upToQuantity,

            @NotNull(message = "tier unitPrice is required")
            @DecimalMin("0.0000")
            BigDecimal unitPrice
    ) {}

    public record PlanResponse(
            UUID id,
            UUID applicationId,
            String code,
            String name,
            BillingMode billingMode,
            BillingInterval billingInterval,
            boolean active,
            PlanVersionResponse latestVersion,
            Instant createdAt
    ) {}

    public record PlanVersionResponse(
            UUID id,
            UUID planId,
            int versionNumber,
            BigDecimal basePrice,
            boolean published,
            List<FeatureResponse> features,
            List<MetricPricingResponse> metricPricings,
            Instant createdAt
    ) {}

    public record FeatureResponse(
            UUID id,
            String featureCode,
            String featureName,
            boolean enabled
    ) {}

    public record MetricPricingResponse(
            UUID id,
            UUID metricId,
            String metricCode,
            PricingModel pricingModel,
            BigDecimal includedQuantity,
            BigDecimal hardLimit,
            BigDecimal unitPrice,
            List<TierResponse> tiers
    ) {}

    public record TierResponse(
            int tierOrder,
            BigDecimal upToQuantity,
            BigDecimal unitPrice
    ) {}
}
