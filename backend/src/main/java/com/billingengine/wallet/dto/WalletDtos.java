package com.billingengine.wallet.dto;

import com.billingengine.wallet.entity.WalletTxDirection;
import com.billingengine.wallet.entity.WalletTxType;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class WalletDtos {

    private WalletDtos() {}

    public record CreditWalletRequest(
            @NotNull(message = "amount is required")
            @DecimalMin(value = "0.01", message = "amount must be >= 0.01")
            @Digits(integer = 15, fraction = 4)
            BigDecimal amount,

            WalletTxType txType,

            WalletTxDirection direction,

            @NotBlank(message = "idempotencyKey is required")
            @Size(max = 128)
            String idempotencyKey,

            @Size(max = 255)
            String description
    ) {}

    public record WalletTransactionResponse(
            UUID id,
            UUID walletId,
            WalletTxType txType,
            WalletTxDirection direction,
            BigDecimal amount,
            BigDecimal balanceAfter,
            String idempotencyKey,
            String referenceType,
            UUID referenceId,
            String description,
            Instant createdAt
    ) {}

    public record WalletCreditResponse(
            UUID walletId,
            UUID customerId,
            String currency,
            BigDecimal balance,
            BigDecimal reservedBalance,
            BigDecimal availableBalance,
            WalletTransactionResponse transaction,
            boolean duplicate
    ) {}

    public record WalletSummaryResponse(
            UUID walletId,
            UUID customerId,
            String currency,
            BigDecimal balance,
            BigDecimal reservedBalance,
            BigDecimal availableBalance,
            List<WalletTransactionResponse> recentTransactions,
            int page,
            int size,
            long totalTransactions
    ) {}
}
