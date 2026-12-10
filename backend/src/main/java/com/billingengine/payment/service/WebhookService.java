package com.billingengine.payment.service;

import com.billingengine.common.exception.BillingException;
import com.billingengine.payment.gateway.PaymentGatewayClient;
import com.billingengine.payment.gateway.PaymentGatewayClient.ProviderPaymentDetails;
import com.billingengine.payment.repository.PaymentWebhookEventRepository;
import com.billingengine.payment.service.PaymentSettlementService.SettlementOutcome;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

@Service
public class WebhookService {

    private final PaymentGatewayClient gatewayClient;
    private final PaymentWebhookEventRepository webhookEventRepository;
    private final PaymentSettlementService settlementService;
    private final PaymentRefundService refundService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate txTemplate;

    public WebhookService(PaymentGatewayClient gatewayClient,
                          PaymentWebhookEventRepository webhookEventRepository,
                          PaymentSettlementService settlementService,
                          PaymentRefundService refundService,
                          ObjectMapper objectMapper,
                          PlatformTransactionManager transactionManager) {
        this.gatewayClient = gatewayClient;
        this.webhookEventRepository = webhookEventRepository;
        this.settlementService = settlementService;
        this.refundService = refundService;
        this.objectMapper = objectMapper;
        this.txTemplate = new TransactionTemplate(transactionManager);
    }

    public WebhookResult handleRazorpayWebhook(byte[] rawBody, String signatureHeader, String eventIdHeader) {
        if (signatureHeader == null || signatureHeader.isBlank()
                || !gatewayClient.verifyWebhookSignature(rawBody, signatureHeader)) {
            throw BillingException.unauthorized("INVALID_WEBHOOK_SIGNATURE", "Webhook signature verification failed");
        }

        String rawPayload = new String(rawBody, StandardCharsets.UTF_8);
        JsonNode root;
        try {
            root = objectMapper.readTree(rawPayload);
        } catch (Exception ex) {
            throw BillingException.badRequest("INVALID_WEBHOOK_PAYLOAD", "Malformed JSON webhook payload");
        }

        String eventType = root.path("event").asText("");
        JsonNode paymentEntity = root.path("payload").path("payment").path("entity");
        JsonNode refundEntity = root.path("payload").path("refund").path("entity");

        String providerOrderId = !paymentEntity.isMissingNode()
                ? paymentEntity.path("order_id").asText(null)
                : root.path("payload").path("order").path("entity").path("id").asText(null);
        String providerPaymentId = paymentEntity.path("id").asText(null);
        String providerRefundId = refundEntity.path("id").asText(null);

        String eventId = (eventIdHeader != null && !eventIdHeader.isBlank())
                ? eventIdHeader.trim()
                : buildFallbackEventId(eventType, providerPaymentId, providerRefundId, providerOrderId);

        WebhookTxOutcome txOutcome = txTemplate.execute(status -> processWebhookInTx(
                eventId, eventType, providerOrderId, rawPayload, root, paymentEntity, refundEntity
        ));

        if (txOutcome.pendingRefundId() != null) {
            try {
                refundService.executeRefundOutsideTx(txOutcome.applicationId(), txOutcome.pendingRefundId());
            } catch (RuntimeException ignored) {
                // Refund row remains INITIATING/FAILED for idempotent retry
            }
        }

        return new WebhookResult(true, txOutcome.deduplicated(), eventId, eventType);
    }

    protected WebhookTxOutcome processWebhookInTx(String eventId, String eventType, String providerOrderId,
                                                  String rawPayload, JsonNode root,
                                                  JsonNode paymentEntity, JsonNode refundEntity) {
        int inserted = webhookEventRepository.insertIfAbsent(
                UUID.randomUUID(),
                gatewayClient.providerName(),
                eventId,
                eventType,
                providerOrderId,
                true,
                "RECEIVED",
                rawPayload
        );
        if (inserted == 0) {
            return new WebhookTxOutcome(true, null, null);
        }

        UUID pendingRefundId = null;
        UUID appId = null;

        switch (eventType) {
            case "payment.captured", "order.paid" -> {
                if (paymentEntity.isMissingNode()) {
                    throw BillingException.badRequest("MISSING_PAYMENT_ENTITY", "Webhook missing payload.payment.entity");
                }
                ProviderPaymentDetails details = new ProviderPaymentDetails(
                        paymentEntity.path("id").asText(null),
                        paymentEntity.path("order_id").asText(providerOrderId),
                        paymentEntity.path("amount").asLong(-1),
                        paymentEntity.path("currency").asText(null),
                        paymentEntity.path("status").asText("captured")
                );
                SettlementOutcome outcome = settlementService.settleCapturedPaymentInTx(
                        gatewayClient.providerName(),
                        details,
                        "WEBHOOK:" + eventType,
                        eventId,
                        "SYSTEM",
                        "RAZORPAY_WEBHOOK"
                );
                pendingRefundId = outcome.pendingRefundId();
                appId = outcome.applicationId();
                webhookEventRepository.updateStatus(gatewayClient.providerName(), eventId, "PROCESSED", details.providerOrderId());
            }
            case "payment.failed" -> {
                String orderId = paymentEntity.path("order_id").asText(providerOrderId);
                String payId = paymentEntity.path("id").asText(null);
                String failCode = paymentEntity.path("error_code").asText("PAYMENT_FAILED");
                String failReason = paymentEntity.path("error_description").asText("Payment attempt failed");
                settlementService.recordFailedAttemptInTx(
                        gatewayClient.providerName(), orderId, payId, failCode, failReason, eventId
                );
                webhookEventRepository.updateStatus(gatewayClient.providerName(), eventId, "PROCESSED", orderId);
            }
            case "refund.processed" -> {
                String refundId = refundEntity.path("id").asText(null);
                if (refundId != null) {
                    refundService.handleRefundWebhook(gatewayClient.providerName(), refundId, true, null);
                }
                webhookEventRepository.updateStatus(gatewayClient.providerName(), eventId, "PROCESSED", providerOrderId);
            }
            case "refund.failed" -> {
                String refundId = refundEntity.path("id").asText(null);
                String reason = refundEntity.path("failure_reason").asText("Refund failed at gateway");
                if (refundId != null) {
                    refundService.handleRefundWebhook(gatewayClient.providerName(), refundId, false, reason);
                }
                webhookEventRepository.updateStatus(gatewayClient.providerName(), eventId, "PROCESSED", providerOrderId);
            }
            default -> webhookEventRepository.updateStatus(gatewayClient.providerName(), eventId, "IGNORED", providerOrderId);
        }

        return new WebhookTxOutcome(false, appId, pendingRefundId);
    }

    private String buildFallbackEventId(String eventType, String paymentId, String refundId, String orderId) {
        String entity = refundId != null ? refundId : (paymentId != null ? paymentId : String.valueOf(orderId));
        return eventType + ":" + entity;
    }

    public record WebhookResult(boolean received, boolean deduplicated, String eventId, String eventType) {}

    private record WebhookTxOutcome(boolean deduplicated, UUID applicationId, UUID pendingRefundId) {}
}
