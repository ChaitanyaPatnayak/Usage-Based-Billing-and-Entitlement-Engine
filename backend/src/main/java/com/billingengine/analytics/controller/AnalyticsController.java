package com.billingengine.analytics.controller;

import com.billingengine.analytics.dto.AnalyticsDtos.AnalyticsOverviewResponse;
import com.billingengine.analytics.service.AnalyticsOverviewService;
import com.billingengine.auth.security.AuthPrincipal;
import com.billingengine.common.api.ApiResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/apps/{appId}/analytics")
public class AnalyticsController {

    private final AnalyticsOverviewService analyticsService;

    public AnalyticsController(AnalyticsOverviewService analyticsService) {
        this.analyticsService = analyticsService;
    }

    @GetMapping("/overview")
    public ApiResponse<AnalyticsOverviewResponse> overview(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @RequestParam(defaultValue = "14") int days
    ) {
        return ApiResponse.ok(analyticsService.getOverview(principal.id(), appId, days));
    }
}
