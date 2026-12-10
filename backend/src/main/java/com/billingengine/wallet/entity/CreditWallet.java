package com.billingengine.wallet.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "credit_wallets")
public class CreditWallet {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal balance;

    @Column(name = "reserved_balance", nullable = false, precision = 19, scale = 4)
    private BigDecimal reservedBalance;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CreditWallet() {}

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getCustomerId() { return customerId; }
    public String getCurrency() { return currency; }
    public BigDecimal getBalance() { return balance; }
    public BigDecimal getReservedBalance() { return reservedBalance; }
    public Instant getUpdatedAt() { return updatedAt; }

    public BigDecimal getAvailableBalance() {
        return balance.subtract(reservedBalance);
    }

    public void credit(BigDecimal amount, Instant now) {
        this.balance = this.balance.add(amount);
        this.updatedAt = now;
    }

    public boolean tryDebitDirect(BigDecimal amount, Instant now) {
        if (getAvailableBalance().compareTo(amount) < 0) {
            return false;
        }
        this.balance = this.balance.subtract(amount);
        this.updatedAt = now;
        return true;
    }

    public boolean tryReserve(BigDecimal amount, Instant now) {
        if (getAvailableBalance().compareTo(amount) < 0) {
            return false;
        }
        this.reservedBalance = this.reservedBalance.add(amount);
        this.updatedAt = now;
        return true;
    }

    public boolean tryCommitReservation(BigDecimal reservedAmount, BigDecimal actualAmount, Instant now) {
        BigDecimal newReserved = this.reservedBalance.subtract(reservedAmount).max(BigDecimal.ZERO);
        if (this.balance.subtract(newReserved).compareTo(actualAmount) < 0) {
            return false;
        }
        this.reservedBalance = newReserved;
        this.balance = this.balance.subtract(actualAmount);
        this.updatedAt = now;
        return true;
    }

    public void releaseReservation(BigDecimal reservedAmount, Instant now) {
        this.reservedBalance = this.reservedBalance.subtract(reservedAmount).max(BigDecimal.ZERO);
        this.updatedAt = now;
    }
}
