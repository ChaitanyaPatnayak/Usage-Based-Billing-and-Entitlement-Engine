package com.billingengine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase7SecurityHardeningTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @Value("${app.jwt.secret}")
    private String jwtSecret;

    @Test
    void jwtValidationRoleSeparationApiKeyRevocationAndTenantIsolation() throws Exception {
        String sfx = UUID.randomUUID().toString().substring(0, 8);
        String devAToken = registerDev("p7devA-" + sfx + "@example.com");
        String devBToken = registerDev("p7devB-" + sfx + "@example.com");

        UUID appAId = createApp(devAToken, "P7AppA-" + sfx, "p7appa-" + sfx);
        JsonNode keyNode = createApiKeyNode(devAToken, appAId);
        UUID keyId = UUID.fromString(keyNode.get("id").asText());
        String rawKey = keyNode.get("rawKey").asText();

        UUID custId = createCustomer(devAToken, appAId, "ext-" + sfx, "Alice", "alice-" + sfx + "@example.com", "StrongCust123!");
        String custToken = loginCustomer("p7appa-" + sfx, "alice-" + sfx + "@example.com", "StrongCust123!");

        // 1. Expired & tampered JWTs return 401
        SecretKey key = Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8));
        String expiredJwt = Jwts.builder()
                .subject(UUID.randomUUID().toString())
                .claim("principalType", "DEVELOPER")
                .claim("role", "ROLE_DEVELOPER")
                .issuedAt(Date.from(Instant.now().minusSeconds(120)))
                .expiration(Date.from(Instant.now().minusSeconds(30)))
                .signWith(key)
                .compact();
        mockMvc.perform(get("/api/v1/apps").header("Authorization", "Bearer " + expiredJwt))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/apps").header("Authorization", "Bearer " + devAToken + "tampered"))
                .andExpect(status().isUnauthorized());

        // 2. Forged JWT with mismatched role vs principalType returns 401
        String mismatchedRoleJwt = Jwts.builder()
                .subject(custId.toString())
                .claim("principalType", "CUSTOMER")
                .claim("role", "ROLE_DEVELOPER")
                .claim("appId", appAId.toString())
                .issuedAt(Date.from(Instant.now()))
                .expiration(Date.from(Instant.now().plusSeconds(300)))
                .signWith(key)
                .compact();
        mockMvc.perform(get("/api/v1/apps").header("Authorization", "Bearer " + mismatchedRoleJwt))
                .andExpect(status().isUnauthorized());

        // 3. Role separation: Developer vs Customer vs SDK Key
        mockMvc.perform(get("/api/v1/apps").header("Authorization", "Bearer " + custToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        mockMvc.perform(get("/api/v1/customer-portal/me").header("Authorization", "Bearer " + devAToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        mockMvc.perform(get("/api/v1/sdk/customers/ext-" + sfx).header("Authorization", "Bearer " + devAToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/sdk/customers/ext-" + sfx).header("Authorization", "Bearer " + custToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/apps").header("X-API-Key", rawKey))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/customer-portal/me").header("X-API-Key", rawKey))
                .andExpect(status().isForbidden());

        // 4. Cross-tenant developer isolation: Dev B cannot read App A or its resources
        mockMvc.perform(get("/api/v1/apps/" + appAId).header("Authorization", "Bearer " + devBToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/apps/" + appAId + "/customers").header("Authorization", "Bearer " + devBToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/apps/" + appAId + "/analytics/overview").header("Authorization", "Bearer " + devBToken))
                .andExpect(status().isNotFound());

        // 5. SDK duplicate-email collision across different externalCustomerId returns 409 CUSTOMER_EMAIL_EXISTS
        mockMvc.perform(post("/api/v1/sdk/customers")
                        .header("X-API-Key", rawKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"ext-other-%s","name":"Bob","email":"ALICE-%s@example.com"}
                                """.formatted(sfx, sfx)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CUSTOMER_EMAIL_EXISTS"));

        // 6. API Key revocation blocks subsequent SDK calls immediately (401)
        mockMvc.perform(get("/api/v1/sdk/customers/ext-" + sfx).header("X-API-Key", rawKey))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/v1/apps/" + appAId + "/api-keys/" + keyId)
                        .header("Authorization", "Bearer " + devAToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/sdk/customers/ext-" + sfx).header("X-API-Key", rawKey))
                .andExpect(status().isUnauthorized());

        // 7. Malformed JSON, invalid UUID path param, unsupported method, and negative pagination bounds
        mockMvc.perform(post("/api/v1/apps")
                        .header("Authorization", "Bearer " + devAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{broken-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));

        mockMvc.perform(get("/api/v1/apps/not-a-uuid").header("Authorization", "Bearer " + devAToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));

        mockMvc.perform(patch("/api/v1/apps").header("Authorization", "Bearer " + devAToken))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.error.code").value("METHOD_NOT_ALLOWED"));

        mockMvc.perform(get("/api/v1/apps/" + appAId + "/audit-logs?page=-5&size=10")
                        .header("Authorization", "Bearer " + devAToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/apps/" + appAId + "/usage/events?page=-2&size=10")
                        .header("Authorization", "Bearer " + devAToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/apps/" + appAId + "/customers/" + custId + "/wallet?page=-3&size=10")
                        .header("Authorization", "Bearer " + devAToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/apps/" + appAId + "/nonexistent-route")
                        .header("Authorization", "Bearer " + devAToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));

        // 8. Webhook invalid signature returns 401
        mockMvc.perform(post("/api/v1/webhooks/payments/razorpay")
                        .header("X-Razorpay-Signature", "invalid-hmac-signature")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"event":"payment.captured"}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_WEBHOOK_SIGNATURE"));
    }

    private String registerDev(String email) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/auth/developers/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"StrongPass123!","fullName":"P7 Dev"}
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

    private JsonNode createApiKeyNode(String token, UUID appId) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/apps/" + appId + "/api-keys")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"p7-sdk-key"}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("data");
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
}
