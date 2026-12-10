package com.billingengine.application.controller;

import com.billingengine.application.dto.ApplicationDtos.*;
import com.billingengine.application.service.ApplicationService;
import com.billingengine.auth.security.AuthPrincipal;
import com.billingengine.common.api.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/apps")
public class ApplicationController {

    private final ApplicationService applicationService;

    public ApplicationController(ApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<ApplicationResponse>> createApplication(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody CreateApplicationRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(applicationService.createApplication(principal.id(), request)));
    }

    @GetMapping
    public ApiResponse<List<ApplicationResponse>> listApplications(
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        return ApiResponse.ok(applicationService.listApplications(principal.id()));
    }

    @GetMapping("/{appId}")
    public ApiResponse<ApplicationResponse> getApplication(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId
    ) {
        return ApiResponse.ok(applicationService.getApplication(principal.id(), appId));
    }

    @PutMapping("/{appId}")
    public ApiResponse<ApplicationResponse> updateApplication(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @Valid @RequestBody UpdateApplicationRequest request
    ) {
        return ApiResponse.ok(applicationService.updateApplication(principal.id(), appId, request));
    }

    @PostMapping("/{appId}/api-keys")
    public ResponseEntity<ApiResponse<CreatedApiKeyResponse>> createApiKey(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @Valid @RequestBody CreateApiKeyRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(applicationService.createApiKey(principal.id(), appId, request)));
    }

    @GetMapping("/{appId}/api-keys")
    public ApiResponse<List<ApiKeySummaryResponse>> listApiKeys(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId
    ) {
        return ApiResponse.ok(applicationService.listApiKeys(principal.id(), appId));
    }

    @DeleteMapping("/{appId}/api-keys/{keyId}")
    public ResponseEntity<Void> revokeApiKey(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID keyId
    ) {
        applicationService.revokeApiKey(principal.id(), appId, keyId);
        return ResponseEntity.noContent().build();
    }
}
