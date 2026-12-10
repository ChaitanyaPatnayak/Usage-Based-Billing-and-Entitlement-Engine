package com.billingengine.billing.controller;

import com.billingengine.auth.security.AuthPrincipal;
import com.billingengine.billing.dto.InvoiceDtos.*;
import com.billingengine.billing.service.EstimatedChargeService;
import com.billingengine.billing.service.InvoiceCoordinator;
import com.billingengine.billing.service.InvoiceTxService;
import com.billingengine.common.api.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/apps/{appId}")
public class InvoiceController {

    private final InvoiceCoordinator invoiceCoordinator;
    private final InvoiceTxService invoiceTxService;
    private final EstimatedChargeService estimatedChargeService;

    public InvoiceController(InvoiceCoordinator invoiceCoordinator,
                             InvoiceTxService invoiceTxService,
                             EstimatedChargeService estimatedChargeService) {
        this.invoiceCoordinator = invoiceCoordinator;
        this.invoiceTxService = invoiceTxService;
        this.estimatedChargeService = estimatedChargeService;
    }

    @GetMapping("/customers/{customerId}/estimated-charges")
    public ApiResponse<EstimatedChargeResponse> getEstimatedCharges(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID customerId,
            @RequestParam(required = false) Instant periodStart,
            @RequestParam(required = false) Instant periodEnd
    ) {
        return ApiResponse.ok(estimatedChargeService.estimateForDeveloper(
                principal.id(), appId, customerId, periodStart, periodEnd
        ));
    }

    @PostMapping("/customers/{customerId}/invoices/generate")
    public ResponseEntity<ApiResponse<InvoiceResponse>> generateInvoice(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID customerId,
            @Valid @RequestBody(required = false) GenerateInvoiceRequest request
    ) {
        GenerateInvoiceRequest effective = request != null ? request : new GenerateInvoiceRequest(null, null, null, false);
        InvoiceResponse res = invoiceCoordinator.generateInvoice(principal.id(), appId, customerId, effective);
        HttpStatus status = res.duplicate() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(ApiResponse.ok(res));
    }

    @PostMapping("/invoices/{invoiceId}/finalize")
    public ApiResponse<InvoiceResponse> finalizeInvoice(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID invoiceId
    ) {
        return ApiResponse.ok(invoiceTxService.finalizeInvoice(principal.id(), appId, invoiceId));
    }

    @PostMapping("/invoices/{invoiceId}/void")
    public ApiResponse<InvoiceResponse> voidInvoice(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID invoiceId
    ) {
        return ApiResponse.ok(invoiceTxService.voidInvoice(principal.id(), appId, invoiceId));
    }

    @GetMapping("/invoices")
    public ApiResponse<List<InvoiceResponse>> listInvoices(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @RequestParam(required = false) UUID customerId
    ) {
        return ApiResponse.ok(invoiceTxService.listInvoicesForDeveloper(principal.id(), appId, customerId));
    }

    @GetMapping("/invoices/{invoiceId}")
    public ApiResponse<InvoiceResponse> getInvoice(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID invoiceId
    ) {
        return ApiResponse.ok(invoiceTxService.getInvoiceForDeveloper(principal.id(), appId, invoiceId));
    }
}
