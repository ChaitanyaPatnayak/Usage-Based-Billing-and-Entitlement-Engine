package com.billingengine.event.controller;

import com.billingengine.auth.security.AuthPrincipal;
import com.billingengine.common.api.ApiResponse;
import com.billingengine.event.dto.UsageDtos.*;
import com.billingengine.event.service.UsageQueryService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/apps/{appId}/usage")
public class DeveloperUsageController {

    private final UsageQueryService queryService;

    public DeveloperUsageController(UsageQueryService queryService) {
        this.queryService = queryService;
    }

    @GetMapping("/aggregates")
    public ApiResponse<List<UsageAggregateResponse>> listAggregates(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @RequestParam(required = false) UUID customerId
    ) {
        return ApiResponse.ok(queryService.listAggregatesForDeveloper(principal.id(), appId, customerId));
    }

    @GetMapping("/events")
    public ApiResponse<PagedUsageEvents> listEvents(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @RequestParam(required = false) UUID customerId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(queryService.listEventsForDeveloper(principal.id(), appId, customerId, page, size));
    }

    @PostMapping("/periods/finalize")
    public ApiResponse<BillingPeriodResponse> finalizePeriod(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @Valid @RequestBody FinalizePeriodRequest request
    ) {
        return ApiResponse.ok(queryService.finalizePeriod(principal.id(), appId, request));
    }
}
