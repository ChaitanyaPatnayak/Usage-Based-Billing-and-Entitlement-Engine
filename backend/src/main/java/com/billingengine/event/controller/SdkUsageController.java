package com.billingengine.event.controller;

import com.billingengine.auth.security.TenantContext;
import com.billingengine.common.api.ApiResponse;
import com.billingengine.event.dto.UsageDtos.*;
import com.billingengine.event.service.UsageEventCoordinator;
import com.billingengine.event.service.UsageQueryService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/sdk/usage")
public class SdkUsageController {

    private final UsageEventCoordinator coordinator;
    private final UsageQueryService queryService;

    public SdkUsageController(UsageEventCoordinator coordinator, UsageQueryService queryService) {
        this.coordinator = coordinator;
        this.queryService = queryService;
    }

    @PostMapping("/events")
    public ResponseEntity<ApiResponse<UsageEventResponse>> ingestEvent(
            @Valid @RequestBody IngestUsageEventRequest request
    ) {
        UsageEventResponse response = coordinator.ingest(TenantContext.getApplicationId(), request);
        HttpStatus status = response.duplicate() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(ApiResponse.ok(response));
    }

    @GetMapping("/customers/{externalCustomerId}")
    public ApiResponse<List<UsageAggregateResponse>> getCustomerUsage(
            @PathVariable String externalCustomerId
    ) {
        return ApiResponse.ok(queryService.listAggregatesForSdk(TenantContext.getApplicationId(), externalCustomerId));
    }
}
