package com.billingengine;

import com.billingengine.payment.gateway.LocalTestGatewayClient;
import com.billingengine.payment.service.PaymentExpirationSweeper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase5PaymentIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private LocalTestGatewayClient localGateway;
    @Autowired private PaymentExpirationSweeper paymentSweeper;
    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    void checkoutVerificationProviderValidationMultiAttemptRefundsAndWebhookIdempotency() throws Exception {
        String sfx = UUID.randomUUID().toString().substring(0, 8);
        String slug = "p5app-" + sfx;
        String devToken = registerDev("p5-" + sfx + "@example.com");
        UUID appId = createApp(devToken, "P5App-" + sfx, slug);
        String apiKey = createApiKey(devToken, appId);
        createMetric(devToken, appId, "ai_requests");

        UUID postpaidPlanId = createPlan(devToken, appId, "post100", "Post 100", "POSTPAID", "0", "10.00");
        UUID custId = createCustomer(devToken, appId, "p5-cust", "P5 Customer", "p5cust-" + sfx + "@example.com", "Pass1234!");
        UUID otherCustId = createCustomer(devToken, appId, "p5-other", "Other Cust", "p5other-" + sfx + "@example.com", "Pass1234!");
        assignPlan(devToken, appId, custId, postpaidPlanId);
        String custToken = loginCustomer(slug, "p5cust-" + sfx + "@example.com", "Pass1234!");
        String otherCustToken = loginCustomer(slug, "p5other-" + sfx + "@example.com", "Pass1234!");

        // 1. Amount precision validation
        mockMvc.perform(post("/api/v1/customer-portal/me/payments/checkout")
                        .header("Authorization", "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"purpose":"CREDIT_TOPUP","amount":10.125,"idempotencyKey":"prec-bad"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_AMOUNT_PRECISION"));

        // 2. Wallet top-up checkout -> provider-side validation -> valid verification -> webhook replay idempotency
        MvcResult topupRes = mockMvc.perform(post("/api/v1/customer-portal/me/payments/checkout")
                        .header("Authorization", "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"purpose":"CREDIT_TOPUP","amount":100.50,"idempotencyKey":"topup-100"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.amountInPaise").value(10050))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andReturn();
        JsonNode topupJson = objectMapper.readTree(topupRes.getResponse().getContentAsString()).get("data");
        String topupOrderId = topupJson.get("providerOrderId").asText();

        // Invalid signature rejected
        String payTop1 = "pay_top_1_" + sfx;
        String payWrongAmt = "pay_wrong_amt_" + sfx;
        String payUncaptured = "pay_uncaptured_" + sfx;

        mockMvc.perform(post("/api/v1/customer-portal/me/payments/verify")
                        .header("Authorization", "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"providerOrderId":"%s","providerPaymentId":"%s","providerSignature":"bad_sig"}
                                """.formatted(topupOrderId, payTop1)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_PAYMENT_SIGNATURE"));

        // Provider-side validation: wrong amount / uncaptured rejected cleanly
        localGateway.registerPaymentWithStatus(payWrongAmt, topupOrderId, 5000L, "INR", "captured");
        mockMvc.perform(post("/api/v1/customer-portal/me/payments/verify")
                        .header("Authorization", "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"providerOrderId":"%s","providerPaymentId":"%s","providerSignature":"%s"}
                                """.formatted(topupOrderId, payWrongAmt, localGateway.signCheckout(topupOrderId, payWrongAmt))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("PAYMENT_AMOUNT_MISMATCH"));

        localGateway.registerPaymentWithStatus(payUncaptured, topupOrderId, 10050L, "INR", "authorized");
        mockMvc.perform(post("/api/v1/customer-portal/me/payments/verify")
                        .header("Authorization", "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"providerOrderId":"%s","providerPaymentId":"%s","providerSignature":"%s"}
                                """.formatted(topupOrderId, payUncaptured, localGateway.signCheckout(topupOrderId, payUncaptured))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("PAYMENT_NOT_CAPTURED"));

        // Cross-customer isolation on verify
        localGateway.registerCapturedPayment(payTop1, topupOrderId, 10050L, "INR");
        mockMvc.perform(post("/api/v1/customer-portal/me/payments/verify")
                        .header("Authorization", "Bearer " + otherCustToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"providerOrderId":"%s","providerPaymentId":"%s","providerSignature":"%s"}
                                """.formatted(topupOrderId, payTop1, localGateway.signCheckout(topupOrderId, payTop1))))
                .andExpect(status().isForbidden());

        // Valid verify settles wallet once
        mockMvc.perform(post("/api/v1/customer-portal/me/payments/verify")
                        .header("Authorization", "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"providerOrderId":"%s","providerPaymentId":"%s","providerSignature":"%s"}
                                """.formatted(topupOrderId, payTop1, localGateway.signCheckout(topupOrderId, payTop1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"));

        mockMvc.perform(get("/api/v1/customer-portal/me/wallet")
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.balance").value(100.5));

        // Webhook replay (Demo 8) -> first with evt_cap_1 deduplicates at payment level, second replay deduplicates at webhook table!
        String evtCap1 = "evt_cap_1_" + sfx;
        byte[] capWebhook = buildWebhookBody("payment.captured", topupOrderId, payTop1, 10050L, "INR", "captured");
        mockMvc.perform(post("/api/v1/webhooks/payments/razorpay")
                        .header("X-Razorpay-Event-Id", evtCap1)
                        .header("X-Razorpay-Signature", localGateway.signWebhook(capWebhook))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(capWebhook))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deduplicated").value(false));

        mockMvc.perform(post("/api/v1/webhooks/payments/razorpay")
                        .header("X-Razorpay-Event-Id", evtCap1)
                        .header("X-Razorpay-Signature", localGateway.signWebhook(capWebhook))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(capWebhook))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deduplicated").value(true));

        // Invalid webhook signature rejected
        mockMvc.perform(post("/api/v1/webhooks/payments/razorpay")
                        .header("X-Razorpay-Event-Id", "evt_bad_sig_" + sfx)
                        .header("X-Razorpay-Signature", "tampered")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(capWebhook))
                .andExpect(status().isUnauthorized());

        // Wallet still 100.50 (never double-credited!)
        mockMvc.perform(get("/api/v1/customer-portal/me/wallet")
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.balance").value(100.5));

        // 3. Invoice payment: gateway failure -> UNPAID; cancel -> UNPAID; multi-attempt failure + retry success
        mockMvc.perform(post("/api/v1/sdk/usage/authorize-and-consume")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"p5-cust","metricCode":"ai_requests","quantity":5,"idempotencyKey":"p5-use-1"}
                                """))
                .andExpect(status().isOk());

        MvcResult invRes = mockMvc.perform(post("/api/v1/apps/" + appId + "/customers/" + custId + "/invoices/generate")
                        .header("Authorization", "Bearer " + devToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"finalize":true}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.totalDue").value(50.0))
                .andReturn();
        UUID invoiceId = UUID.fromString(objectMapper.readTree(invRes.getResponse().getContentAsString()).get("data").get("id").asText());

        // Gateway failure during checkout -> invoice reverts back to UNPAID
        localGateway.failNextCreateOrder();
        mockMvc.perform(post("/api/v1/customer-portal/me/payments/checkout")
                        .header("Authorization", "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"purpose":"INVOICE_SETTLEMENT","invoiceId":"%s","idempotencyKey":"inv-fail-init"}
                                """.formatted(invoiceId)))
                .andExpect(status().isBadGateway());

        mockMvc.perform(get("/api/v1/customer-portal/me/invoices/" + invoiceId)
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.paymentStatus").value("UNPAID"));

        // Order A created -> expires via sweeper -> invoice returns to UNPAID -> Order B created -> payment.failed + retry capture succeeds
        MvcResult orderARes = mockMvc.perform(post("/api/v1/customer-portal/me/payments/checkout")
                        .header("Authorization", "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"purpose":"INVOICE_SETTLEMENT","invoiceId":"%s","idempotencyKey":"inv-order-a"}
                                """.formatted(invoiceId)))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode orderA = objectMapper.readTree(orderARes.getResponse().getContentAsString()).get("data");
        UUID paymentAId = UUID.fromString(orderA.get("id").asText());
        String providerOrderA = orderA.get("providerOrderId").asText();

        jdbcTemplate.update("UPDATE payments SET expires_at = now() - interval '5 seconds' WHERE id = ?", paymentAId);
        assertThat(paymentSweeper.sweepExpired()).isGreaterThanOrEqualTo(1);

        mockMvc.perform(get("/api/v1/customer-portal/me/invoices/" + invoiceId)
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.paymentStatus").value("UNPAID"));

        // Order B created
        MvcResult orderBRes = mockMvc.perform(post("/api/v1/customer-portal/me/payments/checkout")
                        .header("Authorization", "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"purpose":"INVOICE_SETTLEMENT","invoiceId":"%s","idempotencyKey":"inv-order-b"}
                                """.formatted(invoiceId)))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode orderB = objectMapper.readTree(orderBRes.getResponse().getContentAsString()).get("data");
        UUID paymentBId = UUID.fromString(orderB.get("id").asText());
        String providerOrderB = orderB.get("providerOrderId").asText();

        // Attempt 1 fails on Order B -> order becomes ATTEMPTED (NOT permanently FAILED)
        byte[] failWebhook = buildWebhookBody("payment.failed", providerOrderB, "pay_b_fail_1_" + sfx, 5000L, "INR", "failed");
        mockMvc.perform(post("/api/v1/webhooks/payments/razorpay")
                        .header("X-Razorpay-Event-Id", "evt_fail_b1_" + sfx)
                        .header("X-Razorpay-Signature", localGateway.signWebhook(failWebhook))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(failWebhook))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/apps/" + appId + "/payments/" + paymentBId)
                        .header("Authorization", "Bearer " + devToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ATTEMPTED"))
                .andExpect(jsonPath("$.data.attempts.length()").value(1));

        // Attempt 2 succeeds on Order B -> invoice settles to PAID!
        byte[] okBWebhook = buildWebhookBody("payment.captured", providerOrderB, "pay_b_ok_2_" + sfx, 5000L, "INR", "captured");
        mockMvc.perform(post("/api/v1/webhooks/payments/razorpay")
                        .header("X-Razorpay-Event-Id", "evt_ok_b2_" + sfx)
                        .header("X-Razorpay-Signature", localGateway.signWebhook(okBWebhook))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(okBWebhook))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/customer-portal/me/invoices/" + invoiceId)
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.paymentStatus").value("PAID"));

        // 4. Double-payment collision: Late capture arrives for expired Order A after Order B already paid invoice!
        // Must trigger tracked gateway refund (payment_refunds) and transition Order A -> REFUNDED, NOT credit wallet!
        byte[] lateAWebhook = buildWebhookBody("payment.captured", providerOrderA, "pay_late_a_" + sfx, 5000L, "INR", "captured");
        mockMvc.perform(post("/api/v1/webhooks/payments/razorpay")
                        .header("X-Razorpay-Event-Id", "evt_late_a_" + sfx)
                        .header("X-Razorpay-Signature", localGateway.signWebhook(lateAWebhook))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(lateAWebhook))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/apps/" + appId + "/payments/" + paymentAId)
                        .header("Authorization", "Bearer " + devToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REFUNDED"))
                .andExpect(jsonPath("$.data.refunds.length()").value(1))
                .andExpect(jsonPath("$.data.refunds[0].status").value("PROCESSED"))
                .andExpect(jsonPath("$.data.refunds[0].providerRefundId").isNotEmpty());

        // Wallet balance remained untouched at 100.50 (no fake internal wallet credit for duplicate invoice payment!)
        mockMvc.perform(get("/api/v1/customer-portal/me/wallet")
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.balance").value(100.5));

        // 5. Reconciliation test: INITIATING payment where Razorpay already created order recovers providerOrderId
        UUID stuckPayId = UUID.randomUUID();
        var gwOrder = localGateway.createOrder(stuckPayId.toString(), 2500L, "INR", Map.of());
        jdbcTemplate.update("""
                INSERT INTO payments (id, application_id, customer_id, purpose, provider, amount, currency, status, idempotency_key, expires_at)
                VALUES (?, ?, ?, 'CREDIT_TOPUP', 'RAZORPAY', 25.0000, 'INR', 'INITIATING', 'reconcile-key', now() + interval '30 minutes')
                """, stuckPayId, appId, custId);

        mockMvc.perform(post("/api/v1/apps/" + appId + "/payments/" + stuckPayId + "/reconcile")
                        .header("Authorization", "Bearer " + devToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.providerOrderId").value(gwOrder.providerOrderId()));
    }

    private byte[] buildWebhookBody(String event, String orderId, String paymentId, long amountPaise, String currency, String status) throws Exception {
        Map<String, Object> payload = Map.of(
                "event", event,
                "payload", Map.of(
                        "payment", Map.of(
                                "entity", Map.of(
                                        "id", paymentId,
                                        "order_id", orderId,
                                        "amount", amountPaise,
                                        "currency", currency,
                                        "status", status
                                )
                        )
                )
        );
        return objectMapper.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8);
    }

    private String registerDev(String email) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/auth/developers/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"StrongPass123!","fullName":"Dev"}
                                """.formatted(email)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("data").get("accessToken").asText();
    }

    private UUID createApp(String token, String name, String slug) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/apps")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"%s","slug":"%s","currency":"INR"}
                                """.formatted(name, slug)))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("data").get("id").asText());
    }

    private String createApiKey(String token, UUID appId) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/apps/" + appId + "/api-keys")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"sdk-key"}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("data").get("rawKey").asText();
    }

    private UUID createCustomer(String token, UUID appId, String extId, String name, String email, String pw) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/apps/" + appId + "/customers")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"%s","name":"%s","email":"%s","portalPassword":"%s"}
                                """.formatted(extId, name, email, pw)))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("data").get("id").asText());
    }

    private String loginCustomer(String slug, String email, String pw) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/auth/customers/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"applicationSlug":"%s","email":"%s","password":"%s"}
                                """.formatted(slug, email, pw)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("data").get("accessToken").asText();
    }

    private void createMetric(String token, UUID appId, String code) throws Exception {
        mockMvc.perform(post("/api/v1/apps/" + appId + "/metrics")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"%s","name":"AI Requests","aggregationType":"SUM","unitLabel":"req"}
                                """.formatted(code)))
                .andExpect(status().isCreated());
    }

    private UUID createPlan(String token, UUID appId, String code, String name, String mode, String base, String unitPrice) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/apps/" + appId + "/plans")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "%s",
                                  "name": "%s",
                                  "billingMode": "%s",
                                  "billingInterval": "MONTHLY",
                                  "basePrice": %s,
                                  "features": [],
                                  "metricPricings": [
                                    {"metricCode":"ai_requests","pricingModel":"PER_UNIT","unitPrice":%s}
                                  ]
                                }
                                """.formatted(code, name, mode, base, unitPrice)))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("data").get("id").asText());
    }

    private void assignPlan(String token, UUID appId, UUID custId, UUID planId) throws Exception {
        mockMvc.perform(post("/api/v1/apps/" + appId + "/customers/" + custId + "/subscriptions")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"planId":"%s","resetPeriodOnChange":false}
                                """.formatted(planId)))
                .andExpect(status().isCreated());
    }
}
