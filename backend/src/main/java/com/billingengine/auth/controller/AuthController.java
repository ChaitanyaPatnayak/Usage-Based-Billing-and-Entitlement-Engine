package com.billingengine.auth.controller;

import com.billingengine.auth.dto.AuthDtos.*;
import com.billingengine.auth.service.AuthService;
import com.billingengine.common.api.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/developers/register")
    public ResponseEntity<ApiResponse<DeveloperAuthResponse>> registerDeveloper(
            @Valid @RequestBody DeveloperRegisterRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(authService.registerDeveloper(request)));
    }

    @PostMapping("/developers/login")
    public ApiResponse<DeveloperAuthResponse> loginDeveloper(
            @Valid @RequestBody DeveloperLoginRequest request
    ) {
        return ApiResponse.ok(authService.loginDeveloper(request));
    }

    @PostMapping("/customers/login")
    public ApiResponse<CustomerAuthResponse> loginCustomer(
            @Valid @RequestBody CustomerLoginRequest request
    ) {
        return ApiResponse.ok(authService.loginCustomer(request));
    }
}
