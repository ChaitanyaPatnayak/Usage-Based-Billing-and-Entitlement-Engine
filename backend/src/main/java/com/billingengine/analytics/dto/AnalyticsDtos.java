package com.billingengine.analytics.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AnalyticsDtos {

    private AnalyticsDtos() {}

    public record DailyUsagePoint(
            String day,
            String metricCode,
            long eventCount,
            BigDecimal totalQuantity
    ) {}

    public record MetricUsageSummary(
            String metricCode,
            String metricName,
            String unitLabel,
            long eventCount,
            BigDecimal totalQuantity
    ) {}

    public record AnalyticsOverviewResponse(
            UUID applicationId,
            String currency,
            boolean simulatorMode,
            long totalCustomers,
            long activeCustomers,
            long activeSubscriptions,
            long prepaidSubscriptions,
            long postpaidSubscriptions,
            long draftInvoices,
            long finalizedInvoices,
            long paidInvoices,
            long unpaidInvoices,
            BigDecimal totalBilledAmount,
            BigDecimal totalCollectedAmount,
            BigDecimal totalOutstandingAmount,
            long succeededPayments,
            long pendingPayments,
            long refundedPayments,
            BigDecimal totalPaymentVolume,
            long totalUsageEvents,
            BigDecimal totalUsageQuantity,
            List<DailyUsagePoint> dailyUsage,
            List<MetricUsageSummary> metricBreakdown,
            Instant generatedAt
    ) {}
}
