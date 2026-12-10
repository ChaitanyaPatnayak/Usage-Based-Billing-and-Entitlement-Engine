package com.billingengine.entitlement.dto;

import com.billingengine.pricing.entity.BillingMode;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class EntitlementDtos {

    private EntitlementDtos() {}

    public record QuotaStatusItem(
            String metricCode,
            BigDecimal usedQuantity,
            BigDecimal reservedQuantity,
            BigDecimal includedQuantity,
            BigDecimal hardLimit,
            BigDecimal remainingQuota
    ) {}

    public record EntitlementCheckResponse(
            UUID customerId,
            String externalCustomerId,
            boolean hasActiveSubscription,
            String planCode,
            String planName,
            BillingMode billingMode,
            Instant periodStart,
            Instant periodEnd,
            boolean allowed,
            String denialReason,
            Map<String, Boolean> features,
            List<QuotaStatusItem> quotas
    ) {}
}
