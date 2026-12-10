package com.billingengine.customer.controller;

import com.billingengine.auth.security.AuthPrincipal;
import com.billingengine.auth.security.TenantContext;
import com.billingengine.common.api.ApiResponse;
import com.billingengine.customer.dto.CustomerDtos.*;
import com.billingengine.customer.service.CustomerService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/sdk/customers")
public class SdkCustomerController {

    private final CustomerService customerService;

    public SdkCustomerController(CustomerService customerService) {
        this.customerService = customerService;
    }

    @PostMapping
    public ApiResponse<CustomerResponse> upsertCustomer(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody SdkUpsertCustomerRequest request
    ) {
        return ApiResponse.ok(customerService.upsertFromSdk(
                TenantContext.getApplicationId(),
                principal.id(),
                request
        ));
    }

    @GetMapping("/{externalCustomerId}")
    public ApiResponse<CustomerResponse> getCustomer(
            @PathVariable String externalCustomerId
    ) {
        return ApiResponse.ok(customerService.getByExternalId(
                TenantContext.getApplicationId(),
                externalCustomerId
        ));
    }
}
