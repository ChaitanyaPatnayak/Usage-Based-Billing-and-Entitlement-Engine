package com.billingengine.payment.service;

import com.billingengine.application.entity.Application;
import com.billingengine.application.repository.ApplicationRepository;
import com.billingengine.application.service.ApplicationService;
import com.billingengine.audit.service.AuditService;
import com.billingengine.billing.entity.Invoice;
import com.billingengine.billing.entity.InvoiceStatus;
import com.billingengine.billing.entity.PaymentStatus;
import com.billingengine.billing.repository.InvoiceRepository;
import com.billingengine.common.exception.BillingException;
import com.billingengine.customer.entity.Customer;
import com.billingengine.customer.repository.CustomerRepository;
import com.billingengine.payment.dto.PaymentDtos.*;
import com.billingengine.payment.entity.*;
import com.billingengine.payment.gateway.PaymentGatewayClient;
import com.billingengine.payment.gateway.PaymentGatewayClient.GatewayOrder;
import com.billingengine.payment.gateway.PaymentGatewayClient.ProviderPaymentDetails;
import com.billingengine.payment.repository.PaymentAttemptRepository;
import com.billingengine.payment.repository.PaymentRefundRepository;
import com.billingengine.payment.repository.PaymentRepository;
import com.billingengine.payment.service.PaymentSettlementService.SettlementOutcome;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class PaymentCheckoutService {

    private final ApplicationService applicationService;
    private final ApplicationRepository applicationRepository;
    private final CustomerRepository customerRepository;
    private final InvoiceRepository invoiceRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentAttemptRepository attemptRepository;
    private final PaymentRefundRepository refundRepository;
    private final PaymentGatewayClient gatewayClient;
    private final PaymentSettlementService settlementService;
    private final PaymentRefundService refundService;
    private final AuditService auditService;
    private final TransactionTemplate requiresNewTx;
    private final int checkoutTtlMinutes;

    public PaymentCheckoutService(ApplicationService applicationService,
                                  ApplicationRepository applicationRepository,
                                  CustomerRepository customerRepository,
                                  InvoiceRepository invoiceRepository,
                                  PaymentRepository paymentRepository,
                                  PaymentAttemptRepository attemptRepository,
                                  PaymentRefundRepository refundRepository,
                                  PaymentGatewayClient gatewayClient,
                                  PaymentSettlementService settlementService,
                                  PaymentRefundService refundService,
                                  AuditService auditService,
                                  PlatformTransactionManager transactionManager,
                                  @Value("${app.payments.checkout-ttl-minutes:30}") int checkoutTtlMinutes) {
        this.applicationService = applicationService;
        this.applicationRepository = applicationRepository;
        this.customerRepository = customerRepository;
        this.invoiceRepository = invoiceRepository;
        this.paymentRepository = paymentRepository;
        this.attemptRepository = attemptRepository;
        this.refundRepository = refundRepository;
        this.gatewayClient = gatewayClient;
        this.settlementService = settlementService;
        this.refundService = refundService;
        this.auditService = auditService;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.checkoutTtlMinutes = checkoutTtlMinutes;
    }

    public PaymentResponse createCheckoutByDeveloper(UUID developerId, UUID appId, UUID customerId, CreateCheckoutRequest req) {
        applicationService.getOwnedApplication(developerId, appId);
        return createCheckout(appId, customerId, "DEVELOPER", developerId.toString(), req);
    }

    public PaymentResponse createCheckoutByCustomer(UUID appId, UUID customerId, CreateCheckoutRequest req) {
        return createCheckout(appId, customerId, "CUSTOMER", customerId.toString(), req);
    }

    /**
     * 3-step transaction-safe checkout:
     *   1. Short TX 1 reserves INITIATING row & marks invoice PENDING (no external calls).
     *   2. External Razorpay order creation runs with ZERO DB TX/locks held.
     *   3. Short TX 2 activates PENDING + providerOrderId, or cleans up FAILED_INIT & reverts invoice.
     */
    public PaymentResponse createCheckout(UUID appId, UUID customerId, String actorType, String actorId, CreateCheckoutRequest req) {
        CheckoutIntent intent;
        try {
            intent = requiresNewTx.execute(status -> reserveCheckoutIntentInNewTx(appId, customerId, req));
        } catch (DataIntegrityViolationException ex) {
            Payment existing = paymentRepository
                    .findByApplicationIdAndIdempotencyKey(appId, req.idempotencyKey().trim())
                    .or(() -> req.invoiceId() != null
                            ? paymentRepository.findActiveForInvoice(appId, req.invoiceId())
                            : Optional.empty())
                    .orElseThrow(() -> ex);
            if (existing.getStatus() == PaymentRecordStatus.INITIATING) {
                return reconcileInitiatingOrder(appId, existing.getId());
            }
            return buildResponse(existing, true);
        }

        if (intent.alreadyActivated()) {
            return intent.snapshot();
        }
        if (intent.needsReconciliation()) {
            return reconcileInitiatingOrder(appId, intent.paymentId());
        }

        GatewayOrder order;
        try {
            Map<String, String> notes = Map.of(
                    "applicationId", appId.toString(),
                    "customerId", customerId.toString(),
                    "paymentId", intent.paymentId().toString(),
                    "purpose", req.purpose().name()
            );
            order = gatewayClient.createOrder(
                    intent.paymentId().toString(),
                    PaymentAmountUtils.toPaise(intent.amount()),
                    intent.currency(),
                    notes
            );
        } catch (RuntimeException ex) {
            requiresNewTx.executeWithoutResult(status -> failInitiationInNewTx(appId, intent.paymentId(), ex.getMessage()));
            throw ex;
        }

        return requiresNewTx.execute(status -> activateOrderInNewTx(appId, intent.paymentId(), order.providerOrderId(), actorType, actorId));
    }

    /**
     * Reconciles an INITIATING order if DB activation crashed/timed out after Razorpay created the order.
     */
    public PaymentResponse reconcileInitiatingOrder(UUID appId, UUID paymentId) {
        Payment payment = paymentRepository.findByIdAndApplicationId(paymentId, appId)
                .orElseThrow(() -> BillingException.notFound("PAYMENT_NOT_FOUND", "Payment not found"));
        if (payment.getStatus() != PaymentRecordStatus.INITIATING) {
            return buildResponse(payment, false);
        }

        Optional<GatewayOrder> found = gatewayClient.findOrderByReceipt(payment.getId().toString());
        if (found.isPresent()) {
            return requiresNewTx.execute(status -> activateOrderInNewTx(appId, paymentId, found.get().providerOrderId(), "SYSTEM", "RECONCILER"));
        }
        return requiresNewTx.execute(status -> expireInitiatingInNewTx(appId, paymentId));
    }

    public PaymentResponse verifyByDeveloper(UUID developerId, UUID appId, VerifyPaymentRequest req) {
        applicationService.getOwnedApplication(developerId, appId);
        return verifyAndSettle(appId, null, "DEVELOPER", developerId.toString(), req);
    }

    public PaymentResponse verifyByCustomer(UUID appId, UUID customerId, VerifyPaymentRequest req) {
        return verifyAndSettle(appId, customerId, "CUSTOMER", customerId.toString(), req);
    }

    public PaymentResponse verifyAndSettle(UUID appId, UUID requiredCustomerId,
                                           String actorType, String actorId, VerifyPaymentRequest req) {
        if (!gatewayClient.verifyCheckoutSignature(req.providerOrderId(), req.providerPaymentId(), req.providerSignature())) {
            throw BillingException.unauthorized("INVALID_PAYMENT_SIGNATURE", "Payment signature verification failed");
        }

        // Fetch trusted provider-side payment details outside any DB transaction
        ProviderPaymentDetails details = gatewayClient.fetchPayment(req.providerPaymentId());

        Payment paymentCheck = paymentRepository.findByProviderAndProviderOrderIdAndApplicationId(
                gatewayClient.providerName(), req.providerOrderId(), appId
        ).orElseThrow(() -> BillingException.notFound("PAYMENT_ORDER_NOT_FOUND", "Payment order not found"));

        if (requiredCustomerId != null && !paymentCheck.getCustomerId().equals(requiredCustomerId)) {
            throw BillingException.forbidden("FORBIDDEN", "Payment does not belong to customer");
        }

        SettlementOutcome outcome = settlementService.settleCapturedPaymentInTx(
                gatewayClient.providerName(),
                details,
                "SYNC_VERIFY",
                null,
                actorType,
                actorId
        );

        if (outcome.pendingRefundId() != null) {
            try {
                refundService.executeRefundOutsideTx(outcome.applicationId(), outcome.pendingRefundId());
            } catch (RuntimeException ignored) {
                // Refund row remains INITIATING/FAILED for idempotent retry without failing settlement trace
            }
        }

        Payment updated = paymentRepository.findByIdAndApplicationId(outcome.paymentId(), appId).orElseThrow();
        return buildResponse(updated, outcome.duplicate());
    }

    @Transactional
    public PaymentResponse cancelCheckout(UUID appId, UUID requiredCustomerId, UUID paymentId, String actorType, String actorId) {
        Payment payment = paymentRepository.findByIdAndApplicationIdForUpdate(paymentId, appId)
                .orElseThrow(() -> BillingException.notFound("PAYMENT_NOT_FOUND", "Payment not found"));
        if (requiredCustomerId != null && !payment.getCustomerId().equals(requiredCustomerId)) {
            throw BillingException.forbidden("FORBIDDEN", "Payment does not belong to customer");
        }
        if (payment.getStatus() == PaymentRecordStatus.SUCCEEDED
                || payment.getStatus() == PaymentRecordStatus.REFUND_PENDING
                || payment.getStatus() == PaymentRecordStatus.REFUNDED) {
            throw BillingException.conflict("PAYMENT_ALREADY_SETTLED", "Cannot cancel a settled payment");
        }
        if (payment.getStatus() == PaymentRecordStatus.CANCELLED || payment.getStatus() == PaymentRecordStatus.EXPIRED) {
            return buildResponse(payment, true);
        }

        Instant now = Instant.now();
        payment.markCancelled(now);
        paymentRepository.save(payment);
        revertInvoiceToUnpaidIfEligible(payment);

        auditService.record(appId, actorType, actorId, "PAYMENT_CANCELLED", "PAYMENT",
                payment.getId().toString(), Map.of());
        return buildResponse(payment, false);
    }

    @Transactional(readOnly = true)
    public List<PaymentResponse> listPaymentsForDeveloper(UUID developerId, UUID appId, UUID customerId) {
        applicationService.getOwnedApplication(developerId, appId);
        List<Payment> payments = customerId != null
                ? paymentRepository.findByApplicationIdAndCustomerIdOrderByCreatedAtDesc(appId, customerId)
                : paymentRepository.findByApplicationIdOrderByCreatedAtDesc(appId);
        return payments.stream().map(p -> buildResponse(p, false)).toList();
    }

    @Transactional(readOnly = true)
    public PaymentResponse getPaymentForDeveloper(UUID developerId, UUID appId, UUID paymentId) {
        applicationService.getOwnedApplication(developerId, appId);
        Payment payment = paymentRepository.findByIdAndApplicationId(paymentId, appId)
                .orElseThrow(() -> BillingException.notFound("PAYMENT_NOT_FOUND", "Payment not found"));
        return buildResponse(payment, false);
    }

    @Transactional(readOnly = true)
    public List<PaymentResponse> listPaymentsForCustomer(UUID appId, UUID customerId) {
        return paymentRepository.findByApplicationIdAndCustomerIdOrderByCreatedAtDesc(appId, customerId)
                .stream().map(p -> buildResponse(p, false)).toList();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    protected CheckoutIntent reserveCheckoutIntentInNewTx(UUID appId, UUID customerId, CreateCheckoutRequest req) {
        Application app = applicationRepository.findById(appId)
                .orElseThrow(() -> BillingException.notFound("APPLICATION_NOT_FOUND", "Application not found"));
        Customer customer = customerRepository.findByIdAndApplicationId(customerId, appId)
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));

        String idempKey = req.idempotencyKey().trim();
        Optional<Payment> byIdemp = paymentRepository.findByApplicationIdAndIdempotencyKey(appId, idempKey);
        if (byIdemp.isPresent()) {
            Payment existing = byIdemp.get();
            if (!existing.getCustomerId().equals(customer.getId()) || existing.getPurpose() != req.purpose()) {
                throw BillingException.conflict("IDEMPOTENCY_CONFLICT", "Payment idempotencyKey used with different parameters");
            }
            if (existing.getStatus() == PaymentRecordStatus.INITIATING) {
                return new CheckoutIntent(existing.getId(), existing.getAmount(), existing.getCurrency(), false, true, null);
            }
            return new CheckoutIntent(existing.getId(), existing.getAmount(), existing.getCurrency(), true, false, buildResponse(existing, true));
        }

        BigDecimal amount;
        UUID invoiceId = null;
        if (req.purpose() == PaymentPurpose.CREDIT_TOPUP) {
            if (req.invoiceId() != null) {
                throw BillingException.badRequest("INVALID_CHECKOUT", "invoiceId must not be set for CREDIT_TOPUP");
            }
            amount = PaymentAmountUtils.validateAndNormalizeInr(req.amount());
        } else {
            if (req.invoiceId() == null) {
                throw BillingException.badRequest("MISSING_INVOICE_ID", "invoiceId is required for INVOICE_SETTLEMENT");
            }
            Invoice invoice = invoiceRepository.findByIdAndApplicationIdForUpdate(req.invoiceId(), appId)
                    .orElseThrow(() -> BillingException.notFound("INVOICE_NOT_FOUND", "Invoice not found"));
            if (!invoice.getCustomerId().equals(customer.getId())) {
                throw BillingException.forbidden("FORBIDDEN", "Invoice does not belong to customer");
            }
            if (invoice.getStatus() != InvoiceStatus.FINALIZED) {
                throw BillingException.conflict("INVOICE_NOT_FINALIZED", "Invoice must be FINALIZED before payment");
            }
            if (invoice.getPaymentStatus() == PaymentStatus.PAID) {
                throw BillingException.conflict("INVOICE_ALREADY_PAID", "Invoice is already paid");
            }

            Optional<Payment> activeInvPay = paymentRepository.findActiveForInvoice(appId, invoice.getId());
            if (activeInvPay.isPresent()) {
                Payment active = activeInvPay.get();
                if (active.getStatus() == PaymentRecordStatus.INITIATING) {
                    return new CheckoutIntent(active.getId(), active.getAmount(), active.getCurrency(), false, true, null);
                }
                return new CheckoutIntent(active.getId(), active.getAmount(), active.getCurrency(), true, false, buildResponse(active, true));
            }

            amount = PaymentAmountUtils.validateAndNormalizeInr(invoice.getTotalDue());
            invoiceId = invoice.getId();
            invoice.markPendingPayment();
            invoiceRepository.save(invoice);
        }

        Instant now = Instant.now();
        Payment payment = new Payment(
                UUID.randomUUID(),
                appId,
                customer.getId(),
                req.purpose(),
                invoiceId,
                gatewayClient.providerName(),
                amount,
                app.getCurrency(),
                idempKey,
                now.plus(checkoutTtlMinutes, ChronoUnit.MINUTES),
                now
        );
        paymentRepository.saveAndFlush(payment);

        return new CheckoutIntent(payment.getId(), amount, app.getCurrency(), false, false, null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    protected PaymentResponse activateOrderInNewTx(UUID appId, UUID paymentId, String providerOrderId, String actorType, String actorId) {
        Payment payment = paymentRepository.findByIdAndApplicationIdForUpdate(paymentId, appId).orElseThrow();
        if (payment.getStatus() == PaymentRecordStatus.INITIATING) {
            payment.activateOrder(providerOrderId, Instant.now());
            paymentRepository.save(payment);
            auditService.record(appId, actorType, actorId, "PAYMENT_ORDER_CREATED", "PAYMENT",
                    payment.getId().toString(), Map.of("providerOrderId", providerOrderId, "amount", payment.getAmount().toPlainString()));
        }
        return buildResponse(payment, false);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    protected void failInitiationInNewTx(UUID appId, UUID paymentId, String reason) {
        paymentRepository.findByIdAndApplicationIdForUpdate(paymentId, appId).ifPresent(payment -> {
            if (payment.getStatus() == PaymentRecordStatus.INITIATING) {
                payment.markFailedInit(reason, Instant.now());
                paymentRepository.save(payment);
                revertInvoiceToUnpaidIfEligible(payment);
            }
        });
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    protected PaymentResponse expireInitiatingInNewTx(UUID appId, UUID paymentId) {
        Payment payment = paymentRepository.findByIdAndApplicationIdForUpdate(paymentId, appId).orElseThrow();
        if (payment.getStatus() == PaymentRecordStatus.INITIATING) {
            payment.markExpired(Instant.now());
            paymentRepository.save(payment);
            revertInvoiceToUnpaidIfEligible(payment);
        }
        return buildResponse(payment, false);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean expireSingleOrderInNewTx(UUID paymentId, Instant now) {
        Optional<Payment> opt = paymentRepository.lockExpiredForUpdateSkipLocked(paymentId, now);
        if (opt.isEmpty()) {
            return false;
        }
        Payment payment = opt.get();
        payment.markExpired(now);
        paymentRepository.save(payment);
        revertInvoiceToUnpaidIfEligible(payment);
        return true;
    }

    private void revertInvoiceToUnpaidIfEligible(Payment payment) {
        if (payment.getInvoiceId() == null) {
            return;
        }
        invoiceRepository.findByIdAndApplicationIdForUpdate(payment.getInvoiceId(), payment.getApplicationId())
                .ifPresent(invoice -> {
                    if (invoice.getPaymentStatus() == PaymentStatus.PENDING
                            && paymentRepository.findActiveForInvoice(payment.getApplicationId(), invoice.getId()).isEmpty()) {
                        // Revert back to UNPAID by resetting via reflection-free domain method
                        revertInvoiceStatus(invoice);
                    }
                });
    }

    private void revertInvoiceStatus(Invoice invoice) {
        invoice.revertPendingToUnpaid();
        invoiceRepository.save(invoice);
    }

    public PaymentResponse buildResponse(Payment p, boolean duplicate) {
        List<PaymentAttemptResponse> attempts = attemptRepository.findByPaymentIdOrderByCreatedAtDesc(p.getId()).stream()
                .map(a -> new PaymentAttemptResponse(
                        a.getId(), a.getProviderPaymentId(), a.getStatus(),
                        a.getFailureCode(), a.getFailureReason(), a.getCreatedAt()))
                .toList();
        List<RefundResponse> refunds = refundRepository.findByPaymentIdOrderByCreatedAtDesc(p.getId()).stream()
                .map(r -> PaymentRefundService.toResponse(r, false))
                .toList();

        return new PaymentResponse(
                p.getId(),
                p.getApplicationId(),
                p.getCustomerId(),
                p.getPurpose(),
                p.getInvoiceId(),
                p.getProvider(),
                p.getProviderOrderId(),
                p.getSuccessfulProviderPaymentId(),
                gatewayClient.publicKeyId(),
                p.getAmount(),
                PaymentAmountUtils.toPaise(p.getAmount()),
                p.getCurrency(),
                p.getStatus(),
                p.getLastFailureReason(),
                p.getExpiresAt(),
                p.getCreatedAt(),
                attempts,
                refunds,
                duplicate
        );
    }

    public record CheckoutIntent(UUID paymentId, BigDecimal amount, String currency,
                                 boolean alreadyActivated, boolean needsReconciliation, PaymentResponse snapshot) {}
}
