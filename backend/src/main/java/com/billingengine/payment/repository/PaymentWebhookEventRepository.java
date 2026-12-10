package com.billingengine.payment.repository;

import com.billingengine.payment.entity.PaymentWebhookEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface PaymentWebhookEventRepository extends JpaRepository<PaymentWebhookEvent, UUID> {

    @Modifying
    @Query(value = """
            INSERT INTO payment_webhook_events (
                id, provider, provider_event_id, event_type,
                provider_order_id, signature_valid, processing_status, payload, processed_at
            )
            VALUES (
                :id, :provider, :eventId, :eventType,
                :orderId, :signatureValid, :status, CAST(:payload AS jsonb), now()
            )
            ON CONFLICT (provider, provider_event_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("id") UUID id,
                       @Param("provider") String provider,
                       @Param("eventId") String eventId,
                       @Param("eventType") String eventType,
                       @Param("orderId") String orderId,
                       @Param("signatureValid") boolean signatureValid,
                       @Param("status") String status,
                       @Param("payload") String payload);

    @Modifying
    @Query(value = """
            UPDATE payment_webhook_events
            SET processing_status = :status, provider_order_id = COALESCE(:orderId, provider_order_id)
            WHERE provider = :provider AND provider_event_id = :eventId
            """, nativeQuery = true)
    void updateStatus(@Param("provider") String provider,
                      @Param("eventId") String eventId,
                      @Param("status") String status,
                      @Param("orderId") String orderId);
}
