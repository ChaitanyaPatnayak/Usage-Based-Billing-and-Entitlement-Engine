package com.billingengine;

import com.billingengine.common.exception.BillingException;
import com.billingengine.payment.gateway.LocalTestGatewayClient;
import com.billingengine.payment.gateway.RazorpayGatewayClient;
import com.billingengine.payment.gateway.RoutingPaymentGatewayClient;
import com.billingengine.payment.service.PaymentCheckoutService;
import com.billingengine.payment.service.PaymentSimulatorService;
import com.billingengine.payment.service.WebhookService;
import com.billingengine.payment.repository.PaymentRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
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
class Phase6PortalAndAnalyticsIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private LocalTestGatewayClient localGateway;
    @Autowired private RazorpayGatewayClient razorpayGateway;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private PaymentCheckoutService checkoutService;
    @Autowired private WebhookService webhookService;

    @Test
    void customerPortalEndpointsEstimatedChargesAnalyticsOverviewAndSimulatorSecurity() throws Exception {
        String sfx = UUID.randomUUID().toString().substring(0, 8);
        String slug = "p6app-" + sfx;
        String devToken = registerDev("p6dev-" + sfx + "@example.com");
        String otherDevToken = registerDev("p6otherdev-" + sfx + "@example.com");
        UUID appId = createApp(devToken, "P6App-" + sfx, slug);
        String apiKey = createApiKey(devToken, appId);

        // Define metric supporting fractional usage
        createMetric(devToken, appId, "ai_units");

        // Postpaid graduated plan: base ₹100.00, first 2.0000 units @ ₹10.00, remaining @ ₹25.00, hard limit 10
        MvcResult postpaidRes = mockMvc.perform(post("/api/v1/apps/" + appId + "/plans")
                        .header("Authorization", "Bearer " + devToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "grad-pro",
                                  "name": "Graduated Pro",
                                  "billingMode": "POSTPAID",
                                  "billingInterval": "MONTHLY",
                                  "basePrice": 100.00,
                                  "features": [
                                    {"featureCode":"basic_ai","featureName":"Basic AI","enabled":true},
                                    {"featureCode":"advanced_ai","featureName":"Advanced AI","enabled":false}
                                  ],
                                  "metricPricings": [
                                    {
                                      "metricCode": "ai_units",
                                      "pricingModel": "GRADUATED",
                                      "unitPrice": 0,
                                      "includedQuantity": 0,
                                      "hardLimit": 10.0000,
                                      "tiers": [
                                        {"upToQuantity": 2.0000, "unitPrice": 10.00},
                                        {"upToQuantity": null, "unitPrice": 25.00}
                                      ]
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID postpaidPlanId = UUID.fromString(objectMapper.readTree(postpaidRes.getResponse().getContentAsString()).get("data").get("id").asText());

        // Prepaid plan: base ₹50.00, ₹2.00 per unit
        MvcResult prepaidRes = mockMvc.perform(post("/api/v1/apps/" + appId + "/plans")
                        .header("Authorization", "Bearer " + devToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "prepaid-ai",
                                  "name": "Prepaid AI",
                                  "billingMode": "PREPAID",
                                  "billingInterval": "MONTHLY",
                                  "basePrice": 50.00,
                                  "features": [
                                    {"featureCode":"basic_ai","featureName":"Basic AI","enabled":true},
                                    {"featureCode":"advanced_ai","featureName":"Advanced AI","enabled":true}
                                  ],
                                  "metricPricings": [
                                    {"metricCode": "ai_units", "pricingModel": "PER_UNIT", "unitPrice": 2.00}
                                  ]
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID prepaidPlanId = UUID.fromString(objectMapper.readTree(prepaidRes.getResponse().getContentAsString()).get("data").get("id").asText());

        UUID c1Id = createCustomer(devToken, appId, "ext-c1", "Customer One", "c1-" + sfx + "@example.com", "Pass1234!");
        UUID c2Id = createCustomer(devToken, appId, "ext-c2", "Customer Two", "c2-" + sfx + "@example.com", "Pass1234!");
        assignPlan(devToken, appId, c1Id, postpaidPlanId);
        assignPlan(devToken, appId, c2Id, prepaidPlanId);

        String c1Token = loginCustomer(slug, "c1-" + sfx + "@example.com", "Pass1234!");
        String c2Token = loginCustomer(slug, "c2-" + sfx + "@example.com", "Pass1234!");

        // Authorize fractional usage (2.5 units) for postpaid customer c1:
        // Tier 1: 2.0 * 10 = 20.00; Tier 2: 0.5 * 25 = 12.50 -> usage = 32.50 + base 100.00 = 132.50
        mockMvc.perform(post("/api/v1/sdk/usage/authorize-and-consume")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"ext-c1","metricCode":"ai_units","quantity":2.5,"featureCode":"basic_ai","idempotencyKey":"p6-u1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.authorized").value(true));

        // Grant prepaid credits & consume 5 units (₹10.00) for c2
        mockMvc.perform(post("/api/v1/apps/" + appId + "/customers/" + c2Id + "/wallet/credits")
                        .header("Authorization", "Bearer " + devToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"amount":50.00,"txType":"CREDIT_GRANT","idempotencyKey":"p6-grant-c2"}
                                """))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/sdk/usage/authorize-and-consume")
                        .header("X-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"ext-c2","metricCode":"ai_units","quantity":5,"featureCode":"advanced_ai","idempotencyKey":"p6-u2"}
                                """))
                .andExpect(status().isOk());

        // 1. Customer Portal: Subscription, Entitlements, Usage, Usage Events, and Read-Only Estimated Charges
        mockMvc.perform(get("/api/v1/customer-portal/me/subscription")
                        .header("Authorization", "Bearer " + c1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.activeSubscription.subscription.planCode").value("grad-pro"))
                .andExpect(jsonPath("$.data.subscriptions.length()").value(1));

        mockMvc.perform(get("/api/v1/customer-portal/me/entitlements")
                        .header("Authorization", "Bearer " + c1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasActiveSubscription").value(true))
                .andExpect(jsonPath("$.data.features.basic_ai").value(true))
                .andExpect(jsonPath("$.data.features.advanced_ai").value(false))
                .andExpect(jsonPath("$.data.quotas[0].remainingQuota").value(7.5));

        mockMvc.perform(get("/api/v1/customer-portal/me/usage")
                        .header("Authorization", "Bearer " + c1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].totalQuantity").value(2.5));

        mockMvc.perform(get("/api/v1/customer-portal/me/usage/events")
                        .header("Authorization", "Bearer " + c1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].metricCode").value("ai_units"));

        Integer invoicesBefore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM invoices WHERE application_id = ?", Integer.class, appId);

        MvcResult c1EstPortal = mockMvc.perform(get("/api/v1/customer-portal/me/estimated-charges")
                        .header("Authorization", "Bearer " + c1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasActiveSubscription").value(true))
                .andExpect(jsonPath("$.data.subtotal").value(132.5))
                .andExpect(jsonPath("$.data.prepaidApplied").value(0.0))
                .andExpect(jsonPath("$.data.estimatedTotalDue").value(132.5))
                .andReturn();

        MvcResult c1EstDev = mockMvc.perform(get("/api/v1/apps/" + appId + "/customers/" + c1Id + "/estimated-charges")
                        .header("Authorization", "Bearer " + devToken))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(objectMapper.readTree(c1EstDev.getResponse().getContentAsString()).get("data").get("estimatedTotalDue").decimalValue())
                .isEqualByComparingTo(new BigDecimal("132.50"));
        assertThat(objectMapper.readTree(c1EstPortal.getResponse().getContentAsString()).get("data").get("estimatedTotalDue").decimalValue())
                .isEqualByComparingTo(new BigDecimal("132.50"));

        // Verify Prepaid customer estimate marks usage as prepaidApplied and does not double-bill
        mockMvc.perform(get("/api/v1/customer-portal/me/estimated-charges")
                        .header("Authorization", "Bearer " + c2Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.billingMode").value("PREPAID"))
                .andExpect(jsonPath("$.data.subtotal").value(60.0))
                .andExpect(jsonPath("$.data.prepaidApplied").value(10.0))
                .andExpect(jsonPath("$.data.estimatedTotalDue").value(50.0));

        // Verify estimated-charges calls performed zero writes to invoices
        Integer invoicesAfter = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM invoices WHERE application_id = ?", Integer.class, appId);
        assertThat(invoicesAfter).isEqualTo(invoicesBefore);

        // 2. Role & cross-tenant isolation
        mockMvc.perform(get("/api/v1/apps/" + appId + "/analytics/overview")
                        .header("Authorization", "Bearer " + c1Token))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/apps/" + appId + "/subscriptions")
                        .header("Authorization", "Bearer " + c1Token))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/customer-portal/me/usage")
                        .header("Authorization", "Bearer " + devToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/apps/" + appId + "/analytics/overview")
                        .header("Authorization", "Bearer " + otherDevToken))
                .andExpect(status().isNotFound());

        // 3. Finalize invoice + Simulator FAILED -> SUCCESS through real webhook & checkout verification
        MvcResult invRes = mockMvc.perform(post("/api/v1/apps/" + appId + "/customers/" + c1Id + "/invoices/generate")
                        .header("Authorization", "Bearer " + devToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"finalize":true}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.totalDue").value(132.5))
                .andReturn();
        String invoiceId = objectMapper.readTree(invRes.getResponse().getContentAsString()).get("data").get("id").asText();

        mockMvc.perform(get("/api/v1/customer-portal/me/payments/mode")
                        .header("Authorization", "Bearer " + c1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.simulatorMode").value(true));

        MvcResult checkoutRes = mockMvc.perform(post("/api/v1/customer-portal/me/payments/checkout")
                        .header("Authorization", "Bearer " + c1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"purpose":"INVOICE_SETTLEMENT","invoiceId":"%s","idempotencyKey":"p6-inv-pay"}
                                """.formatted(invoiceId)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID paymentId = UUID.fromString(objectMapper.readTree(checkoutRes.getResponse().getContentAsString()).get("data").get("id").asText());

        // Cross-customer simulator access rejected
        mockMvc.perform(post("/api/v1/customer-portal/me/payments/" + paymentId + "/simulate")
                        .header("Authorization", "Bearer " + c2Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"SUCCESS"}
                                """))
                .andExpect(status().isForbidden());

        // Simulate FAILED then retry SUCCESS cleanly
        mockMvc.perform(post("/api/v1/customer-portal/me/payments/" + paymentId + "/simulate")
                        .header("Authorization", "Bearer " + c1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"FAILED"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ATTEMPTED"))
                .andExpect(jsonPath("$.data.attempts[0].status").value("FAILED"));

        mockMvc.perform(post("/api/v1/customer-portal/me/payments/" + paymentId + "/simulate")
                        .header("Authorization", "Bearer " + c1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"SUCCESS"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"));

        // 4. Developer Analytics Overview & Subscriptions list reflect live PostgreSQL records
        mockMvc.perform(get("/api/v1/apps/" + appId + "/subscriptions")
                        .header("Authorization", "Bearer " + devToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2));

        MvcResult overviewRes = mockMvc.perform(get("/api/v1/apps/" + appId + "/analytics/overview?days=14")
                        .header("Authorization", "Bearer " + devToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCustomers").value(2))
                .andExpect(jsonPath("$.data.activeSubscriptions").value(2))
                .andExpect(jsonPath("$.data.paidInvoices").value(1))
                .andExpect(jsonPath("$.data.succeededPayments").value(1))
                .andExpect(jsonPath("$.data.totalUsageEvents").value(2))
                .andExpect(jsonPath("$.data.simulatorMode").value(true))
                .andReturn();
        JsonNode overview = objectMapper.readTree(overviewRes.getResponse().getContentAsString()).get("data");
        assertThat(overview.get("totalCollectedAmount").decimalValue()).isEqualByComparingTo(new BigDecimal("132.50"));
        assertThat(overview.get("totalUsageQuantity").decimalValue()).isEqualByComparingTo(new BigDecimal("7.5"));
        assertThat(overview.get("dailyUsage").size()).isGreaterThanOrEqualTo(1);
        assertThat(overview.get("metricBreakdown").size()).isEqualTo(1);

        // 5. Verify simulator is strictly rejected when gateway mode = live
        RoutingPaymentGatewayClient liveRouting = new RoutingPaymentGatewayClient("live", localGateway, razorpayGateway);
        PaymentSimulatorService liveSim = new PaymentSimulatorService(
                liveRouting, localGateway, paymentRepository, checkoutService, webhookService, objectMapper
        );
        assertThat(liveSim.isSimulatorMode()).isFalse();
        assertThatThrownBy(() -> liveSim.simulateOutcome(appId, c1Id, paymentId, "SUCCESS", "CUSTOMER", c1Id.toString()))
                .isInstanceOf(BillingException.class)
                .satisfies(ex -> {
                    BillingException be = (BillingException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getCode()).isEqualTo("SIMULATOR_DISABLED");
                });
    }

    private String registerDev(String email) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/auth/developers/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"StrongPass123!","fullName":"P6 Dev"}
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
                                {"name":"p6-sdk-key"}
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
                                {"code":"%s","name":"AI Units","aggregationType":"SUM","unitLabel":"unit"}
                                """.formatted(code)))
                .andExpect(status().isCreated());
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
