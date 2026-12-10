package com.billingengine.payment.gateway;

import com.billingengine.common.exception.BillingException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Local Razorpay-compatible test gateway supporting real HMAC-SHA256 signatures,
 * receipt-based order recovery, provider payment inspection, and deterministic failure injection.
 */
@Component
public class LocalTestGatewayClient implements PaymentGatewayClient {

    private final String keyId;
    private final String keySecret;
    private final String webhookSecret;

    private final Map<String, GatewayOrder> ordersByReceipt = new ConcurrentHashMap<>();
    private final Map<String, GatewayOrder> ordersById = new ConcurrentHashMap<>();
    private final Map<String, ProviderPaymentDetails> paymentsById = new ConcurrentHashMap<>();
    private final Map<String, GatewayRefund> refundsByIdempKey = new ConcurrentHashMap<>();
    private final AtomicBoolean failNextCreateOrder = new AtomicBoolean(false);
    private final AtomicBoolean failNextRefund = new AtomicBoolean(false);

    public LocalTestGatewayClient(
            @Value("${app.payments.razorpay.key-id}") String keyId,
            @Value("${app.payments.razorpay.key-secret}") String keySecret,
            @Value("${app.payments.razorpay.webhook-secret}") String webhookSecret
    ) {
        this.keyId = keyId;
        this.keySecret = keySecret;
        this.webhookSecret = webhookSecret;
    }

    @Override
    public String providerName() {
        return PROVIDER_RAZORPAY;
    }

    @Override
    public String publicKeyId() {
        return keyId;
    }

    @Override
    public GatewayOrder createOrder(String receipt, long amountInPaise, String currency, Map<String, String> notes) {
        if (failNextCreateOrder.compareAndSet(true, false)) {
            throw new BillingException(HttpStatus.BAD_GATEWAY, "GATEWAY_UNAVAILABLE", "Simulated Razorpay order creation timeout");
        }
        return ordersByReceipt.computeIfAbsent(receipt, r -> {
            String orderId = "order_test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
            GatewayOrder order = new GatewayOrder(orderId, r, amountInPaise, currency, "created");
            ordersById.put(orderId, order);
            return order;
        });
    }

    @Override
    public Optional<GatewayOrder> findOrderByReceipt(String receipt) {
        return Optional.ofNullable(ordersByReceipt.get(receipt));
    }

    @Override
    public ProviderPaymentDetails fetchPayment(String providerPaymentId) {
        ProviderPaymentDetails explicit = paymentsById.get(providerPaymentId);
        if (explicit != null) {
            return explicit;
        }
        throw BillingException.notFound("PROVIDER_PAYMENT_NOT_FOUND",
                "Payment '" + providerPaymentId + "' not found at gateway");
    }

    @Override
    public GatewayRefund initiateRefund(String providerPaymentId, long amountInPaise, String idempotencyKey, String reason) {
        if (failNextRefund.compareAndSet(true, false)) {
            throw new BillingException(HttpStatus.BAD_GATEWAY, "GATEWAY_REFUND_FAILED", "Simulated Razorpay refund API failure");
        }
        return refundsByIdempKey.computeIfAbsent(idempotencyKey, k -> {
            ProviderPaymentDetails pd = paymentsById.get(providerPaymentId);
            String currency = pd != null ? pd.currency() : "INR";
            String refundId = "rfnd_test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
            return new GatewayRefund(refundId, providerPaymentId, amountInPaise, currency, "processed");
        });
    }

    @Override
    public boolean verifyCheckoutSignature(String providerOrderId, String providerPaymentId, String signature) {
        String expected = HmacUtils.hmacSha256Hex(providerOrderId + "|" + providerPaymentId, keySecret);
        return HmacUtils.constantTimeEquals(expected, signature);
    }

    @Override
    public boolean verifyWebhookSignature(byte[] rawBody, String signature) {
        String expected = HmacUtils.hmacSha256Hex(rawBody, webhookSecret);
        return HmacUtils.constantTimeEquals(expected, signature);
    }

    // --- Helpers for local testing & live simulator ---

    public void registerCapturedPayment(String providerPaymentId, String providerOrderId, long amountInPaise, String currency) {
        paymentsById.put(providerPaymentId, new ProviderPaymentDetails(providerPaymentId, providerOrderId, amountInPaise, currency, "captured"));
    }

    public void registerPaymentWithStatus(String providerPaymentId, String providerOrderId, long amountInPaise, String currency, String status) {
        paymentsById.put(providerPaymentId, new ProviderPaymentDetails(providerPaymentId, providerOrderId, amountInPaise, currency, status));
    }

    public String signCheckout(String providerOrderId, String providerPaymentId) {
        return HmacUtils.hmacSha256Hex(providerOrderId + "|" + providerPaymentId, keySecret);
    }

    public String signWebhook(byte[] rawBody) {
        return HmacUtils.hmacSha256Hex(rawBody, webhookSecret);
    }

    public void failNextCreateOrder() {
        failNextCreateOrder.set(true);
    }

    public void failNextRefund() {
        failNextRefund.set(true);
    }
}
