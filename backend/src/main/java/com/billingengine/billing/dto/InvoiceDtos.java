package com.billingengine.billing.dto;

import com.billingengine.billing.entity.InvoiceLineType;
import com.billingengine.billing.entity.InvoiceStatus;
import com.billingengine.billing.entity.PaymentStatus;
import com.billingengine.pricing.entity.BillingInterval;
import com.billingengine.pricing.entity.BillingMode;
import com.billingengine.pricing.entity.PricingModel;
import com.fasterxml.jackson.annotation.JsonAlias;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class InvoiceDtos {

    private InvoiceDtos() {}

    public record GenerateInvoiceRequest(
            UUID subscriptionId,
            Instant periodStart,
            Instant periodEnd,
            @JsonAlias("finalize")
            boolean finalizeImmediately
    ) {}

    public record InvoiceLineItemResponse(
            UUID id,
            InvoiceLineType lineType,
            String metricCode,
            String description,
            BigDecimal quantity,
            BigDecimal unitPriceSnapshot,
            BigDecimal amount,
            Map<String, Object> pricingSnapshotJson
    ) {}

    public record InvoiceResponse(
            UUID id,
            UUID applicationId,
            UUID customerId,
            UUID subscriptionId,
            String invoiceNumber,
            BillingMode billingMode,
            String currency,
            Instant periodStart,
            Instant periodEnd,
            BigDecimal subtotal,
            BigDecimal prepaidApplied,
            BigDecimal totalDue,
            InvoiceStatus status,
            PaymentStatus paymentStatus,
            Instant finalizedAt,
            Instant paidAt,
            Instant createdAt,
            List<InvoiceLineItemResponse> lineItems,
            boolean duplicate
    ) {}

    public record EstimatedLineItemResponse(
            InvoiceLineType lineType,
            String metricCode,
            String description,
            PricingModel pricingModel,
            BigDecimal consumedQuantity,
            BigDecimal reservedQuantity,
            BigDecimal includedQuantity,
            BigDecimal hardLimit,
            BigDecimal unitPrice,
            BigDecimal amount
    ) {}

    public record EstimatedChargeResponse(
            boolean hasActiveSubscription,
            UUID customerId,
            UUID subscriptionId,
            String planCode,
            String planName,
            Integer planVersionNumber,
            BillingMode billingMode,
            BillingInterval billingInterval,
            String currency,
            Instant periodStart,
            Instant periodEnd,
            boolean activePeriodWindow,
            BigDecimal subtotal,
            BigDecimal prepaidApplied,
            BigDecimal estimatedTotalDue,
            List<EstimatedLineItemResponse> lineItems,
            Instant generatedAt
    ) {}
}
