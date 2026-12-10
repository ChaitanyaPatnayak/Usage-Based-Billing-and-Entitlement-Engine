package com.billingengine;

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
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase2IntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void metricsAggregationsIdempotencyLateEventsAndCompositeFkIsolation() throws Exception {
        String sfx = UUID.randomUUID().toString().substring(0, 8);
        String devAToken = registerDev("p2a-" + sfx + "@example.com");
        String devBToken = registerDev("p2b-" + sfx + "@example.com");

        UUID appAId = createApp(devAToken, "AppA-" + sfx, "appa-" + sfx, "ROLL_TO_CURRENT_PERIOD", 45);
        UUID appBId = createApp(devBToken, "AppB-" + sfx, "appb-" + sfx, "REJECT_AFTER_FINALIZATION", 15);

        String appAKey = createApiKey(devAToken, appAId);
        String appBKey = createApiKey(devBToken, appBId);

        UUID custAId = createCustomer(devAToken, appAId, "cust-a-1", "Customer A1");
        UUID custBId = createCustomer(devBToken, appBId, "cust-b-1", "Customer B1");

        // 1. Define SUM, COUNT, MAX metrics in App A; SUM metric in App B
        UUID metricSumA = createMetric(devAToken, appAId, "ai_tokens", "AI Tokens", "SUM", "tokens");
        createMetric(devAToken, appAId, "daily_sessions", "Daily Sessions", "COUNT", "sessions");
        createMetric(devAToken, appAId, "storage_gb", "Storage Peak", "MAX", "GB");
        UUID metricB = createMetric(devBToken, appBId, "api_calls", "API Calls", "SUM", "calls");

        // Duplicate metric code rejected
        mockMvc.perform(post("/api/v1/apps/" + appAId + "/metrics")
                        .header("Authorization", "Bearer " + devAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"ai_tokens","name":"Dup","aggregationType":"SUM","unitLabel":"tokens"}
                                """))
                .andExpect(status().isConflict());

        // Cross-tenant isolation: App A key cannot ingest into App B's metric or customer
        mockMvc.perform(post("/api/v1/sdk/usage/events")
                        .header("X-API-Key", appAKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"cust-b-1","metricCode":"ai_tokens","quantity":1,"idempotencyKey":"cross-1"}
                                """))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/sdk/usage/events")
                        .header("X-API-Key", appAKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"cust-a-1","metricCode":"api_calls","quantity":1,"idempotencyKey":"cross-2"}
                                """))
                .andExpect(status().isNotFound());

        // 2. Fractional SUM aggregation & duplicate/conflicting idempotency
        mockMvc.perform(post("/api/v1/sdk/usage/events")
                        .header("X-API-Key", appAKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"cust-a-1","metricCode":"ai_tokens","quantity":12.3456,"idempotencyKey":"evt-sum-1"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.duplicate").value(false))
                .andExpect(jsonPath("$.data.attributionStatus").value("ON_TIME"));

        // Exact duplicate replay -> 200 OK, duplicate = true
        mockMvc.perform(post("/api/v1/sdk/usage/events")
                        .header("X-API-Key", appAKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"cust-a-1","metricCode":"ai_tokens","quantity":12.3456,"idempotencyKey":"evt-sum-1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.duplicate").value(true));

        // Conflicting payload with same idempotencyKey -> 409 IDEMPOTENCY_CONFLICT
        mockMvc.perform(post("/api/v1/sdk/usage/events")
                        .header("X-API-Key", appAKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"cust-a-1","metricCode":"ai_tokens","quantity":99.0,"idempotencyKey":"evt-sum-1"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("IDEMPOTENCY_CONFLICT"));

        mockMvc.perform(post("/api/v1/sdk/usage/events")
                        .header("X-API-Key", appAKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"cust-a-1","metricCode":"ai_tokens","quantity":0.6544,"idempotencyKey":"evt-sum-2"}
                                """))
                .andExpect(status().isCreated());

        // COUNT & MAX metrics
        ingest(appAKey, "cust-a-1", "daily_sessions", "5.0", "cnt-1", null);
        ingest(appAKey, "cust-a-1", "daily_sessions", "3.0", "cnt-2", null);

        ingest(appAKey, "cust-a-1", "storage_gb", "10.5", "max-1", null);
        ingest(appAKey, "cust-a-1", "storage_gb", "7.2", "max-2", null);
        ingest(appAKey, "cust-a-1", "storage_gb", "18.75", "max-3", null);

        MvcResult aggRes = mockMvc.perform(get("/api/v1/sdk/usage/customers/cust-a-1")
                        .header("X-API-Key", appAKey))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode aggs = objectMapper.readTree(aggRes.getResponse().getContentAsString()).get("data");
        assertThat(findTotal(aggs, "ai_tokens")).isEqualByComparingTo(new BigDecimal("13.0000"));
        assertThat(findTotal(aggs, "daily_sessions")).isEqualByComparingTo(new BigDecimal("2.0000"));
        assertThat(findTotal(aggs, "storage_gb")).isEqualByComparingTo(new BigDecimal("18.7500"));

        // 3. Delayed & out-of-order attribution
        Instant lastMonthInstant = Instant.now().atZone(ZoneOffset.UTC)
                .withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS).minusDays(5).toInstant();
        Instant lastMonthStart = lastMonthInstant.atZone(ZoneOffset.UTC)
                .withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS).toInstant();

        // Past period is OPEN -> DELAYED_OPEN_PERIOD
        mockMvc.perform(post("/api/v1/sdk/usage/events")
                        .header("X-API-Key", appAKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"cust-a-1","metricCode":"ai_tokens","quantity":4.0,"idempotencyKey":"late-open-1","occurredAt":"%s"}
                                """.formatted(lastMonthInstant.toString())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.attributionStatus").value("DELAYED_OPEN_PERIOD"))
                .andExpect(jsonPath("$.data.attributedPeriodStart").value(lastMonthStart.toString()));

        // Finalize last month for cust-a-1
        mockMvc.perform(post("/api/v1/apps/" + appAId + "/usage/periods/finalize")
                        .header("Authorization", "Bearer " + devAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"cust-a-1","periodStart":"%s"}
                                """.formatted(lastMonthStart.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FINALIZED"));

        // Subsequent late event for finalized month under ROLL_TO_CURRENT_PERIOD -> LATE_ROLLED_OVER into current month
        mockMvc.perform(post("/api/v1/sdk/usage/events")
                        .header("X-API-Key", appAKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"cust-a-1","metricCode":"ai_tokens","quantity":2.0,"idempotencyKey":"late-roll-1","occurredAt":"%s"}
                                """.formatted(lastMonthInstant.toString())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.attributionStatus").value("LATE_ROLLED_OVER"));

        // Verify current month ai_tokens increased to 15.0000 while finalized past month stayed 4.0000
        MvcResult devAggRes = mockMvc.perform(get("/api/v1/apps/" + appAId + "/usage/aggregates?customerId=" + custAId)
                        .header("Authorization", "Bearer " + devAToken))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode devAggs = objectMapper.readTree(devAggRes.getResponse().getContentAsString()).get("data");
        assertThat(findTotalForPeriod(devAggs, "ai_tokens", lastMonthStart)).isEqualByComparingTo(new BigDecimal("4.0000"));
        assertThat(findTotal(devAggs, "ai_tokens")).isEqualByComparingTo(new BigDecimal("15.0000"));

        // 4. App B: REJECT_AFTER_FINALIZATION & lateEventMaxDays enforcement
        mockMvc.perform(post("/api/v1/apps/" + appBId + "/usage/periods/finalize")
                        .header("Authorization", "Bearer " + devBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"cust-b-1","periodStart":"%s"}
                                """.formatted(lastMonthStart.toString())))
                .andExpect(status().isOk());

        Instant recentLastMonth = ZonedDateTime.now(ZoneOffset.UTC).withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS).minusDays(2).toInstant();
        mockMvc.perform(post("/api/v1/sdk/usage/events")
                        .header("X-API-Key", appBKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"cust-b-1","metricCode":"api_calls","quantity":1,"idempotencyKey":"b-rej-1","occurredAt":"%s"}
                                """.formatted(recentLastMonth.toString())))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("BILLING_PERIOD_FINALIZED"));

        Instant tooOld = Instant.now().minus(60, ChronoUnit.DAYS);
        mockMvc.perform(post("/api/v1/sdk/usage/events")
                        .header("X-API-Key", appBKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"cust-b-1","metricCode":"api_calls","quantity":1,"idempotencyKey":"b-old-1","occurredAt":"%s"}
                                """.formatted(tooOld.toString())))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("LATE_EVENT_EXPIRED"));

        // Future event rejected
        mockMvc.perform(post("/api/v1/sdk/usage/events")
                        .header("X-API-Key", appBKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"cust-b-1","metricCode":"api_calls","quantity":1,"idempotencyKey":"b-fut-1","occurredAt":"%s"}
                                """.formatted(Instant.now().plus(2, ChronoUnit.HOURS).toString())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("FUTURE_EVENT_REJECTED"));

        // 5. DB-level composite FK isolation: mixing App A's customer with App B's metric fails at PostgreSQL level
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO usage_events (
                    id, application_id, customer_id, metric_id, idempotency_key,
                    quantity, occurred_at, received_at, attributed_period_start, attributed_period_end,
                    attribution_status, auth_status
                ) VALUES (?, ?, ?, ?, ?, 1.0, now(), now(), now(), now() + interval '1 day', 'ON_TIME', 'RECORDED')
                """, UUID.randomUUID(), appAId, custAId, metricB, "cross-db-fk-" + sfx))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private BigDecimal findTotal(JsonNode aggs, String metricCode) {
        for (JsonNode n : aggs) {
            if (metricCode.equals(n.get("metricCode").asText())) {
                return new BigDecimal(n.get("totalQuantity").asText());
            }
        }
        throw new AssertionError("Missing aggregate for " + metricCode);
    }

    private BigDecimal findTotalForPeriod(JsonNode aggs, String metricCode, Instant periodStart) {
        for (JsonNode n : aggs) {
            if (metricCode.equals(n.get("metricCode").asText())
                    && Instant.parse(n.get("periodStart").asText()).equals(periodStart)) {
                return new BigDecimal(n.get("totalQuantity").asText());
            }
        }
        throw new AssertionError("Missing aggregate for " + metricCode + " at " + periodStart);
    }

    private void ingest(String apiKey, String custExtId, String metricCode, String qty, String idempKey, Instant occurredAt) throws Exception {
        String body = occurredAt == null
                ? """
                  {"externalCustomerId":"%s","metricCode":"%s","quantity":%s,"idempotencyKey":"%s"}
                  """.formatted(custExtId, metricCode, qty, idempKey)
                : """
                  {"externalCustomerId":"%s","metricCode":"%s","quantity":%s,"idempotencyKey":"%s","occurredAt":"%s"}
                  """.formatted(custExtId, metricCode, qty, idempKey, occurredAt.toString());
        mockMvc.perform(post("/api/v1/sdk/usage/events")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());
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

    private UUID createApp(String token, String name, String slug, String policy, int maxDays) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/apps")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"%s","slug":"%s","currency":"INR","lateEventPolicy":"%s","lateEventMaxDays":%d}
                                """.formatted(name, slug, policy, maxDays)))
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
