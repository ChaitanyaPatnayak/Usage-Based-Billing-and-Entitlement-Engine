package com.billingengine.event.repository;

import com.billingengine.event.entity.UsageEvent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UsageEventRepository extends JpaRepository<UsageEvent, UUID> {
    Optional<UsageEvent> findByApplicationIdAndIdempotencyKey(UUID applicationId, String idempotencyKey);
    Page<UsageEvent> findByApplicationIdOrderByReceivedAtDesc(UUID applicationId, Pageable pageable);
    Page<UsageEvent> findByApplicationIdAndCustomerIdOrderByReceivedAtDesc(UUID applicationId, UUID customerId, Pageable pageable);

    @Query(value = """
            SELECT TO_CHAR(ue.occurred_at AT TIME ZONE 'UTC', 'YYYY-MM-DD') AS day,
                   bm.code AS metric_code,
                   COUNT(ue.id) AS event_count,
                   COALESCE(SUM(ue.quantity), 0) AS total_quantity
            FROM usage_events ue
            JOIN billable_metrics bm ON bm.application_id = ue.application_id AND bm.id = ue.metric_id
            WHERE ue.application_id = :appId
              AND ue.occurred_at >= :since
            GROUP BY 1, 2
            ORDER BY 1 ASC, 2 ASC
            """, nativeQuery = true)
    List<Object[]> aggregateDailyUsageSince(@Param("appId") UUID appId, @Param("since") Instant since);

    @Query(value = """
            SELECT bm.code AS metric_code,
                   bm.name AS metric_name,
                   bm.unit_label AS unit_label,
                   COUNT(ue.id) AS event_count,
                   COALESCE(SUM(ue.quantity), 0) AS total_quantity
            FROM usage_events ue
            JOIN billable_metrics bm ON bm.application_id = ue.application_id AND bm.id = ue.metric_id
            WHERE ue.application_id = :appId
            GROUP BY bm.code, bm.name, bm.unit_label
            ORDER BY total_quantity DESC
            """, nativeQuery = true)
    List<Object[]> aggregateUsageByMetric(@Param("appId") UUID appId);
}
