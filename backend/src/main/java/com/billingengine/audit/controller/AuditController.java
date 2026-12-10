package com.billingengine.audit.controller;

import com.billingengine.application.service.ApplicationService;
import com.billingengine.audit.entity.AuditLog;
import com.billingengine.audit.service.AuditService;
import com.billingengine.auth.security.AuthPrincipal;
import com.billingengine.common.api.ApiResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/apps/{appId}/audit-logs")
public class AuditController {

    private final ApplicationService applicationService;
    private final AuditService auditService;

    public AuditController(ApplicationService applicationService, AuditService auditService) {
        this.applicationService = applicationService;
        this.auditService = auditService;
    }

    @GetMapping
    public ApiResponse<PagedAuditLogs> listAuditLogs(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        applicationService.getOwnedApplication(principal.id(), appId);
        int boundedPage = Math.max(page, 0);
        int boundedSize = Math.min(Math.max(size, 1), 100);
        Page<AuditLogDto> result = auditService.listForApplication(appId, PageRequest.of(boundedPage, boundedSize))
                .map(AuditLogDto::from);
        return ApiResponse.ok(new PagedAuditLogs(
                result.getContent(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        ));
    }

    public record PagedAuditLogs(
            java.util.List<AuditLogDto> content,
            int page,
            int size,
            long totalElements,
            int totalPages
    ) {}

    public record AuditLogDto(
            UUID id,
            UUID applicationId,
            String actorType,
            String actorId,
            String action,
            String resourceType,
            String resourceId,
            Map<String, Object> details,
            Instant createdAt
    ) {
        static AuditLogDto from(AuditLog log) {
            return new AuditLogDto(
                    log.getId(),
                    log.getApplicationId(),
                    log.getActorType(),
                    log.getActorId(),
                    log.getAction(),
                    log.getResourceType(),
                    log.getResourceId(),
                    log.getDetails(),
                    log.getCreatedAt()
            );
        }
    }
}
