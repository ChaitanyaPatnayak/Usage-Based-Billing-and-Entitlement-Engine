package com.billingengine.payment.controller;

import com.billingengine.auth.security.AuthPrincipal;
import com.billingengine.common.api.ApiResponse;
import com.billingengine.payment.dto.PaymentDtos.*;
import com.billingengine.payment.service.PaymentCheckoutService;
import com.billingengine.payment.service.PaymentRefundService;
import com.billingengine.payment.service.PaymentSimulatorService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/apps/{appId}")
public class PaymentController {

    private final PaymentCheckoutService checkoutService;
    private final PaymentRefundService refundService;
    private final PaymentSimulatorService simulatorService;

    public PaymentController(PaymentCheckoutService checkoutService,
                             PaymentRefundService refundService,
                             PaymentSimulatorService simulatorService) {
        this.checkoutService = checkoutService;
        this.refundService = refundService;
        this.simulatorService = simulatorService;
    }

    @PostMapping("/customers/{customerId}/payments/checkout")
    public ResponseEntity<ApiResponse<PaymentResponse>> createCheckout(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID customerId,
            @Valid @RequestBody CreateCheckoutRequest request
    ) {
        PaymentResponse res = checkoutService.createCheckoutByDeveloper(principal.id(), appId, customerId, request);
        return ResponseEntity.status(res.duplicate() ? HttpStatus.OK : HttpStatus.CREATED).body(ApiResponse.ok(res));
    }

    @PostMapping("/payments/verify")
    public ApiResponse<PaymentResponse> verifyPayment(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @Valid @RequestBody VerifyPaymentRequest request
    ) {
        return ApiResponse.ok(checkoutService.verifyByDeveloper(principal.id(), appId, request));
    }

    @PostMapping("/payments/{paymentId}/reconcile")
    public ApiResponse<PaymentResponse> reconcilePayment(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID paymentId
    ) {
        // Ownership verified via getPaymentForDeveloper before reconciling
        checkoutService.getPaymentForDeveloper(principal.id(), appId, paymentId);
        return ApiResponse.ok(checkoutService.reconcileInitiatingOrder(appId, paymentId));
    }

    @PostMapping("/payments/{paymentId}/cancel")
    public ApiResponse<PaymentResponse> cancelCheckout(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID paymentId
    ) {
        checkoutService.getPaymentForDeveloper(principal.id(), appId, paymentId);
        return ApiResponse.ok(checkoutService.cancelCheckout(appId, null, paymentId, "DEVELOPER", principal.id().toString()));
    }

    @PostMapping("/payments/{paymentId}/refund")
    public ResponseEntity<ApiResponse<RefundResponse>> initiateRefund(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID paymentId,
            @Valid @RequestBody InitiateRefundRequest request
    ) {
        RefundResponse res = refundService.initiateManualRefund(principal.id(), appId, paymentId, request);
        return ResponseEntity.status(res.duplicate() ? HttpStatus.OK : HttpStatus.CREATED).body(ApiResponse.ok(res));
    }

    @PostMapping("/refunds/{refundId}/retry")
    public ApiResponse<RefundResponse> retryRefund(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID refundId
    ) {
        // Verify developer owns the app
        refundService.listRefunds(principal.id(), appId);
        return ApiResponse.ok(refundService.executeRefundOutsideTx(appId, refundId));
    }

    @GetMapping("/payments")
    public ApiResponse<List<PaymentResponse>> listPayments(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @RequestParam(required = false) UUID customerId
    ) {
        return ApiResponse.ok(checkoutService.listPaymentsForDeveloper(principal.id(), appId, customerId));
    }

    @GetMapping("/payments/{paymentId}")
    public ApiResponse<PaymentResponse> getPayment(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID paymentId
    ) {
        return ApiResponse.ok(checkoutService.getPaymentForDeveloper(principal.id(), appId, paymentId));
    }

    @PostMapping("/payments/{paymentId}/simulate")
    public ApiResponse<PaymentResponse> simulatePayment(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID paymentId,
            @Valid @RequestBody SimulatePaymentRequest request
    ) {
        // Verifies developer owns appId and paymentId belongs to appId before simulator action
        checkoutService.getPaymentForDeveloper(principal.id(), appId, paymentId);
        return ApiResponse.ok(simulatorService.simulateOutcome(
                appId, null, paymentId, request.outcome(), "DEVELOPER", principal.id().toString()));
    }

    @GetMapping("/refunds")
    public ApiResponse<List<RefundResponse>> listRefunds(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId
    ) {
        return ApiResponse.ok(refundService.listRefunds(principal.id(), appId));
    }
}
