package com.billingengine.wallet.controller;

import com.billingengine.auth.security.AuthPrincipal;
import com.billingengine.common.api.ApiResponse;
import com.billingengine.wallet.dto.WalletDtos.*;
import com.billingengine.wallet.service.PrepaidWalletService;
import com.billingengine.wallet.service.WalletCoordinator;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/apps/{appId}/customers/{customerId}/wallet")
public class WalletController {

    private final WalletCoordinator walletCoordinator;
    private final PrepaidWalletService walletService;

    public WalletController(WalletCoordinator walletCoordinator, PrepaidWalletService walletService) {
        this.walletCoordinator = walletCoordinator;
        this.walletService = walletService;
    }

    @PostMapping("/credits")
    public ResponseEntity<ApiResponse<WalletCreditResponse>> allocateCredits(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID customerId,
            @Valid @RequestBody CreditWalletRequest request
    ) {
        WalletCreditResponse res = walletCoordinator.grantOrAdjustByDeveloper(principal.id(), appId, customerId, request);
        HttpStatus status = res.duplicate() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(ApiResponse.ok(res));
    }

    @GetMapping
    public ApiResponse<WalletSummaryResponse> getWallet(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID customerId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(walletService.getWalletForDeveloper(principal.id(), appId, customerId, page, size));
    }
}
