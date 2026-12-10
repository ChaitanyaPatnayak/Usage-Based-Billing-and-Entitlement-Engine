package com.billingengine.customer.controller;

import com.billingengine.auth.security.AuthPrincipal;
import com.billingengine.common.api.ApiResponse;
import com.billingengine.customer.dto.CustomerDtos.*;
import com.billingengine.customer.service.CustomerService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/apps/{appId}/customers")
public class CustomerController {

    private final CustomerService customerService;

    public CustomerController(CustomerService customerService) {
        this.customerService = customerService;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<CustomerResponse>> createCustomer(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @Valid @RequestBody CreateCustomerRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(customerService.createCustomer(principal.id(), appId, request)));
    }

    @GetMapping
    public ApiResponse<List<CustomerResponse>> listCustomers(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId
    ) {
        return ApiResponse.ok(customerService.listCustomers(principal.id(), appId));
    }

    @GetMapping("/{customerId}")
    public ApiResponse<CustomerResponse> getCustomer(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID customerId
    ) {
        return ApiResponse.ok(customerService.getCustomer(principal.id(), appId, customerId));
    }
}
