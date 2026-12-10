package com.billingengine;

import com.billingengine.application.repository.ApiKeyRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase1IntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ApiKeyRepository apiKeyRepository;

    @Test
    void endToEndPhase1AuthApplicationsApiKeysCustomersIsolationAndAuditLogs() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String dev1Email = "dev1-" + suffix + "@example.com";
        String dev2Email = "dev2-" + suffix + "@example.com";

        // 1. Register & login Developer 1 and Developer 2
        String dev1Token = registerDeveloper(dev1Email, "StrongPass123!", "Dev One");
        String dev2Token = registerDeveloper(dev2Email, "StrongPass123!", "Dev Two");

        // Duplicate developer registration must fail with 409
        mockMvc.perform(post("/api/v1/auth/developers/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"StrongPass123!","fullName":"Dup"}
                                """.formatted(dev1Email)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("DEVELOPER_EXISTS"));

        // 2. Developer 1 creates AIConnect app; Developer 2 creates DevAPI app
        String app1Slug = "aiconnect-" + suffix;
        String app2Slug = "devapi-" + suffix;
        UUID app1Id = createApplication(dev1Token, "AIConnect", app1Slug);
        UUID app2Id = createApplication(dev2Token, "DevAPI", app2Slug);

        // 3. Cross-tenant developer isolation: Dev 2 cannot access Dev 1's app or create keys/customers on it
        mockMvc.perform(get("/api/v1/apps/" + app1Id)
                        .header("Authorization", "Bearer " + dev2Token))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/apps/" + app1Id + "/api-keys")
                        .header("Authorization", "Bearer " + dev2Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"stolen-key"}
                                """))
                .andExpect(status().isNotFound());

        // 4. Developer 1 creates an API key for AIConnect (rawKey returned once; DB stores only SHA-256 hash)
        MvcResult keyRes = mockMvc.perform(post("/api/v1/apps/" + app1Id + "/api-keys")
                        .header("Authorization", "Bearer " + dev1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"aiconnect-backend-key"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.rawKey").isNotEmpty())
                .andReturn();

        JsonNode keyJson = objectMapper.readTree(keyRes.getResponse().getContentAsString()).get("data");
        UUID key1Id = UUID.fromString(keyJson.get("id").asText());
        String rawKey1 = keyJson.get("rawKey").asText();

        var storedKey = apiKeyRepository.findById(key1Id).orElseThrow();
        assertThat(storedKey.getKeyHash()).isNotEqualTo(rawKey1).hasSize(64);

        // 5. Developer 2 creates customer in DevAPI; Dev 1 creates customer in AIConnect
        mockMvc.perform(post("/api/v1/apps/" + app2Id + "/customers")
                        .header("Authorization", "Bearer " + dev2Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"cust-shared-id","name":"DevAPI User","email":"user@devapi.io"}
                                """))
                .andExpect(status().isCreated());

        // 6. SDK API Key for App 1 upserts customer in App 1 and CANNOT see App 2's customer
        mockMvc.perform(get("/api/v1/sdk/customers/cust-shared-id")
                        .header("X-API-Key", rawKey1))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/sdk/customers")
                        .header("X-API-Key", rawKey1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"externalCustomerId":"cust-ai-1","name":"Alice AI","email":"alice@aiconnect.io","portalPassword":"CustomerPass123!"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.applicationId").value(app1Id.toString()))
                .andExpect(jsonPath("$.data.externalCustomerId").value("cust-ai-1"));

        // API key cannot access developer endpoints (403)
        mockMvc.perform(get("/api/v1/apps")
                        .header("X-API-Key", rawKey1))
                .andExpect(status().isForbidden());

        // 7. Customer portal login & RBAC isolation
        MvcResult custLoginRes = mockMvc.perform(post("/api/v1/auth/customers/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"applicationSlug":"%s","email":"alice@aiconnect.io","password":"CustomerPass123!"}
                                """.formatted(app1Slug)))
                .andExpect(status().isOk())
                .andReturn();
        String custToken = objectMapper.readTree(custLoginRes.getResponse().getContentAsString())
                .get("data").get("accessToken").asText();

        mockMvc.perform(get("/api/v1/customer-portal/me")
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.externalCustomerId").value("cust-ai-1"));

        mockMvc.perform(get("/api/v1/apps")
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isForbidden());

        // 8. Revoking API key immediately blocks subsequent SDK calls
        mockMvc.perform(delete("/api/v1/apps/" + app1Id + "/api-keys/" + key1Id)
                        .header("Authorization", "Bearer " + dev1Token))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/sdk/customers/cust-ai-1")
                        .header("X-API-Key", rawKey1))
                .andExpect(status().isUnauthorized());

        // 9. Audit logs captured for AIConnect
        mockMvc.perform(get("/api/v1/apps/" + app1Id + "/audit-logs")
                        .header("Authorization", "Bearer " + dev1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(4));
    }

    private String registerDeveloper(String email, String password, String fullName) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/auth/developers/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"%s","fullName":"%s"}
                                """.formatted(email, password, fullName)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString())
                .get("data").get("accessToken").asText();
    }

    private UUID createApplication(String token, String name, String slug) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/apps")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"%s","slug":"%s","currency":"INR"}
                                """.formatted(name, slug)))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString())
                .get("data").get("id").asText());
    }
}
