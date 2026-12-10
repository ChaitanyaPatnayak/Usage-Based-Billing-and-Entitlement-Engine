package com.billingengine.event.entity;

import com.billingengine.metering.entity.AggregationType;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "usage_aggregates")
public class UsageAggregate {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "metric_id", nullable = false)
    private UUID metricId;

    @Column(name = "period_start", nullable = false)
    private Instant periodStart;

    @Column(name = "period_end", nullable = false)
    private Instant periodEnd;

    @Column(name = "total_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal totalQuantity;

    @Column(name = "reserved_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal reservedQuantity;

    @Column(name = "event_count", nullable = false)
    private long eventCount;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected UsageAggregate() {}

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getCustomerId() { return customerId; }
    public UUID getMetricId() { return metricId; }
    public Instant getPeriodStart() { return periodStart; }
    public Instant getPeriodEnd() { return periodEnd; }
    public BigDecimal getTotalQuantity() { return totalQuantity; }
    public BigDecimal getReservedQuantity() { return reservedQuantity; }
    public long getEventCount() { return eventCount; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void applyEvent(AggregationType type, BigDecimal eventQuantity, Instant now) {
        this.totalQuantity = computeCandidateTotal(type, eventQuantity);
        this.eventCount += 1;
        this.updatedAt = now;
    }

    public boolean tryAuthorizeAndConsume(AggregationType type, BigDecimal qty, BigDecimal hardLimit, Instant now) {
        BigDecimal candidateTotal = computeCandidateTotal(type, qty);
        if (hardLimit != null && candidateTotal.add(this.reservedQuantity).compareTo(hardLimit) > 0) {
            return false;
        }
        this.totalQuantity = candidateTotal;
        this.eventCount += 1;
        this.updatedAt = now;
        return true;
    }

    public boolean tryReserve(BigDecimal estimatedQty, BigDecimal hardLimit, Instant now) {
        if (hardLimit != null && this.totalQuantity.add(this.reservedQuantity).add(estimatedQty).compareTo(hardLimit) > 0) {
            return false;
        }
        this.reservedQuantity = this.reservedQuantity.add(estimatedQty);
        this.updatedAt = now;
        return true;
    }

    public boolean tryCommitReservation(AggregationType type,
                                        BigDecimal reservedQty,
                                        BigDecimal actualQty,
                                        BigDecimal hardLimit,
                                        Instant now) {
        BigDecimal newReserved = this.reservedQuantity.subtract(reservedQty).max(BigDecimal.ZERO);
        BigDecimal candidateTotal = computeCandidateTotal(type, actualQty);
        if (hardLimit != null && candidateTotal.add(newReserved).compareTo(hardLimit) > 0) {
            return false;
        }
        this.reservedQuantity = newReserved;
        this.totalQuantity = candidateTotal;
        this.eventCount += 1;
        this.updatedAt = now;
        return true;
    }

    public void releaseReservation(BigDecimal reservedQty, Instant now) {
        this.reservedQuantity = this.reservedQuantity.subtract(reservedQty).max(BigDecimal.ZERO);
        this.updatedAt = now;
    }

    private BigDecimal computeCandidateTotal(AggregationType type, BigDecimal qty) {
        return switch (type) {
            case SUM -> this.totalQuantity.add(qty);
            case COUNT -> this.totalQuantity.add(BigDecimal.ONE);
            case MAX -> this.totalQuantity.max(qty);
        };
    }
}
