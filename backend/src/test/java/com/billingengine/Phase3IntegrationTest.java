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

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase3IntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ReservationExpirationSweeper expirationSweeper;

    @Test
    void pricingVersioningSubscriptionsEntitlementsHardQuotasAndReservationLifecycle() throws Exception {
        String sfx = UUID.randomUUID().toString().substring(0, 8);
        String devToken = registerDev("p3-" + sfx + "@example.com");
        UUID appId = createApp(devToken, "AIConnect-" + sfx, "aiconnect-" + sfx);
        String apiKey = createApiKey(devToken, appId);

        UUID freeCustId = createCustomer(devToken, appId, "free-user", "Free User");
        UUID proCustId = createCustomer(devToken, appId, "pro-user", "Pro User");
        createCustomer(devToken, appId, "unsub-user", "Unsub User");

        UUID metricReqId = createMetric(devToken, appId, "ai_requests", "AI Requests", "SUM", "requests");
        createMetric(devToken, appId, "ai_tokens", "AI Tokens", "SUM", "tokens");

        // 1. Create Free plan (hardLimit=5, basic_ai=true, advanced_ai=false) and Pro plan (graduated tokens)
        UUID freePlanId = createFreePlan(devToken, appId);
        UUID proPlanId = createProPlan(devToken, appId);

        // Assign Pro v1 to proCustId, then publish Pro v2 -> proCustId remains pinned to v1 until upgraded
        MvcResult proSubRes = mockMvc.perform(post("/api/v1/apps/" + appId + "/customers/" + proCustId + "/subscriptions")
                        .header("Authorization", "Bearer " + devToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"planId":"%s","resetPeriodOnChange":false}
                                """.formatted(proPlanId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.planVersionNumber").value(1))
                .andReturn();
        UUID proSubId = UUID.fromString(objectMapper.readTree(proSubRes.getResponse().getContentAsString()).get("data").get("id").asText());

        mockMvc.perform(put("/api/v1/apps/" + appId + "/plans/" + proPlanId)
                        .header("Authorization", "Bearer " + devToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "basePrice": 699.00,
                                  "features": [
                                    {"featureCode":"basic_ai","featureName":"Basic AI","enabled":true},
                                    {"featureCode":"advanced_ai","featureName":"Advanced AI","enabled":true}
                                  ],
                                  "metricPricings": [
                                    {"metricCode":"ai_requests","pricingModel":"INCLUDED_WITH_OVERAGE","includedQuantity":1000,"unitPrice":1.0}
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.latestVersion.versionNumber").value(2));

        // proCustId is still on version 1 until changed
        mockMvc.perform(get("/api/v1/apps/" + appId + "/customers/" + proCustId + "/subscriptions")
                        .header("Authorization", "Bearer " + devToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].subscription.planVersionNumber").value(1));

        // Upgrade proCustId -> switches to v2 and records PLAN_CHANGED history
        mockMvc.perform(post("/api/v1/apps/" + appId + "/customers/" + proCustId + "/subscriptions")
                        .header("Authorization", "Bearer " + devToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"planId":"%s","resetPeriodOnChange":false}
                                """.formatted(proPlanId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.planVersionNumber").value(2));

        // 2. Entitlement evaluation (unsubscribed, Free, Pro)
        mockMvc.perform(get("/api/v1/sdk/entitlements/unsub-user")
                        .header("X-API-Key", apiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasActiveSubscription").value(false))
                .andExpect(jsonPath("$.data.allowed").value(false))
                .andExpect(jsonPath("$.data.denialReason").value("NO_ACTIVE_SUBSCRIPTION"));

        mockMvc.perform(post("/api/v1/apps/" + appId + "/customers/" + freeCustId + "/subscriptions")
                        .header("Authorization", "Bearer " + devToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"planId":"%s","resetPeriodOnChange":false}
                                """.formatted(freePlanId)))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/sdk/entitlements/free-user?featureCode=advanced_ai")
                        .header("X-API-Key", apiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allowed").value(false))
                .andExpect(jsonPath("$.data.denialReason").value("FEATURE_NOT_ENTITLED"));

        mockMvc.perform(get("/api/v1/sdk/entitlements/pro-user?featureCode=advanced_ai")
                        .header("X-API-Key", apiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allowed").value(true));

        // 3. Hard quota enforcement on Free plan (5 allowed, 6th rejected; feature gate enforced)
        mockMvc.perform(post("/api/v1/sdk/usage/authorize-and-consume")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"free-user","metricCode":"ai_requests","quantity":1,"featureCode":"advanced_ai","idempotencyKey":"auth-feat-fail"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FEATURE_NOT_ENTITLED"));

        for (int i = 1; i <= 5; i++) {
            mockMvc.perform(post("/api/v1/sdk/usage/authorize-and-consume")
                            .header("X-API-Key", apiKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"externalCustomerId":"free-user","metricCode":"ai_requests","quantity":1,"featureCode":"basic_ai","idempotencyKey":"free-req-%d"}
                                    """.formatted(i)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.authorized").value(true))
                    .andExpect(jsonPath("$.data.remainingQuota").value(5 - i));
        }

        // Duplicate replay of #5 succeeds idempotently
        mockMvc.perform(post("/api/v1/sdk/usage/authorize-and-consume")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"free-user","metricCode":"ai_requests","quantity":1,"featureCode":"basic_ai","idempotencyKey":"free-req-5"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.duplicate").value(true));

        // 6th request rejected with QUOTA_EXCEEDED
        mockMvc.perform(post("/api/v1/sdk/usage/authorize-and-consume")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"free-user","metricCode":"ai_requests","quantity":1,"featureCode":"basic_ai","idempotencyKey":"free-req-6"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("QUOTA_EXCEEDED"));

        // 4. Atomic Reservation lifecycle on a second Free customer (limit = 5)
        UUID resCustId = createCustomer(devToken, appId, "res-user", "Reservation User");
        mockMvc.perform(post("/api/v1/apps/" + appId + "/customers/" + resCustId + "/subscriptions")
                        .header("Authorization", "Bearer " + devToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"planId":"%s","resetPeriodOnChange":false}
                                """.formatted(freePlanId)))
                .andExpect(status().isCreated());

        // Reserve 3 -> remaining = 2
        MvcResult r1 = mockMvc.perform(post("/api/v1/sdk/usage/reservations")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"res-user","metricCode":"ai_requests","estimatedQuantity":3,"featureCode":"basic_ai","idempotencyKey":"res-1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RESERVED"))
                .andExpect(jsonPath("$.data.remainingQuota").value(2))
                .andReturn();
        UUID res1Id = UUID.fromString(objectMapper.readTree(r1.getResponse().getContentAsString()).get("data").get("reservationId").asText());

        // Commit actual 2 -> remaining becomes 3 (1 refunded from reservation!)
        mockMvc.perform(post("/api/v1/sdk/usage/reservations/" + res1Id + "/commit")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"actualQuantity":2,"commitIdempotencyKey":"commit-res-1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMMITTED"))
                .andExpect(jsonPath("$.data.remainingQuota").value(3));

        // Replay commit idempotently
        mockMvc.perform(post("/api/v1/sdk/usage/reservations/" + res1Id + "/commit")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"actualQuantity":2,"commitIdempotencyKey":"commit-res-1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.duplicate").value(true));

        // Reserve 2, then release -> remaining back to 3
        MvcResult r2 = mockMvc.perform(post("/api/v1/sdk/usage/reservations")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"res-user","metricCode":"ai_requests","estimatedQuantity":2,"idempotencyKey":"res-2"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.remainingQuota").value(1))
                .andReturn();
        UUID res2Id = UUID.fromString(objectMapper.readTree(r2.getResponse().getContentAsString()).get("data").get("reservationId").asText());

        mockMvc.perform(post("/api/v1/sdk/usage/reservations/" + res2Id + "/release")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"releaseIdempotencyKey":"rel-2","reason":"downstream timeout"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RELEASED"));

        // Reserve 2, try to commit actual 4 (exceeds remaining 3) -> 403 QUOTA_EXCEEDED_ON_COMMIT; then expire via sweeper
        MvcResult r3 = mockMvc.perform(post("/api/v1/sdk/usage/reservations")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"res-user","metricCode":"ai_requests","estimatedQuantity":2,"idempotencyKey":"res-3"}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        UUID res3Id = UUID.fromString(objectMapper.readTree(r3.getResponse().getContentAsString()).get("data").get("reservationId").asText());

        mockMvc.perform(post("/api/v1/sdk/usage/reservations/" + res3Id + "/commit")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"actualQuantity":4,"commitIdempotencyKey":"commit-over-3"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("QUOTA_EXCEEDED_ON_COMMIT"));

        // Simulate TTL expiry and run sweeper -> EXPIRED and remaining restored to 3
        jdbcTemplate.update("UPDATE usage_reservations SET expires_at = now() - interval '10 seconds' WHERE id = ?", res3Id);
        int swept = expirationSweeper.sweepExpired();
        assertThat(swept).isGreaterThanOrEqualTo(1);

        mockMvc.perform(get("/api/v1/sdk/entitlements/res-user")
                        .header("X-API-Key", apiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.quotas[0].usedQuantity").value(2))
                .andExpect(jsonPath("$.data.quotas[0].reservedQuantity").value(0))
                .andExpect(jsonPath("$.data.quotas[0].remainingQuota").value(3));

        // 5. Cancel Pro subscription -> blocks further authorize-and-consume
        mockMvc.perform(post("/api/v1/apps/" + appId + "/subscriptions/" + proSubId + "/cancel")
                        .header("Authorization", "Bearer " + devToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));

        mockMvc.perform(post("/api/v1/sdk/usage/authorize-and-consume")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"pro-user","metricCode":"ai_requests","quantity":1,"idempotencyKey":"pro-after-cancel"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("SUBSCRIPTION_INACTIVE"));

        // 6. Composite DB FK check: cannot insert reservation mixing App A with another app's ID
        UUID fakeOtherAppId = UUID.randomUUID();
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO usage_reservations (
                    id, application_id, customer_id, subscription_id, metric_id,
                    period_start, period_end, idempotency_key, reserved_quantity,
                    reserved_amount, status, expires_at
                ) VALUES (?, ?, ?, ?, ?, now(), now() + interval '1 day', 'bad-fk', 1, 0, 'RESERVED', now() + interval '5 minutes')
                """, UUID.randomUUID(), fakeOtherAppId, resCustId, proSubId, metricReqId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private UUID createFreePlan(String token, UUID appId) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/apps/" + appId + "/plans")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "free",
                                  "name": "Free Plan",
                                  "billingMode": "POSTPAID",
                                  "billingInterval": "MONTHLY",
                                  "basePrice": 0,
                                  "features": [
                                    {"featureCode":"basic_ai","featureName":"Basic AI","enabled":true},
                                    {"featureCode":"advanced_ai","featureName":"Advanced AI","enabled":false}
                                  ],
                                  "metricPricings": [
                                    {"metricCode":"ai_requests","pricingModel":"INCLUDED_WITH_OVERAGE","includedQuantity":5,"hardLimit":5,"unitPrice":0}
                                  ]
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("data").get("id").asText());
    }

    private UUID createProPlan(String token, UUID appId) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/apps/" + appId + "/plans")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "pro",
                                  "name": "Pro Plan",
                                  "billingMode": "POSTPAID",
                                  "billingInterval": "MONTHLY",
                                  "basePrice": 499.00,
                                  "features": [
                                    {"featureCode":"basic_ai","featureName":"Basic AI","enabled":true},
                                    {"featureCode":"advanced_ai","featureName":"Advanced AI","enabled":true}
                                  ],
                                  "metricPricings": [
                                    {"metricCode":"ai_requests","pricingModel":"INCLUDED_WITH_OVERAGE","includedQuantity":1000,"unitPrice":1.0},
                                    {
                                      "metricCode":"ai_tokens",
                                      "pricingModel":"GRADUATED",
                                      "tiers": [
                                        {"upToQuantity":10000,"unitPrice":0.01},
                                        {"unitPrice":0.005}
                                      ]
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("data").get("id").asText());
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

    private UUID createCustomer(String token, UUID appId, String extId, String name) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/apps/" + appId + "/customers")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"%s","name":"%s"}
                                """.formatted(extId, name)))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("data").get("id").asText());
    }

    private UUID createMetric(String token, UUID appId, String code, String name, String aggType, String unit) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/apps/" + appId + "/metrics")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"%s","name":"%s","aggregationType":"%s","unitLabel":"%s"}
                                """.formatted(code, name, aggType, unit)))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("data").get("id").asText());
    }
}
