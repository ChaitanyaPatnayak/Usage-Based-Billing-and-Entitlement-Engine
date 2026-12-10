package com.billingengine.payment.controller;

import com.billingengine.auth.security.AuthPrincipal;
import com.billingengine.common.api.ApiResponse;
import com.billingengine.common.exception.BillingException;
import com.billingengine.payment.dto.PaymentDtos.*;
import com.billingengine.payment.service.PaymentCheckoutService;
import com.billingengine.payment.service.PaymentSimulatorService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/customer-portal/me/payments")
public class CustomerPortalPaymentController {

    private final PaymentCheckoutService checkoutService;
    private final PaymentSimulatorService simulatorService;

    public CustomerPortalPaymentController(PaymentCheckoutService checkoutService,
                                           PaymentSimulatorService simulatorService) {
        this.checkoutService = checkoutService;
        this.simulatorService = simulatorService;
    }

    @GetMapping("/mode")
    public ApiResponse<PaymentGatewayModeResponse> gatewayMode(@AuthenticationPrincipal AuthPrincipal principal) {
        assertCustomer(principal);
        return ApiResponse.ok(new PaymentGatewayModeResponse(simulatorService.isSimulatorMode()));
    }

    @PostMapping("/checkout")
    public ResponseEntity<ApiResponse<PaymentResponse>> createCheckout(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody CreateCheckoutRequest request
    ) {
        assertCustomer(principal);
        PaymentResponse res = checkoutService.createCheckoutByCustomer(principal.applicationId(), principal.id(), request);
        return ResponseEntity.status(res.duplicate() ? HttpStatus.OK : HttpStatus.CREATED).body(ApiResponse.ok(res));
    }

    @PostMapping("/verify")
    public ApiResponse<PaymentResponse> verifyPayment(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody VerifyPaymentRequest request
    ) {
        assertCustomer(principal);
        return ApiResponse.ok(checkoutService.verifyByCustomer(principal.applicationId(), principal.id(), request));
    }

    @PostMapping("/{paymentId}/simulate")
    public ApiResponse<PaymentResponse> simulateCheckout(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID paymentId,
            @Valid @RequestBody SimulatePaymentRequest request
    ) {
        assertCustomer(principal);
        return ApiResponse.ok(simulatorService.simulateOutcome(
                principal.applicationId(), principal.id(), paymentId, request.outcome(),
                "CUSTOMER", principal.id().toString()));
    }

    @PostMapping("/{paymentId}/cancel")
    public ApiResponse<PaymentResponse> cancelCheckout(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID paymentId
    ) {
        assertCustomer(principal);
        return ApiResponse.ok(checkoutService.cancelCheckout(
                principal.applicationId(), principal.id(), paymentId, "CUSTOMER", principal.id().toString()));
    }

    @GetMapping
    public ApiResponse<List<PaymentResponse>> listMyPayments(@AuthenticationPrincipal AuthPrincipal principal) {
        assertCustomer(principal);
        return ApiResponse.ok(checkoutService.listPaymentsForCustomer(principal.applicationId(), principal.id()));
    }

    private void assertCustomer(AuthPrincipal principal) {
        if (principal == null || principal.type() != AuthPrincipal.PrincipalType.CUSTOMER || principal.applicationId() == null) {
            throw BillingException.forbidden("FORBIDDEN", "Customer authentication required");
        }
    }

    public record PaymentGatewayModeResponse(boolean simulatorMode) {}
}
