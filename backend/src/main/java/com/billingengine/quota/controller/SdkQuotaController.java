package com.billingengine.quota.controller;

import com.billingengine.auth.security.TenantContext;
import com.billingengine.common.api.ApiResponse;
import com.billingengine.quota.dto.QuotaDtos.*;
import com.billingengine.quota.service.QuotaEnforcementCoordinator;
import com.billingengine.quota.service.ReservationCoordinator;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/sdk/usage")
public class SdkQuotaController {

    private final QuotaEnforcementCoordinator quotaCoordinator;
    private final ReservationCoordinator reservationCoordinator;

    public SdkQuotaController(QuotaEnforcementCoordinator quotaCoordinator,
                              ReservationCoordinator reservationCoordinator) {
        this.quotaCoordinator = quotaCoordinator;
        this.reservationCoordinator = reservationCoordinator;
    }

    @PostMapping("/authorize-and-consume")
    public ApiResponse<AuthorizeAndConsumeResponse> authorizeAndConsume(
            @Valid @RequestBody AuthorizeAndConsumeRequest request
    ) {
        return ApiResponse.ok(quotaCoordinator.authorizeAndConsume(TenantContext.getApplicationId(), request));
    }

    @PostMapping("/reservations")
    public ApiResponse<ReservationResponse> reserve(
            @Valid @RequestBody CreateReservationRequest request
    ) {
        return ApiResponse.ok(reservationCoordinator.reserve(TenantContext.getApplicationId(), request));
    }

    @PostMapping("/reservations/{reservationId}/commit")
    public ApiResponse<ReservationResponse> commit(
            @PathVariable UUID reservationId,
            @Valid @RequestBody CommitReservationRequest request
    ) {
        return ApiResponse.ok(reservationCoordinator.commit(TenantContext.getApplicationId(), reservationId, request));
    }

    @PostMapping("/reservations/{reservationId}/release")
    public ApiResponse<ReservationResponse> release(
            @PathVariable UUID reservationId,
            @RequestBody(required = false) ReleaseReservationRequest request
    ) {
        return ApiResponse.ok(reservationCoordinator.release(TenantContext.getApplicationId(), reservationId, request));
    }
}
