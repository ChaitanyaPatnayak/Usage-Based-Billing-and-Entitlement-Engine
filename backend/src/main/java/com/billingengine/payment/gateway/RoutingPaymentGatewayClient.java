package com.billingengine.payment.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;

@Primary
@Component
public class RoutingPaymentGatewayClient implements PaymentGatewayClient {

    private final PaymentGatewayClient delegate;
    private final boolean simulatorMode;

    public RoutingPaymentGatewayClient(
            @Value("${app.payments.razorpay.mode:simulator}") String mode,
            LocalTestGatewayClient localClient,
            RazorpayGatewayClient razorpayClient
    ) {
        boolean isLive = "live".equalsIgnoreCase(mode);
        this.simulatorMode = !isLive;
        this.delegate = isLive ? razorpayClient : localClient;
    }

    public boolean isSimulatorMode() {
        return simulatorMode;
    }

    @Override public String providerName() { return delegate.providerName(); }
    @Override public String publicKeyId() { return delegate.publicKeyId(); }
    @Override public GatewayOrder createOrder(String receipt, long amountInPaise, String currency, Map<String, String> notes) {
        return delegate.createOrder(receipt, amountInPaise, currency, notes);
    }
    @Override public Optional<GatewayOrder> findOrderByReceipt(String receipt) { return delegate.findOrderByReceipt(receipt); }
    @Override public ProviderPaymentDetails fetchPayment(String providerPaymentId) { return delegate.fetchPayment(providerPaymentId); }
    @Override public GatewayRefund initiateRefund(String providerPaymentId, long amountInPaise, String idempotencyKey, String reason) {
        return delegate.initiateRefund(providerPaymentId, amountInPaise, idempotencyKey, reason);
    }
    @Override public boolean verifyCheckoutSignature(String providerOrderId, String providerPaymentId, String signature) {
        return delegate.verifyCheckoutSignature(providerOrderId, providerPaymentId, signature);
    }
    @Override public boolean verifyWebhookSignature(byte[] rawBody, String signature) {
        return delegate.verifyWebhookSignature(rawBody, signature);
    }
}
