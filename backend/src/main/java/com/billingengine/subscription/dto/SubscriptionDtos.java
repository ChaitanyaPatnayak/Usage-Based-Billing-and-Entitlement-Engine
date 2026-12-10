package com.billingengine.subscription.dto;

import com.billingengine.pricing.entity.BillingInterval;
import com.billingengine.pricing.entity.BillingMode;
import com.billingengine.subscription.entity.SubscriptionStatus;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class SubscriptionDtos {

    private SubscriptionDtos() {}

    public record AssignPlanRequest(
            @NotNull(message = "planId is required")
            UUID planId,
            Instant startAt,
            boolean resetPeriodOnChange
    ) {}

    public record SubscriptionResponse(
            UUID id,
            UUID applicationId,
            UUID customerId,
            UUID planId,
            String planCode,
            String planName,
            UUID planVersionId,
            int planVersionNumber,
            BillingMode billingMode,
            BillingInterval billingInterval,
            SubscriptionStatus status,
            Instant currentPeriodStart,
            Instant currentPeriodEnd,
            Instant startedAt,
            Instant cancelledAt
    ) {}

    public record SubscriptionHistoryResponse(
            UUID id,
            UUID subscriptionId,
            UUID fromPlanVersionId,
            UUID toPlanVersionId,
            String action,
            Instant changedAt
    ) {}

    public record SubscriptionDetailResponse(
            SubscriptionResponse subscription,
            List<SubscriptionHistoryResponse> history
    ) {}
}
