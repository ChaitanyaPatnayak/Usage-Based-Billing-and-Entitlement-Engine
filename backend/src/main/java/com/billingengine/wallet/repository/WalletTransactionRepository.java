package com.billingengine.wallet.repository;

import com.billingengine.wallet.entity.WalletTransaction;
import com.billingengine.wallet.entity.WalletTxType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface WalletTransactionRepository extends JpaRepository<WalletTransaction, UUID> {

    Optional<WalletTransaction> findByApplicationIdAndIdempotencyKey(UUID applicationId, String idempotencyKey);

    Page<WalletTransaction> findByWalletIdOrderByCreatedAtDesc(UUID walletId, Pageable pageable);

    @Query("""
            SELECT COALESCE(SUM(t.amount), 0) FROM WalletTransaction t
            WHERE t.applicationId = :appId
              AND t.walletId = :walletId
              AND t.txType = :txType
              AND t.createdAt >= :from
              AND t.createdAt < :to
            """)
    BigDecimal sumAmountInPeriod(@Param("appId") UUID appId,
                                 @Param("walletId") UUID walletId,
                                 @Param("txType") WalletTxType txType,
                                 @Param("from") Instant from,
                                 @Param("to") Instant to);
}
