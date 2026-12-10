package com.billingengine.subscription.controller;

import com.billingengine.auth.security.AuthPrincipal;
import com.billingengine.common.api.ApiResponse;
import com.billingengine.subscription.dto.SubscriptionDtos.*;
import com.billingengine.subscription.service.SubscriptionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/apps/{appId}")
public class SubscriptionController {

    private final SubscriptionService subscriptionService;

    public SubscriptionController(SubscriptionService subscriptionService) {
        this.subscriptionService = subscriptionService;
    }

    @PostMapping("/customers/{customerId}/subscriptions")
    public ResponseEntity<ApiResponse<SubscriptionResponse>> assignOrChangePlan(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID customerId,
            @Valid @RequestBody AssignPlanRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(subscriptionService.assignOrChangePlan(principal.id(), appId, customerId, request)));
    }

    @GetMapping("/subscriptions")
    public ApiResponse<List<SubscriptionDetailResponse>> listAppSubscriptions(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId
    ) {
        return ApiResponse.ok(subscriptionService.listAppSubscriptions(principal.id(), appId));
    }

    @GetMapping("/customers/{customerId}/subscriptions")
    public ApiResponse<List<SubscriptionDetailResponse>> listCustomerSubscriptions(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID customerId
    ) {
        return ApiResponse.ok(subscriptionService.listCustomerSubscriptions(principal.id(), appId, customerId));
    }

    @PostMapping("/subscriptions/{subscriptionId}/renew")
    public ApiResponse<SubscriptionResponse> renewSubscription(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID subscriptionId
    ) {
        return ApiResponse.ok(subscriptionService.renewSubscription(principal.id(), appId, subscriptionId));
    }

    @PostMapping("/subscriptions/{subscriptionId}/cancel")
    public ApiResponse<SubscriptionResponse> cancelSubscription(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID subscriptionId
    ) {
        return ApiResponse.ok(subscriptionService.cancelSubscription(principal.id(), appId, subscriptionId));
    }
}
