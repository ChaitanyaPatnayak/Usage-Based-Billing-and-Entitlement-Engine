package com.billingengine.payment.service;

import com.billingengine.audit.service.AuditService;
import com.billingengine.billing.entity.Invoice;
import com.billingengine.billing.entity.InvoiceStatus;
import com.billingengine.billing.entity.PaymentStatus;
import com.billingengine.billing.repository.InvoiceRepository;
import com.billingengine.common.exception.BillingException;
import com.billingengine.payment.entity.*;
import com.billingengine.payment.gateway.PaymentGatewayClient;
import com.billingengine.payment.gateway.PaymentGatewayClient.ProviderPaymentDetails;
import com.billingengine.payment.repository.PaymentAttemptRepository;
import com.billingengine.payment.repository.PaymentRefundRepository;
import com.billingengine.payment.repository.PaymentRepository;
import com.billingengine.wallet.dto.WalletDtos.CreditWalletRequest;
import com.billingengine.wallet.entity.WalletTxDirection;
import com.billingengine.wallet.entity.WalletTxType;
import com.billingengine.wallet.service.PrepaidWalletService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Service
public class PaymentSettlementService {

    private final PaymentRepository paymentRepository;
    private final PaymentAttemptRepository attemptRepository;
    private final PaymentRefundRepository refundRepository;
    private final InvoiceRepository invoiceRepository;
    private final PrepaidWalletService walletService;
    private final AuditService auditService;

    public PaymentSettlementService(PaymentRepository paymentRepository,
                                    PaymentAttemptRepository attemptRepository,
                                    PaymentRefundRepository refundRepository,
                                    InvoiceRepository invoiceRepository,
                                    PrepaidWalletService walletService,
                                    AuditService auditService) {
        this.paymentRepository = paymentRepository;
        this.attemptRepository = attemptRepository;
        this.refundRepository = refundRepository;
        this.invoiceRepository = invoiceRepository;
        this.walletService = walletService;
        this.auditService = auditService;
    }

    /**
     * Validates trusted provider payment details against the internal payment record and settles
     * wallet or invoice atomically. Detects double-invoice payments and queues a real gateway refund.
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public SettlementOutcome settleCapturedPaymentInTx(String provider,
                                                       ProviderPaymentDetails details,
                                                       String source,
                                                       String rawEventId,
                                                       String actorType,
                                                       String actorId) {
        Payment payment = paymentRepository.findByProviderAndOrderIdForUpdate(provider, details.providerOrderId())
                .orElseThrow(() -> BillingException.notFound("PAYMENT_ORDER_NOT_FOUND",
                        "No payment found for order " + details.providerOrderId()));

        validateProviderPaymentMatches(payment, details);

        if (payment.getStatus() == PaymentRecordStatus.SUCCEEDED
                || payment.getStatus() == PaymentRecordStatus.REFUND_PENDING
                || payment.getStatus() == PaymentRecordStatus.REFUNDED) {
            return new SettlementOutcome(payment.getId(), payment.getApplicationId(), true, null);
        }

        Instant now = Instant.now();
        recordAttemptIfAbsent(payment, details.providerPaymentId(), PaymentAttemptStatus.SUCCEEDED, null, null, rawEventId, now);

        if (payment.getPurpose() == PaymentPurpose.CREDIT_TOPUP) {
            payment.markSucceeded(details.providerPaymentId(), now);
            paymentRepository.save(payment);

            walletService.creditPurchaseInCurrentTx(
                    payment.getApplicationId(),
                    payment.getCustomerId(),
                    payment.getAmount(),
                    "pay-topup:" + payment.getId(),
                    payment.getId(),
                    "Prepaid credit purchase via " + provider,
                    actorType,
                    actorId
            );

            auditService.record(payment.getApplicationId(), actorType, actorId, "PAYMENT_SUCCEEDED",
                    "PAYMENT", payment.getId().toString(),
                    Map.of("purpose", "CREDIT_TOPUP", "source", source, "providerPaymentId", details.providerPaymentId()));
            return new SettlementOutcome(payment.getId(), payment.getApplicationId(), false, null);
        }

        // INVOICE_SETTLEMENT
        Invoice invoice = invoiceRepository.findByIdAndApplicationIdForUpdate(payment.getInvoiceId(), payment.getApplicationId())
                .orElseThrow(() -> BillingException.notFound("INVOICE_NOT_FOUND", "Linked invoice not found"));

        if (invoice.getStatus() != InvoiceStatus.FINALIZED) {
            throw BillingException.conflict("INVOICE_NOT_FINALIZED", "Invoice is not finalized");
        }

        if (invoice.getPaymentStatus() == PaymentStatus.PAID) {
            // Double-payment collision: another order already settled this invoice!
            String refundIdempKey = "dup-invoice-refund:" + payment.getId() + ":" + details.providerPaymentId();
            var existingRefund = refundRepository.findByApplicationIdAndIdempotencyKey(payment.getApplicationId(), refundIdempKey);
            UUID refundId;
            if (existingRefund.isPresent()) {
                refundId = existingRefund.get().getId();
            } else {
                PaymentRefund refund = new PaymentRefund(
                        UUID.randomUUID(),
                        payment.getApplicationId(),
                        payment.getId(),
                        payment.getProvider(),
                        details.providerPaymentId(),
                        payment.getAmount(),
                        payment.getCurrency(),
                        "Duplicate payment captured after invoice already settled",
                        refundIdempKey,
                        now
                );
                refundRepository.saveAndFlush(refund);
                refundId = refund.getId();
            }

            payment.markRefundPending(details.providerPaymentId(), "DUPLICATE_INVOICE_PAYMENT_DETECTED", now);
            paymentRepository.save(payment);

            auditService.record(payment.getApplicationId(), "SYSTEM", source, "DUPLICATE_PAYMENT_REFUND_REQUIRED",
                    "PAYMENT", payment.getId().toString(),
                    Map.of("invoiceId", invoice.getId().toString(), "providerPaymentId", details.providerPaymentId(), "refundId", refundId.toString()));

            return new SettlementOutcome(payment.getId(), payment.getApplicationId(), false, refundId);
        }

        payment.markSucceeded(details.providerPaymentId(), now);
        paymentRepository.save(payment);
        invoice.markPaid(now);
        invoiceRepository.save(invoice);

        auditService.record(payment.getApplicationId(), actorType, actorId, "PAYMENT_SUCCEEDED",
                "PAYMENT", payment.getId().toString(),
                Map.of("purpose", "INVOICE_SETTLEMENT", "invoiceId", invoice.getId().toString(), "source", source));
        return new SettlementOutcome(payment.getId(), payment.getApplicationId(), false, null);
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void recordFailedAttemptInTx(String provider, String providerOrderId, String providerPaymentId,
                                        String failureCode, String failureReason, String rawEventId) {
        if (providerOrderId == null || providerOrderId.isBlank()) {
            return;
        }
        paymentRepository.findByProviderAndOrderIdForUpdate(provider, providerOrderId).ifPresent(payment -> {
            if (payment.getStatus() == PaymentRecordStatus.SUCCEEDED
                    || payment.getStatus() == PaymentRecordStatus.REFUND_PENDING
                    || payment.getStatus() == PaymentRecordStatus.REFUNDED) {
                return;
            }
            Instant now = Instant.now();
            if (providerPaymentId != null && !providerPaymentId.isBlank()) {
                recordAttemptIfAbsent(payment, providerPaymentId, PaymentAttemptStatus.FAILED, failureCode, failureReason, rawEventId, now);
            }
            payment.markAttemptFailed(failureReason != null ? failureReason : failureCode, now);
            paymentRepository.save(payment);
        });
    }

    private void validateProviderPaymentMatches(Payment payment, ProviderPaymentDetails details) {
        if (details.providerOrderId() == null || !details.providerOrderId().equals(payment.getProviderOrderId())) {
            throw BillingException.badRequest("PAYMENT_ORDER_MISMATCH",
                    "Provider payment order_id does not match expected payment order");
        }
        long expectedPaise = PaymentAmountUtils.toPaise(payment.getAmount());
        if (details.amountInPaise() != expectedPaise) {
            throw BillingException.badRequest("PAYMENT_AMOUNT_MISMATCH",
                    "Provider payment amount (" + details.amountInPaise() + ") does not match expected (" + expectedPaise + ")");
        }
        if (details.currency() == null || !details.currency().equalsIgnoreCase(payment.getCurrency())) {
            throw BillingException.badRequest("PAYMENT_CURRENCY_MISMATCH",
                    "Provider payment currency does not match expected (" + payment.getCurrency() + ")");
        }
        if (!"captured".equalsIgnoreCase(details.status())) {
            throw BillingException.conflict("PAYMENT_NOT_CAPTURED",
                    "Provider payment status is '" + details.status() + "', expected 'captured'");
        }
    }

    private void recordAttemptIfAbsent(Payment payment, String providerPaymentId, PaymentAttemptStatus status,
                                       String failureCode, String failureReason, String rawEventId, Instant now) {
        if (attemptRepository.findByProviderAndProviderPaymentId(payment.getProvider(), providerPaymentId).isPresent()) {
            return;
        }
        attemptRepository.save(new PaymentAttempt(
                UUID.randomUUID(),
                payment.getApplicationId(),
                payment.getId(),
                payment.getProvider(),
                providerPaymentId,
                status,
                failureCode,
                failureReason,
                rawEventId,
                now
        ));
    }

    public record SettlementOutcome(UUID paymentId, UUID applicationId, boolean duplicate, UUID pendingRefundId) {}
}
