package com.billingengine.wallet.entity;

public enum WalletTxType {
    CREDIT_GRANT(WalletTxDirection.CREDIT),
    CREDIT_PURCHASE(WalletTxDirection.CREDIT),
    REFUND(WalletTxDirection.CREDIT),
    USAGE_DEBIT(WalletTxDirection.DEBIT),
    ADJUSTMENT(null);

    private final WalletTxDirection fixedDirection;

    WalletTxType(WalletTxDirection fixedDirection) {
        this.fixedDirection = fixedDirection;
    }

    public WalletTxDirection resolveDirection(WalletTxDirection requested) {
        if (fixedDirection != null) {
            return fixedDirection;
        }
        if (requested == null) {
            throw new IllegalArgumentException("ADJUSTMENT requires an explicit direction");
        }
        return requested;
    }
}
