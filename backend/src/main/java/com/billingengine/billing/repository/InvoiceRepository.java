package com.billingengine.billing.repository;

import com.billingengine.billing.entity.Invoice;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InvoiceRepository extends JpaRepository<Invoice, UUID> {

    Optional<Invoice> findByIdAndApplicationId(UUID id, UUID applicationId);

    Optional<Invoice> findByIdAndApplicationIdAndCustomerId(UUID id, UUID applicationId, UUID customerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Invoice i WHERE i.id = :id AND i.applicationId = :appId")
    Optional<Invoice> findByIdAndApplicationIdForUpdate(@Param("id") UUID id, @Param("appId") UUID appId);

    List<Invoice> findByApplicationIdOrderByCreatedAtDesc(UUID applicationId);

    List<Invoice> findByApplicationIdAndCustomerIdOrderByCreatedAtDesc(UUID applicationId, UUID customerId);

    @Query("""
            SELECT i FROM Invoice i
            WHERE i.applicationId = :appId
              AND i.subscriptionId = :subId
              AND i.periodStart = :periodStart
              AND i.periodEnd = :periodEnd
              AND i.status <> com.billingengine.billing.entity.InvoiceStatus.VOID
            """)
    Optional<Invoice> findActiveForPeriod(@Param("appId") UUID appId,
                                          @Param("subId") UUID subId,
                                          @Param("periodStart") Instant periodStart,
                                          @Param("periodEnd") Instant periodEnd);
}
