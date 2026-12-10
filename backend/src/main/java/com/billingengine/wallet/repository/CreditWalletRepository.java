package com.billingengine.wallet.repository;

import com.billingengine.wallet.entity.CreditWallet;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface CreditWalletRepository extends JpaRepository<CreditWallet, UUID> {

    @Modifying
    @Query(value = """
            INSERT INTO credit_wallets (id, application_id, customer_id, currency, balance, reserved_balance, updated_at)
            VALUES (:id, :appId, :custId, :currency, 0, 0, now())
            ON CONFLICT (application_id, customer_id) DO NOTHING
            """, nativeQuery = true)
    void insertIfAbsent(@Param("id") UUID id,
                        @Param("appId") UUID appId,
                        @Param("custId") UUID custId,
                        @Param("currency") String currency);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT w FROM CreditWallet w WHERE w.applicationId = :appId AND w.customerId = :custId")
    Optional<CreditWallet> findForUpdate(@Param("appId") UUID appId, @Param("custId") UUID custId);

    Optional<CreditWallet> findByApplicationIdAndCustomerId(UUID applicationId, UUID customerId);
}
