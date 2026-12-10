package com.billingengine.payment.service;

import com.billingengine.application.service.ApplicationService;
import com.billingengine.audit.service.AuditService;
import com.billingengine.common.exception.BillingException;
import com.billingengine.payment.dto.PaymentDtos.InitiateRefundRequest;
import com.billingengine.payment.dto.PaymentDtos.RefundResponse;
import com.billingengine.payment.entity.Payment;
import com.billingengine.payment.entity.PaymentRecordStatus;
import com.billingengine.payment.entity.PaymentRefund;
import com.billingengine.payment.entity.RefundStatus;
import com.billingengine.payment.gateway.PaymentGatewayClient;
import com.billingengine.payment.gateway.PaymentGatewayClient.GatewayRefund;
import com.billingengine.payment.repository.PaymentRefundRepository;
import com.billingengine.payment.repository.PaymentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class PaymentRefundService {

    private final ApplicationService applicationService;
    private final PaymentRepository paymentRepository;
    private final PaymentRefundRepository refundRepository;
    private final PaymentGatewayClient gatewayClient;
    private final AuditService auditService;
    private final TransactionTemplate requiresNewTx;

    public PaymentRefundService(ApplicationService applicationService,
                                PaymentRepository paymentRepository,
                                PaymentRefundRepository refundRepository,
                                PaymentGatewayClient gatewayClient,
                                AuditService auditService,
                                PlatformTransactionManager transactionManager) {
        this.applicationService = applicationService;
        this.paymentRepository = paymentRepository;
        this.refundRepository = refundRepository;
        this.gatewayClient = gatewayClient;
        this.auditService = auditService;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public RefundResponse initiateManualRefund(UUID developerId, UUID appId, UUID paymentId, InitiateRefundRequest req) {
        applicationService.getOwnedApplication(developerId, appId);
        ReserveRefundResult reserved = requiresNewTx.execute(status -> reserveManualRefundInNewTx(
                appId, paymentId, req.idempotencyKey().trim(), req.reason(), developerId.toString()
        ));
        if (reserved.alreadyProcessed()) {
            return reserved.snapshot();
        }
        return executeRefundOutsideTx(appId, reserved.refundId());
    }

    /**
     * Executes the external gateway refund call outside any DB transaction, then updates DB in a short TX.
     */
    public RefundResponse executeRefundOutsideTx(UUID appId, UUID refundId) {
        PaymentRefund refund = refundRepository.findById(refundId)
                .filter(r -> r.getApplicationId().equals(appId))
                .orElseThrow(() -> BillingException.notFound("REFUND_NOT_FOUND", "Refund not found"));

        if (refund.getStatus() == RefundStatus.PROCESSED) {
            return toResponse(refund, true);
        }

        long amountPaise = PaymentAmountUtils.toPaise(refund.getAmount());
        GatewayRefund gwRefund;
        try {
            gwRefund = gatewayClient.initiateRefund(
                    refund.getProviderPaymentId(),
                    amountPaise,
                    refund.getIdempotencyKey(),
                    refund.getReason()
            );
        } catch (RuntimeException ex) {
            requiresNewTx.executeWithoutResult(status -> markRefundFailedInNewTx(appId, refundId, ex.getMessage()));
            throw ex;
        }

        return requiresNewTx.execute(status -> completeRefundGatewayCallInNewTx(appId, refundId, gwRefund));
    }

    protected ReserveRefundResult reserveManualRefundInNewTx(UUID appId, UUID paymentId, String idempKey,
                                                          String reason, String actorId) {
        var byKey = refundRepository.findByApplicationIdAndIdempotencyKey(appId, idempKey);
        if (byKey.isPresent()) {
            PaymentRefund existing = byKey.get();
            if (!existing.getPaymentId().equals(paymentId)) {
                throw BillingException.conflict("IDEMPOTENCY_CONFLICT", "Refund idempotency key belongs to another payment");
            }
            boolean done = existing.getStatus() == RefundStatus.PROCESSED;
            return new ReserveRefundResult(existing.getId(), done, toResponse(existing, true));
        }

        Payment payment = paymentRepository.findByIdAndApplicationIdForUpdate(paymentId, appId)
                .orElseThrow(() -> BillingException.notFound("PAYMENT_NOT_FOUND", "Payment not found"));

        if (payment.getSuccessfulProviderPaymentId() == null) {
            throw BillingException.conflict("PAYMENT_NOT_CAPTURED", "Payment has no captured provider payment to refund");
        }
        if (payment.getStatus() != PaymentRecordStatus.SUCCEEDED
                && payment.getStatus() != PaymentRecordStatus.REFUND_PENDING) {
            throw BillingException.conflict("PAYMENT_NOT_REFUNDABLE", "Payment status is " + payment.getStatus());
        }

        var byProviderPay = refundRepository.findByApplicationIdAndProviderPaymentId(
                appId, payment.getSuccessfulProviderPaymentId()
        );
        if (byProviderPay.isPresent()) {
            PaymentRefund existing = byProviderPay.get();
            return new ReserveRefundResult(existing.getId(), existing.getStatus() == RefundStatus.PROCESSED, toResponse(existing, true));
        }

        Instant now = Instant.now();
        PaymentRefund refund = new PaymentRefund(
                UUID.randomUUID(),
                appId,
                payment.getId(),
                payment.getProvider(),
                payment.getSuccessfulProviderPaymentId(),
                payment.getAmount(),
                payment.getCurrency(),
                reason != null ? reason : "Developer-initiated refund",
                idempKey,
                now
        );
        refundRepository.saveAndFlush(refund);
        payment.markRefundPending(payment.getSuccessfulProviderPaymentId(), refund.getReason(), now);
        paymentRepository.save(payment);

        auditService.record(appId, "DEVELOPER", actorId, "REFUND_INITIATED", "PAYMENT_REFUND",
                refund.getId().toString(), Map.of("paymentId", payment.getId().toString(), "amount", refund.getAmount().toPlainString()));

        return new ReserveRefundResult(refund.getId(), false, null);
    }

    protected RefundResponse completeRefundGatewayCallInNewTx(UUID appId, UUID refundId, GatewayRefund gwRefund) {
        PaymentRefund refund = refundRepository.findByIdAndApplicationIdForUpdate(refundId, appId).orElseThrow();
        Payment payment = paymentRepository.findByIdAndApplicationIdForUpdate(refund.getPaymentId(), appId).orElseThrow();

        Instant now = Instant.now();
        if ("processed".equalsIgnoreCase(gwRefund.status())) {
            refund.markProcessed(gwRefund.providerRefundId(), now);
            payment.markRefunded(now);
            auditService.record(appId, "SYSTEM", "PAYMENT_GATEWAY", "REFUND_PROCESSED", "PAYMENT_REFUND",
                    refund.getId().toString(), Map.of("providerRefundId", gwRefund.providerRefundId()));
        } else {
            refund.markPending(gwRefund.providerRefundId(), now);
        }
        refundRepository.save(refund);
        paymentRepository.save(payment);
        return toResponse(refund, false);
    }

    protected void markRefundFailedInNewTx(UUID appId, UUID refundId, String reason) {
        refundRepository.findByIdAndApplicationIdForUpdate(refundId, appId).ifPresent(refund -> {
            if (refund.getStatus() != RefundStatus.PROCESSED) {
                refund.markFailed(reason, Instant.now());
                refundRepository.save(refund);
            }
        });
    }

    @Transactional
    public void handleRefundWebhook(String provider, String providerRefundId, boolean processed, String reason) {
        refundRepository.findByProviderAndProviderRefundIdForUpdate(provider, providerRefundId).ifPresent(refund -> {
            Payment payment = paymentRepository.findByIdAndApplicationIdForUpdate(
                    refund.getPaymentId(), refund.getApplicationId()
            ).orElseThrow();
            Instant now = Instant.now();
            if (processed) {
                if (refund.getStatus() != RefundStatus.PROCESSED) {
                    refund.markProcessed(providerRefundId, now);
                    payment.markRefunded(now);
                    refundRepository.save(refund);
                    paymentRepository.save(payment);
                }
            } else if (refund.getStatus() != RefundStatus.PROCESSED) {
                refund.markFailed(reason, now);
                refundRepository.save(refund);
            }
        });
    }

    @Transactional(readOnly = true)
    public List<RefundResponse> listRefunds(UUID developerId, UUID appId) {
        applicationService.getOwnedApplication(developerId, appId);
        return refundRepository.findByApplicationIdOrderByCreatedAtDesc(appId).stream()
                .map(r -> toResponse(r, false))
                .toList();
    }

    public static RefundResponse toResponse(PaymentRefund r, boolean duplicate) {
        return new RefundResponse(
                r.getId(),
                r.getPaymentId(),
                r.getProvider(),
                r.getProviderPaymentId(),
                r.getProviderRefundId(),
                r.getAmount(),
                r.getCurrency(),
                r.getStatus(),
                r.getReason(),
                r.getIdempotencyKey(),
                r.getCreatedAt(),
                r.getProcessedAt(),
                duplicate
        );
    }

    public record ReserveRefundResult(UUID refundId, boolean alreadyProcessed, RefundResponse snapshot) {}
}
