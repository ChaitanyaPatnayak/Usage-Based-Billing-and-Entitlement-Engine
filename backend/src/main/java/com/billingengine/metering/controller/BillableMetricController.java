package com.billingengine.metering.controller;

import com.billingengine.auth.security.AuthPrincipal;
import com.billingengine.common.api.ApiResponse;
import com.billingengine.metering.dto.MetricDtos.*;
import com.billingengine.metering.service.BillableMetricService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/apps/{appId}/metrics")
public class BillableMetricController {

    private final BillableMetricService metricService;

    public BillableMetricController(BillableMetricService metricService) {
        this.metricService = metricService;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<MetricResponse>> createMetric(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @Valid @RequestBody CreateMetricRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(metricService.createMetric(principal.id(), appId, request)));
    }

    @GetMapping
    public ApiResponse<List<MetricResponse>> listMetrics(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId
    ) {
        return ApiResponse.ok(metricService.listMetrics(principal.id(), appId));
    }
}
