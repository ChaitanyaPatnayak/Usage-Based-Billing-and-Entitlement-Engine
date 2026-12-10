package com.billingengine.application.service;

import com.billingengine.application.dto.ApplicationDtos.*;
import com.billingengine.application.entity.ApiKey;
import com.billingengine.application.entity.Application;
import com.billingengine.application.repository.ApiKeyRepository;
import com.billingengine.application.repository.ApplicationRepository;
import com.billingengine.audit.service.AuditService;
import com.billingengine.auth.security.ApiKeyHasher;
import com.billingengine.common.exception.BillingException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class ApplicationService {

    private final ApplicationRepository applicationRepository;
    private final ApiKeyRepository apiKeyRepository;
    private final AuditService auditService;

    public ApplicationService(ApplicationRepository applicationRepository,
                              ApiKeyRepository apiKeyRepository,
                              AuditService auditService) {
        this.applicationRepository = applicationRepository;
        this.apiKeyRepository = apiKeyRepository;
        this.auditService = auditService;
    }

    @Transactional
    public ApplicationResponse createApplication(UUID developerId, CreateApplicationRequest req) {
        String slug = req.slug().trim().toLowerCase();
        if (applicationRepository.existsBySlugIgnoreCase(slug)) {
            throw BillingException.conflict("SLUG_TAKEN", "An application with slug '" + slug + "' already exists");
        }

        String currency = req.currency() != null ? req.currency() : "INR";
        String latePolicy = req.lateEventPolicy() != null ? req.lateEventPolicy() : "ROLL_TO_CURRENT_PERIOD";
        int lateMaxDays = req.lateEventMaxDays() != null ? req.lateEventMaxDays() : 30;

        Application app = new Application(
                UUID.randomUUID(),
                developerId,
                req.name().trim(),
                slug,
                currency,
                latePolicy,
                lateMaxDays,
                "ACTIVE",
                Instant.now()
        );
        applicationRepository.save(app);

        auditService.record(
                app.getId(),
                "DEVELOPER",
                developerId.toString(),
                "APPLICATION_CREATED",
                "APPLICATION",
                app.getId().toString(),
                Map.of("slug", app.getSlug(), "currency", app.getCurrency())
        );

        return toResponse(app);
    }

    @Transactional(readOnly = true)
    public List<ApplicationResponse> listApplications(UUID developerId) {
        return applicationRepository.findByDeveloperIdOrderByCreatedAtDesc(developerId)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public Application getOwnedApplication(UUID developerId, UUID appId) {
        return applicationRepository.findByIdAndDeveloperId(appId, developerId)
                .orElseThrow(() -> BillingException.notFound("APPLICATION_NOT_FOUND", "Application not found"));
    }

    @Transactional(readOnly = true)
    public ApplicationResponse getApplication(UUID developerId, UUID appId) {
        return toResponse(getOwnedApplication(developerId, appId));
    }

    @Transactional
    public ApplicationResponse updateApplication(UUID developerId, UUID appId, UpdateApplicationRequest req) {
        Application app = getOwnedApplication(developerId, appId);
        app.updateSettings(req.name().trim(), req.lateEventPolicy(), req.lateEventMaxDays());
        applicationRepository.save(app);

        auditService.record(
                app.getId(),
                "DEVELOPER",
                developerId.toString(),
                "APPLICATION_UPDATED",
                "APPLICATION",
                app.getId().toString(),
                Map.of("lateEventPolicy", req.lateEventPolicy(), "lateEventMaxDays", req.lateEventMaxDays())
        );

        return toResponse(app);
    }

    @Transactional
    public CreatedApiKeyResponse createApiKey(UUID developerId, UUID appId, CreateApiKeyRequest req) {
        Application app = getOwnedApplication(developerId, appId);
        ApiKeyHasher.GeneratedKey generated = ApiKeyHasher.generate();
        String scopes = (req.scopes() != null && !req.scopes().isBlank()) ? req.scopes().trim() : "SDK_READ,SDK_WRITE";

        ApiKey apiKey = new ApiKey(
                UUID.randomUUID(),
                app.getId(),
                req.name().trim(),
                generated.prefix(),
                generated.keyHash(),
                scopes,
                Instant.now()
        );
        apiKeyRepository.save(apiKey);

        auditService.record(
                app.getId(),
                "DEVELOPER",
                developerId.toString(),
                "API_KEY_CREATED",
                "API_KEY",
                apiKey.getId().toString(),
                Map.of("name", apiKey.getName(), "keyPrefix", apiKey.getKeyPrefix())
        );

        return new CreatedApiKeyResponse(
                apiKey.getId(),
                apiKey.getName(),
                apiKey.getKeyPrefix(),
                generated.rawKey(),
                apiKey.getScopes(),
                apiKey.getCreatedAt()
        );
    }

    @Transactional(readOnly = true)
    public List<ApiKeySummaryResponse> listApiKeys(UUID developerId, UUID appId) {
        getOwnedApplication(developerId, appId);
        return apiKeyRepository.findByApplicationIdOrderByCreatedAtDesc(appId).stream()
                .map(k -> new ApiKeySummaryResponse(
                        k.getId(),
                        k.getName(),
                        k.getKeyPrefix(),
                        k.getScopes(),
                        k.getRevokedAt(),
                        k.getLastUsedAt(),
                        k.getCreatedAt()
                ))
                .toList();
    }

    @Transactional
    public void revokeApiKey(UUID developerId, UUID appId, UUID keyId) {
        getOwnedApplication(developerId, appId);
        ApiKey apiKey = apiKeyRepository.findByIdAndApplicationId(keyId, appId)
                .orElseThrow(() -> BillingException.notFound("API_KEY_NOT_FOUND", "API key not found"));

        if (!apiKey.isRevoked()) {
            apiKey.revoke(Instant.now());
            apiKeyRepository.save(apiKey);
            auditService.record(
                    appId,
                    "DEVELOPER",
                    developerId.toString(),
                    "API_KEY_REVOKED",
                    "API_KEY",
                    apiKey.getId().toString(),
                    Map.of("keyPrefix", apiKey.getKeyPrefix())
            );
        }
    }

    private ApplicationResponse toResponse(Application app) {
        return new ApplicationResponse(
                app.getId(),
                app.getName(),
                app.getSlug(),
                app.getCurrency(),
                app.getLateEventPolicy(),
                app.getLateEventMaxDays(),
                app.getStatus(),
                app.getCreatedAt()
        );
    }
}
