package com.billingengine.payment.gateway;

import com.billingengine.common.exception.BillingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

@Component
public class RazorpayGatewayClient implements PaymentGatewayClient {

    private final String keyId;
    private final String keySecret;
    private final String webhookSecret;
    private final String baseUrl;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public RazorpayGatewayClient(
            @Value("${app.payments.razorpay.key-id}") String keyId,
            @Value("${app.payments.razorpay.key-secret}") String keySecret,
            @Value("${app.payments.razorpay.webhook-secret}") String webhookSecret,
            @Value("${app.payments.razorpay.base-url}") String baseUrl,
            ObjectMapper objectMapper
    ) {
        this.keyId = keyId;
        this.keySecret = keySecret;
        this.webhookSecret = webhookSecret;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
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
        try {
            String body = objectMapper.writeValueAsString(Map.of(
                    "amount", amountInPaise,
                    "currency", currency,
                    "receipt", receipt,
                    "notes", notes
            ));
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/v1/orders"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", basicAuth())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new BillingException(HttpStatus.BAD_GATEWAY, "GATEWAY_ORDER_FAILED",
                        "Razorpay order creation failed with status " + resp.statusCode());
            }
            JsonNode json = objectMapper.readTree(resp.body());
            return new GatewayOrder(
                    json.get("id").asText(),
                    json.path("receipt").asText(receipt),
                    json.get("amount").asLong(),
                    json.get("currency").asText(),
                    json.path("status").asText("created")
            );
        } catch (BillingException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BillingException(HttpStatus.BAD_GATEWAY, "GATEWAY_UNAVAILABLE", "Failed to call Razorpay orders API");
        }
    }

    @Override
    public Optional<GatewayOrder> findOrderByReceipt(String receipt) {
        try {
            String encoded = URLEncoder.encode(receipt, StandardCharsets.UTF_8);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/v1/orders?receipt=" + encoded))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", basicAuth())
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                return Optional.empty();
            }
            JsonNode items = objectMapper.readTree(resp.body()).path("items");
            if (!items.isArray() || items.isEmpty()) {
                return Optional.empty();
            }
            JsonNode o = items.get(0);
            return Optional.of(new GatewayOrder(
                    o.get("id").asText(),
                    o.path("receipt").asText(receipt),
                    o.get("amount").asLong(),
                    o.get("currency").asText(),
                    o.path("status").asText("created")
            ));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }

    @Override
    public ProviderPaymentDetails fetchPayment(String providerPaymentId) {
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/v1/payments/" + URLEncoder.encode(providerPaymentId, StandardCharsets.UTF_8)))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", basicAuth())
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new BillingException(HttpStatus.BAD_GATEWAY, "GATEWAY_FETCH_FAILED",
                        "Razorpay payment lookup failed with status " + resp.statusCode());
            }
            JsonNode p = objectMapper.readTree(resp.body());
            return new ProviderPaymentDetails(
                    p.get("id").asText(),
                    p.path("order_id").asText(null),
                    p.get("amount").asLong(),
                    p.get("currency").asText(),
                    p.get("status").asText()
            );
        } catch (BillingException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BillingException(HttpStatus.BAD_GATEWAY, "GATEWAY_UNAVAILABLE", "Failed to fetch payment from Razorpay");
        }
    }

    @Override
    public GatewayRefund initiateRefund(String providerPaymentId, long amountInPaise, String idempotencyKey, String reason) {
        try {
            String body = objectMapper.writeValueAsString(Map.of(
                    "amount", amountInPaise,
                    "notes", Map.of("reason", reason != null ? reason : "duplicate_payment", "idempotencyKey", idempotencyKey)
            ));
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/v1/payments/" + URLEncoder.encode(providerPaymentId, StandardCharsets.UTF_8) + "/refund"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", basicAuth())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new BillingException(HttpStatus.BAD_GATEWAY, "GATEWAY_REFUND_FAILED",
                        "Razorpay refund failed with status " + resp.statusCode());
            }
            JsonNode r = objectMapper.readTree(resp.body());
            return new GatewayRefund(
                    r.get("id").asText(),
                    r.path("payment_id").asText(providerPaymentId),
                    r.get("amount").asLong(),
                    r.path("currency").asText("INR"),
                    r.path("status").asText("pending")
            );
        } catch (BillingException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BillingException(HttpStatus.BAD_GATEWAY, "GATEWAY_UNAVAILABLE", "Failed to initiate refund at Razorpay");
        }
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

    private String basicAuth() {
        String raw = keyId + ":" + keySecret;
        return "Basic " + Base64.getEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }
}
