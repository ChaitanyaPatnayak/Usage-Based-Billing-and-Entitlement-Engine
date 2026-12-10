package com.billingengine.entitlement.controller;

import com.billingengine.auth.security.TenantContext;
import com.billingengine.common.api.ApiResponse;
import com.billingengine.entitlement.dto.EntitlementDtos.EntitlementCheckResponse;
import com.billingengine.entitlement.service.EntitlementService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/sdk/entitlements")
public class SdkEntitlementController {

    private final EntitlementService entitlementService;

    public SdkEntitlementController(EntitlementService entitlementService) {
        this.entitlementService = entitlementService;
    }

    @GetMapping("/{externalCustomerId}")
    public ApiResponse<EntitlementCheckResponse> checkEntitlements(
            @PathVariable String externalCustomerId,
            @RequestParam(required = false) String featureCode
    ) {
        return ApiResponse.ok(entitlementService.evaluate(
                TenantContext.getApplicationId(),
                externalCustomerId,
                featureCode
        ));
    }
}
