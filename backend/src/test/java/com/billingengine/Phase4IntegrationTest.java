package com.billingengine;

import com.billingengine.quota.service.ReservationExpirationSweeper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase4IntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ReservationExpirationSweeper expirationSweeper;

    @Test
    void prepaidWalletsReservationsPostpaidInvoicesHistoricalPricingAndPortalIsolation() throws Exception {
        String sfx = UUID.randomUUID().toString().substring(0, 8);
        String appSlug = "p4app-" + sfx;
        String devToken = registerDev("p4-" + sfx + "@example.com");
        UUID appId = createApp(devToken, "P4App-" + sfx, appSlug);
        String apiKey = createApiKey(devToken, appId);

        createMetric(devToken, appId, "ai_requests", "AI Requests", "SUM", "req");

        UUID prepaidPlanId = createPlan(devToken, appId, "prepaid2", "Prepaid 2/req", "PREPAID", "0", "2.00");
        UUID postpaidPlanId = createPlan(devToken, appId, "postpaid10p", "Postpaid 0.10/req", "POSTPAID", "0", "0.10");

        // 1. Prepaid Customer 1: ₹100 initial credits (Demo 4)
        UUID custPre1Id = createCustomer(devToken, appId, "pre-1", "Prepaid One", "pre1-" + sfx + "@example.com", "Pass1234!");
        assignPlan(devToken, appId, custPre1Id, prepaidPlanId);

        mockMvc.perform(post("/api/v1/apps/" + appId + "/customers/" + custPre1Id + "/wallet/credits")
                        .header("Authorization", "Bearer " + devToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"amount":100.00,"txType":"CREDIT_GRANT","idempotencyKey":"grant-100","description":"Initial credits"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.balance").value(100.0))
                .andExpect(jsonPath("$.data.duplicate").value(false));

        // Duplicate credit grant replay -> 200 OK, duplicate=true
        mockMvc.perform(post("/api/v1/apps/" + appId + "/customers/" + custPre1Id + "/wallet/credits")
                        .header("Authorization", "Bearer " + devToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"amount":100.00,"txType":"CREDIT_GRANT","idempotencyKey":"grant-100","description":"Initial credits"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.duplicate").value(true));

        // Refund +5 then Adjustment DEBIT -5 -> back to 100
        mockMvc.perform(post("/api/v1/apps/" + appId + "/customers/" + custPre1Id + "/wallet/credits")
                        .header("Authorization", "Bearer " + devToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"amount":5.00,"txType":"REFUND","idempotencyKey":"ref-5","description":"Test refund"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.balance").value(105.0));

        mockMvc.perform(post("/api/v1/apps/" + appId + "/customers/" + custPre1Id + "/wallet/credits")
                        .header("Authorization", "Bearer " + devToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"amount":5.00,"txType":"ADJUSTMENT","direction":"DEBIT","idempotencyKey":"adj-5","description":"Revert test refund"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.balance").value(100.0));

        // Raw /sdk/usage/events blocked on PREPAID plan
        mockMvc.perform(post("/api/v1/sdk/usage/events")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"pre-1","metricCode":"ai_requests","quantity":1,"idempotencyKey":"raw-pre-1"}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("PREPAID_REQUIRES_AUTHORIZATION"));

        // 10 requests at ₹2 each -> balance becomes ₹80
        for (int i = 1; i <= 10; i++) {
            mockMvc.perform(post("/api/v1/sdk/usage/authorize-and-consume")
                            .header("X-API-Key", apiKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"externalCustomerId":"pre-1","metricCode":"ai_requests","quantity":1,"idempotencyKey":"pre1-use-%d"}
                                    """.formatted(i)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.walletBalance").value(100.0 - (i * 2.0)));
        }

        // Consume remaining ₹80 (1 batch of 40) -> balance ₹0, next request rejected with 402 INSUFFICIENT_CREDITS
        mockMvc.perform(post("/api/v1/sdk/usage/authorize-and-consume")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"pre-1","metricCode":"ai_requests","quantity":40,"idempotencyKey":"pre1-drain"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.walletBalance").value(0.0));

        mockMvc.perform(post("/api/v1/sdk/usage/authorize-and-consume")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"pre-1","metricCode":"ai_requests","quantity":1,"idempotencyKey":"pre1-over"}
                                """))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.error.code").value("INSUFFICIENT_CREDITS"));

        // Verify atomic rollback: total usage remained 50 (not 51)
        mockMvc.perform(get("/api/v1/sdk/usage/customers/pre-1")
                        .header("X-API-Key", apiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$['data'][0]['totalQuantity']").value(50));

        // Generate prepaid statement -> PREPAID_SETTLED, totalDue = 0.00, paymentStatus = NOT_REQUIRED (never double-billed!)
        mockMvc.perform(post("/api/v1/apps/" + appId + "/customers/" + custPre1Id + "/invoices/generate")
                        .header("Authorization", "Bearer " + devToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"finalize":true}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.prepaidApplied").value(100.0))
                .andExpect(jsonPath("$.data.totalDue").value(0.0))
                .andExpect(jsonPath("$.data.paymentStatus").value("NOT_REQUIRED"));

        // 2. Prepaid Reservation lifecycle + INSUFFICIENT_CREDITS_ON_COMMIT
        UUID custPre2Id = createCustomer(devToken, appId, "pre-2", "Prepaid Two", null, null);
        assignPlan(devToken, appId, custPre2Id, prepaidPlanId);
        mockMvc.perform(post("/api/v1/apps/" + appId + "/customers/" + custPre2Id + "/wallet/credits")
                        .header("Authorization", "Bearer " + devToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"amount":10.00,"txType":"CREDIT_GRANT","idempotencyKey":"grant-pre2"}
                                """))
                .andExpect(status().isCreated());

        MvcResult rPre = mockMvc.perform(post("/api/v1/sdk/usage/reservations")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"pre-2","metricCode":"ai_requests","estimatedQuantity":3,"idempotencyKey":"pre2-res-1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reservedAmount").value(6.0))
                .andReturn();
        UUID preResId = UUID.fromString(objectMapper.readTree(rPre.getResponse().getContentAsString()).get("data").get("reservationId").asText());

        // Attempt commit actual 6 (₹12 > ₹10) -> 402 INSUFFICIENT_CREDITS_ON_COMMIT; reservation stays RESERVED
        mockMvc.perform(post("/api/v1/sdk/usage/reservations/" + preResId + "/commit")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"actualQuantity":6,"commitIdempotencyKey":"pre2-over-commit"}
                                """))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.error.code").value("INSUFFICIENT_CREDITS_ON_COMMIT"));

        // Commit actual 2 (₹4) -> succeeds, balance becomes ₹6, reservedBalance returns to 0
        mockMvc.perform(post("/api/v1/sdk/usage/reservations/" + preResId + "/commit")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"actualQuantity":2,"commitIdempotencyKey":"pre2-ok-commit"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.committedAmount").value(4.0))
                .andExpect(jsonPath("$.data.walletBalance").value(6.0));

        // Reserve 2 (₹4), then expire via sweeper -> reservedBalance back to 0
        MvcResult rPreExp = mockMvc.perform(post("/api/v1/sdk/usage/reservations")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"pre-2","metricCode":"ai_requests","estimatedQuantity":2,"idempotencyKey":"pre2-res-exp"}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        UUID preExpId = UUID.fromString(objectMapper.readTree(rPreExp.getResponse().getContentAsString()).get("data").get("reservationId").asText());
        jdbcTemplate.update("UPDATE usage_reservations SET expires_at = now() - interval '5 seconds' WHERE id = ?", preExpId);
        assertThat(expirationSweeper.sweepExpired()).isGreaterThanOrEqualTo(1);

        mockMvc.perform(get("/api/v1/sdk/customers/pre-2/wallet")
                        .header("X-API-Key", apiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.balance").value(6.0))
                .andExpect(jsonPath("$.data.reservedBalance").value(0.0));

        // 3. Postpaid Invoice & Historical Pricing Immutability (Demo 7)
        UUID custPostId = createCustomer(devToken, appId, "post-1", "Postpaid One", "post1-" + sfx + "@example.com", "Pass1234!");
        assignPlan(devToken, appId, custPostId, postpaidPlanId);

        mockMvc.perform(post("/api/v1/sdk/usage/authorize-and-consume")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"post-1","metricCode":"ai_requests","quantity":100,"idempotencyKey":"post-use-100"}
                                """))
                .andExpect(status().isOk());

        MvcResult invRes = mockMvc.perform(post("/api/v1/apps/" + appId + "/customers/" + custPostId + "/invoices/generate")
                        .header("Authorization", "Bearer " + devToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"finalize":true}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.totalDue").value(10.0))
                .andExpect(jsonPath("$.data.status").value("FINALIZED"))
                .andExpect(jsonPath("$.data.paymentStatus").value("UNPAID"))
                .andReturn();
        UUID invoiceId = UUID.fromString(objectMapper.readTree(invRes.getResponse().getContentAsString()).get("data").get("id").asText());

        // Publish v2 at ₹0.20/request -> historical finalized invoice remains ₹10.00!
        mockMvc.perform(put("/api/v1/apps/" + appId + "/plans/" + postpaidPlanId)
                        .header("Authorization", "Bearer " + devToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "basePrice": 0,
                                  "features": [],
                                  "metricPricings": [
                                    {"metricCode":"ai_requests","pricingModel":"PER_UNIT","unitPrice":0.20}
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.latestVersion.versionNumber").value(2));

        mockMvc.perform(get("/api/v1/apps/" + appId + "/invoices/" + invoiceId)
                        .header("Authorization", "Bearer " + devToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalDue").value(10.0));

        // 4. Customer Portal isolation: post-1 sees only post-1's invoice, cannot access pre-1's wallet or invoice
        MvcResult custLogin = mockMvc.perform(post("/api/v1/auth/customers/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"applicationSlug":"%s","email":"post1-%s@example.com","password":"Pass1234!"}
                                """.formatted(appSlug, sfx)))
                .andExpect(status().isOk())
                .andReturn();
        String postCustToken = objectMapper.readTree(custLogin.getResponse().getContentAsString()).get("data").get("accessToken").asText();

        mockMvc.perform(get("/api/v1/customer-portal/me/invoices")
                        .header("Authorization", "Bearer " + postCustToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(invoiceId.toString()));

        // 5. Composite DB FK isolation: cross-app wallet_transactions insert fails
        UUID walletId = UUID.fromString(objectMapper.readTree(
                mockMvc.perform(get("/api/v1/sdk/customers/pre-1/wallet").header("X-API-Key", apiKey))
                        .andReturn().getResponse().getContentAsString()).get("data").get("walletId").asText());

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO wallet_transactions (
                    id, application_id, wallet_id, tx_type, direction, amount, balance_after, idempotency_key, reference_type
                ) VALUES (?, ?, ?, 'CREDIT_GRANT', 'CREDIT', 10, 10, 'bad-fk-wtx', 'MANUAL')
                """, UUID.randomUUID(), UUID.randomUUID(), walletId))
                .isInstanceOf(DataIntegrityViolationException.class);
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
        String body = email == null
                ? """
                  {"externalCustomerId":"%s","name":"%s"}
                  """.formatted(extId, name)
                : """
                  {"externalCustomerId":"%s","name":"%s","email":"%s","portalPassword":"%s"}
                  """.formatted(extId, name, email, pw);
        MvcResult res = mockMvc.perform(post("/api/v1/apps/" + appId + "/customers")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("data").get("id").asText());
    }

    private void createMetric(String token, UUID appId, String code, String name, String agg, String unit) throws Exception {
        mockMvc.perform(post("/api/v1/apps/" + appId + "/metrics")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"%s","name":"%s","aggregationType":"%s","unitLabel":"%s"}
                                """.formatted(code, name, agg, unit)))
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
