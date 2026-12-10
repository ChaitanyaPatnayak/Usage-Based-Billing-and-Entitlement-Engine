package com.billingengine.payment.gateway;

import java.util.Map;
import java.util.Optional;

public interface PaymentGatewayClient {

    String PROVIDER_RAZORPAY = "RAZORPAY";

    String providerName();

    String publicKeyId();

    GatewayOrder createOrder(String receipt, long amountInPaise, String currency, Map<String, String> notes);

    Optional<GatewayOrder> findOrderByReceipt(String receipt);

    ProviderPaymentDetails fetchPayment(String providerPaymentId);

    GatewayRefund initiateRefund(String providerPaymentId, long amountInPaise, String idempotencyKey, String reason);

    boolean verifyCheckoutSignature(String providerOrderId, String providerPaymentId, String signature);

    boolean verifyWebhookSignature(byte[] rawBody, String signature);

    record GatewayOrder(String providerOrderId, String receipt, long amountInPaise, String currency, String status) {}

    record ProviderPaymentDetails(String providerPaymentId, String providerOrderId, long amountInPaise, String currency, String status) {}

    record GatewayRefund(String providerRefundId, String providerPaymentId, long amountInPaise, String currency, String status) {}
}
