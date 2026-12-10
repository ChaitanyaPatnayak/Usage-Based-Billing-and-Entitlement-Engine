package com.billingengine.application.dto;

import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.UUID;

public final class ApplicationDtos {

    private ApplicationDtos() {}

    public record CreateApplicationRequest(
            @NotBlank(message = "Application name is required")
            @Size(max = 120)
            String name,

            @NotBlank(message = "Slug is required")
            @Pattern(regexp = "^[a-z0-9-]+$", message = "Slug must contain lowercase letters, digits, or hyphens")
            @Size(min = 2, max = 120)
            String slug,

            @Pattern(regexp = "^[A-Z]{3}$", message = "Currency must be 3-letter ISO code")
            String currency,

            @Pattern(regexp = "^(ROLL_TO_CURRENT_PERIOD|REJECT_AFTER_FINALIZATION)$",
                    message = "lateEventPolicy must be ROLL_TO_CURRENT_PERIOD or REJECT_AFTER_FINALIZATION")
            String lateEventPolicy,

            @Min(value = 0, message = "lateEventMaxDays must be >= 0")
            @Max(value = 365, message = "lateEventMaxDays must be <= 365")
            Integer lateEventMaxDays
    ) {}

    public record UpdateApplicationRequest(
            @NotBlank(message = "Application name is required")
            @Size(max = 120)
            String name,

            @NotBlank
            @Pattern(regexp = "^(ROLL_TO_CURRENT_PERIOD|REJECT_AFTER_FINALIZATION)$")
            String lateEventPolicy,

            @Min(0) @Max(365)
            int lateEventMaxDays
    ) {}

    public record ApplicationResponse(
            UUID id,
            String name,
            String slug,
            String currency,
            String lateEventPolicy,
            int lateEventMaxDays,
            String status,
            Instant createdAt
    ) {}

    public record CreateApiKeyRequest(
            @NotBlank(message = "API key name is required")
            @Size(max = 100)
            String name,

            @Size(max = 255)
            String scopes
    ) {}

    public record CreatedApiKeyResponse(
            UUID id,
            String name,
            String keyPrefix,
            String rawKey,
            String scopes,
            Instant createdAt
    ) {}

    public record ApiKeySummaryResponse(
            UUID id,
            String name,
            String keyPrefix,
            String scopes,
            Instant revokedAt,
            Instant lastUsedAt,
            Instant createdAt
    ) {}
}
