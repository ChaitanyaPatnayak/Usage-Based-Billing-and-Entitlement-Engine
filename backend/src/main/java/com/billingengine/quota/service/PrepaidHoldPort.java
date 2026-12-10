package com.billingengine.quota.service;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Extension port implemented by the Prepaid Credit Wallet module so quota/reservation flows
 * can atomically hold, settle, release, or debit prepaid credits inside the same ACID transaction.
 */
public interface PrepaidHoldPort {

    BigDecimal debitDirect(UUID appId, UUID customerId, BigDecimal amount, String idempotencyKey, UUID referenceId, String description);

    WalletHoldResult reserveCredits(UUID appId, UUID customerId, BigDecimal amount);

    BigDecimal commitReservedCredits(UUID appId, UUID customerId, BigDecimal reservedAmount, BigDecimal actualAmount,
                                     String idempotencyKey, UUID referenceId, String description);

    void releaseReservedCredits(UUID appId, UUID customerId, BigDecimal reservedAmount);

    record WalletHoldResult(UUID walletId, BigDecimal balance) {}
}
