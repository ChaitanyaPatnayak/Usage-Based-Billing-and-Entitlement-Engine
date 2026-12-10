package com.billingengine.pricing.controller;

import com.billingengine.auth.security.AuthPrincipal;
import com.billingengine.common.api.ApiResponse;
import com.billingengine.pricing.dto.PlanDtos.*;
import com.billingengine.pricing.service.PlanService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/apps/{appId}/plans")
public class PlanController {

    private final PlanService planService;

    public PlanController(PlanService planService) {
        this.planService = planService;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<PlanResponse>> createPlan(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @Valid @RequestBody CreatePlanRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(planService.createPlan(principal.id(), appId, request)));
    }

    @PutMapping("/{planId}")
    public ApiResponse<PlanResponse> publishNewVersion(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID planId,
            @Valid @RequestBody PublishPlanVersionRequest request
    ) {
        return ApiResponse.ok(planService.publishNewVersion(principal.id(), appId, planId, request));
    }

    @GetMapping
    public ApiResponse<List<PlanResponse>> listPlans(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId
    ) {
        return ApiResponse.ok(planService.listPlans(principal.id(), appId));
    }

    @GetMapping("/{planId}")
    public ApiResponse<PlanResponse> getPlan(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID planId
    ) {
        return ApiResponse.ok(planService.getPlan(principal.id(), appId, planId));
    }
}
