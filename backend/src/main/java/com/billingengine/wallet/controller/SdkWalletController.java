package com.billingengine.wallet.controller;

import com.billingengine.auth.security.TenantContext;
import com.billingengine.common.api.ApiResponse;
import com.billingengine.wallet.dto.WalletDtos.WalletSummaryResponse;
import com.billingengine.wallet.service.PrepaidWalletService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/sdk/customers/{externalCustomerId}/wallet")
public class SdkWalletController {

    private final PrepaidWalletService walletService;

    public SdkWalletController(PrepaidWalletService walletService) {
        this.walletService = walletService;
    }

    @GetMapping
    public ApiResponse<WalletSummaryResponse> getWallet(
            @PathVariable String externalCustomerId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(walletService.getWalletForSdk(TenantContext.getApplicationId(), externalCustomerId, page, size));
    }
}
