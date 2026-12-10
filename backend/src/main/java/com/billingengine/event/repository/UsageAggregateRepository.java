package com.billingengine.event.repository;

import com.billingengine.event.entity.UsageAggregate;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UsageAggregateRepository extends JpaRepository<UsageAggregate, UUID> {

    @Modifying
    @Query(value = """
            INSERT INTO usage_aggregates (
                id, application_id, customer_id, metric_id,
                period_start, period_end, total_quantity, reserved_quantity, event_count, updated_at
            )
            VALUES (
                :id, :appId, :custId, :metricId,
                :periodStart, :periodEnd, 0, 0, 0, now()
            )
            ON CONFLICT (application_id, customer_id, metric_id, period_start) DO NOTHING
            """, nativeQuery = true)
    void insertIfAbsent(@Param("id") UUID id,
                        @Param("appId") UUID appId,
                        @Param("custId") UUID custId,
                        @Param("metricId") UUID metricId,
                        @Param("periodStart") Instant periodStart,
                        @Param("periodEnd") Instant periodEnd);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT a FROM UsageAggregate a
            WHERE a.applicationId = :appId
              AND a.customerId = :custId
              AND a.metricId = :metricId
              AND a.periodStart = :periodStart
            """)
    Optional<UsageAggregate> findForUpdate(@Param("appId") UUID appId,
                                           @Param("custId") UUID custId,
                                           @Param("metricId") UUID metricId,
                                           @Param("periodStart") Instant periodStart);

    List<UsageAggregate> findByApplicationIdAndCustomerIdOrderByPeriodStartDesc(UUID applicationId, UUID customerId);

    List<UsageAggregate> findByApplicationIdAndCustomerIdAndPeriodStart(UUID applicationId, UUID customerId, Instant periodStart);

    List<UsageAggregate> findByApplicationIdOrderByPeriodStartDesc(UUID applicationId);
}
