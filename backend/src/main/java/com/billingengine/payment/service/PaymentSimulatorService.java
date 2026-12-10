package com.billingengine.payment.service;

import com.billingengine.common.exception.BillingException;
import com.billingengine.payment.dto.PaymentDtos.PaymentResponse;
import com.billingengine.payment.dto.PaymentDtos.VerifyPaymentRequest;
import com.billingengine.payment.entity.Payment;
import com.billingengine.payment.entity.PaymentRecordStatus;
import com.billingengine.payment.gateway.LocalTestGatewayClient;
import com.billingengine.payment.gateway.RoutingPaymentGatewayClient;
import com.billingengine.payment.repository.PaymentRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

/**
 * Strictly simulator-mode-only test checkout helper that exercises the genuine signature,
 * provider-side verification, webhook deduplication, and settlement pipeline.
 */
@Service
public class PaymentSimulatorService {

    private final RoutingPaymentGatewayClient routingGatewayClient;
    private final LocalTestGatewayClient localGateway;
    private final PaymentRepository paymentRepository;
    private final PaymentCheckoutService checkoutService;
    private final WebhookService webhookService;
    private final ObjectMapper objectMapper;

    public PaymentSimulatorService(RoutingPaymentGatewayClient routingGatewayClient,
                                   LocalTestGatewayClient localGateway,
                                   PaymentRepository paymentRepository,
                                   PaymentCheckoutService checkoutService,
                                   WebhookService webhookService,
                                   ObjectMapper objectMapper) {
        this.routingGatewayClient = routingGatewayClient;
        this.localGateway = localGateway;
        this.paymentRepository = paymentRepository;
        this.checkoutService = checkoutService;
        this.webhookService = webhookService;
        this.objectMapper = objectMapper;
    }

    public boolean isSimulatorMode() {
        return routingGatewayClient.isSimulatorMode();
    }

    public PaymentResponse simulateOutcome(UUID appId, UUID requiredCustomerId, UUID paymentId,
                                           String outcome, String actorType, String actorId) {
        if (!routingGatewayClient.isSimulatorMode()) {
            throw BillingException.forbidden("SIMULATOR_DISABLED",
                    "Simulated checkout is strictly disabled outside simulator mode");
        }

        Payment payment = paymentRepository.findByIdAndApplicationId(paymentId, appId)
                .orElseThrow(() -> BillingException.notFound("PAYMENT_NOT_FOUND", "Payment not found"));

        if (requiredCustomerId != null && !payment.getCustomerId().equals(requiredCustomerId)) {
            throw BillingException.forbidden("FORBIDDEN", "Payment does not belong to customer");
        }
        if (payment.getProviderOrderId() == null ||
                (payment.getStatus() != PaymentRecordStatus.PENDING && payment.getStatus() != PaymentRecordStatus.ATTEMPTED)) {
            throw BillingException.conflict("PAYMENT_NOT_PENDING",
                    "Payment order cannot be simulated in status " + payment.getStatus());
        }

        String simPaymentId = "pay_sim_" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
        if ("SUCCESS".equalsIgnoreCase(outcome)) {
            long amountPaise = PaymentAmountUtils.toPaise(payment.getAmount());
            localGateway.registerCapturedPayment(simPaymentId, payment.getProviderOrderId(), amountPaise, payment.getCurrency());
            String sig = localGateway.signCheckout(payment.getProviderOrderId(), simPaymentId);
            return checkoutService.verifyAndSettle(
                    appId,
                    requiredCustomerId,
                    actorType,
                    actorId,
                    new VerifyPaymentRequest(payment.getProviderOrderId(), simPaymentId, sig)
            );
        }

        if ("FAILED".equalsIgnoreCase(outcome)) {
            try {
                byte[] rawBody = objectMapper.writeValueAsString(Map.of(
                        "event", "payment.failed",
                        "payload", Map.of("payment", Map.of("entity", Map.of(
                                "id", simPaymentId,
                                "order_id", payment.getProviderOrderId(),
                                "error_code", "SIMULATED_CARD_DECLINED",
                                "error_description", "Simulated checkout failure for test verification"
                        )))
                )).getBytes(StandardCharsets.UTF_8);
                String whSig = localGateway.signWebhook(rawBody);
                webhookService.handleRazorpayWebhook(rawBody, whSig, "evt_sim_" + UUID.randomUUID());
            } catch (BillingException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new IllegalStateException("Failed to serialize simulated webhook", ex);
            }
            Payment updated = paymentRepository.findByIdAndApplicationId(paymentId, appId).orElseThrow();
            return checkoutService.buildResponse(updated, false);
        }

        throw BillingException.badRequest("INVALID_SIMULATION_OUTCOME", "Outcome must be SUCCESS or FAILED");
    }
}
