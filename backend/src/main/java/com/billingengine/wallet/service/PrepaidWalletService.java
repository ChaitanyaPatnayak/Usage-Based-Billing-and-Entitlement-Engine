package com.billingengine.wallet.service;

import com.billingengine.application.entity.Application;
import com.billingengine.application.repository.ApplicationRepository;
import com.billingengine.application.service.ApplicationService;
import com.billingengine.audit.service.AuditService;
import com.billingengine.common.exception.BillingException;
import com.billingengine.customer.entity.Customer;
import com.billingengine.customer.repository.CustomerRepository;
import com.billingengine.quota.service.PrepaidHoldPort;
import com.billingengine.wallet.dto.WalletDtos.*;
import com.billingengine.wallet.entity.CreditWallet;
import com.billingengine.wallet.entity.WalletTransaction;
import com.billingengine.wallet.entity.WalletTxDirection;
import com.billingengine.wallet.entity.WalletTxType;
import com.billingengine.wallet.repository.CreditWalletRepository;
import com.billingengine.wallet.repository.WalletTransactionRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class PrepaidWalletService implements PrepaidHoldPort {

    private final ApplicationRepository applicationRepository;
    private final ApplicationService applicationService;
    private final CustomerRepository customerRepository;
    private final CreditWalletRepository walletRepository;
    private final WalletTransactionRepository txRepository;
    private final AuditService auditService;

    public PrepaidWalletService(ApplicationRepository applicationRepository,
                                ApplicationService applicationService,
                                CustomerRepository customerRepository,
                                CreditWalletRepository walletRepository,
                                WalletTransactionRepository txRepository,
                                AuditService auditService) {
        this.applicationRepository = applicationRepository;
        this.applicationService = applicationService;
        this.customerRepository = customerRepository;
        this.walletRepository = walletRepository;
        this.txRepository = txRepository;
        this.auditService = auditService;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal debitDirect(UUID appId, UUID customerId, BigDecimal amount,
                                  String idempotencyKey, UUID referenceId, String description) {
        BigDecimal normalized = normalizeAmount(amount);
        CreditWallet wallet = ensureAndLockWallet(appId, customerId);
        if (normalized.compareTo(BigDecimal.ZERO) == 0) {
            return wallet.getBalance();
        }

        Instant now = Instant.now();
        if (!wallet.tryDebitDirect(normalized, now)) {
            throw BillingException.paymentRequired("INSUFFICIENT_CREDITS",
                    "Insufficient prepaid credits (available: " + wallet.getAvailableBalance() + ", required: " + normalized + ")");
        }
        walletRepository.save(wallet);

        txRepository.saveAndFlush(new WalletTransaction(
                UUID.randomUUID(),
                appId,
                wallet.getId(),
                WalletTxType.USAGE_DEBIT,
                WalletTxDirection.DEBIT,
                normalized,
                wallet.getBalance(),
                "usage-debit:" + idempotencyKey,
                "USAGE_EVENT",
                referenceId,
                description,
                now
        ));

        return wallet.getBalance();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal creditPurchaseInCurrentTx(UUID appId, UUID customerId, BigDecimal amount,
                                                String idempotencyKey, UUID paymentId, String description,
                                                String actorType, String actorId) {
        String key = idempotencyKey.trim();
        var existingTxOpt = txRepository.findByApplicationIdAndIdempotencyKey(appId, key);
        if (existingTxOpt.isPresent()) {
            return existingTxOpt.get().getBalanceAfter();
        }
        BigDecimal normalized = normalizeAmount(amount);
        if (normalized.compareTo(BigDecimal.ZERO) <= 0) {
            throw BillingException.badRequest("INVALID_AMOUNT", "Credit purchase amount must be positive");
        }
        CreditWallet wallet = ensureAndLockWallet(appId, customerId);
        Instant now = Instant.now();
        wallet.credit(normalized, now);
        walletRepository.save(wallet);

        txRepository.saveAndFlush(new WalletTransaction(
                UUID.randomUUID(),
                appId,
                wallet.getId(),
                WalletTxType.CREDIT_PURCHASE,
                WalletTxDirection.CREDIT,
                normalized,
                wallet.getBalance(),
                key,
                "PAYMENT",
                paymentId,
                description,
                now
        ));

        auditService.record(
                appId,
                actorType,
                actorId,
                "WALLET_CREDIT_PURCHASE",
                "CREDIT_WALLET",
                wallet.getId().toString(),
                Map.of("amount", normalized.toPlainString(), "balanceAfter", wallet.getBalance().toPlainString(), "paymentId", paymentId.toString())
        );

        return wallet.getBalance();
    }
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public WalletHoldResult reserveCredits(UUID appId, UUID customerId, BigDecimal amount) {
        BigDecimal normalized = normalizeAmount(amount);
        CreditWallet wallet = ensureAndLockWallet(appId, customerId);
        if (normalized.compareTo(BigDecimal.ZERO) > 0) {
            Instant now = Instant.now();
            if (!wallet.tryReserve(normalized, now)) {
                throw BillingException.paymentRequired("INSUFFICIENT_CREDITS",
                        "Insufficient prepaid credits to reserve " + normalized + " (available: " + wallet.getAvailableBalance() + ")");
            }
            walletRepository.save(wallet);
        }
        return new WalletHoldResult(wallet.getId(), wallet.getBalance());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal commitReservedCredits(UUID appId, UUID customerId, BigDecimal reservedAmount,
                                            BigDecimal actualAmount, String idempotencyKey,
                                            UUID referenceId, String description) {
        BigDecimal normReserved = normalizeAmount(reservedAmount);
        BigDecimal normActual = normalizeAmount(actualAmount);
        CreditWallet wallet = ensureAndLockWallet(appId, customerId);

        Instant now = Instant.now();
        if (!wallet.tryCommitReservation(normReserved, normActual, now)) {
            throw BillingException.paymentRequired("INSUFFICIENT_CREDITS_ON_COMMIT",
                    "Insufficient credits to commit actual cost " + normActual + "; reservation preserved until release or expiration");
        }
        walletRepository.save(wallet);

        if (normActual.compareTo(BigDecimal.ZERO) > 0) {
            txRepository.saveAndFlush(new WalletTransaction(
                    UUID.randomUUID(),
                    appId,
                    wallet.getId(),
                    WalletTxType.USAGE_DEBIT,
                    WalletTxDirection.DEBIT,
                    normActual,
                    wallet.getBalance(),
                    "res-debit:" + idempotencyKey,
                    "USAGE_EVENT",
                    referenceId,
                    description,
                    now
            ));
        }

        return wallet.getBalance();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseReservedCredits(UUID appId, UUID customerId, BigDecimal reservedAmount) {
        BigDecimal normReserved = normalizeAmount(reservedAmount);
        if (normReserved.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        walletRepository.findForUpdate(appId, customerId).ifPresent(wallet -> {
            wallet.releaseReservation(normReserved, Instant.now());
            walletRepository.save(wallet);
        });
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public WalletCreditResponse applyWalletEntryInNewTx(UUID appId, UUID customerId, String actorType, String actorId,
                                                        CreditWalletRequest req, String referenceType, UUID referenceId) {
        Customer customer = customerRepository.findByIdAndApplicationId(customerId, appId)
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));

        WalletTxType txType = req.txType() != null ? req.txType() : WalletTxType.CREDIT_GRANT;
        if (txType == WalletTxType.USAGE_DEBIT) {
            throw BillingException.badRequest("INVALID_TX_TYPE", "USAGE_DEBIT entries are created only by usage consumption");
        }
        WalletTxDirection direction;
        try {
            direction = txType.resolveDirection(req.direction());
        } catch (IllegalArgumentException ex) {
            throw BillingException.badRequest("MISSING_DIRECTION", ex.getMessage());
        }

        BigDecimal amount = req.amount().setScale(4, RoundingMode.HALF_UP);
        String idempKey = req.idempotencyKey().trim();

        var existingTxOpt = txRepository.findByApplicationIdAndIdempotencyKey(appId, idempKey);
        if (existingTxOpt.isPresent()) {
            CreditWallet wallet = walletRepository.findByApplicationIdAndCustomerId(appId, customer.getId()).orElseThrow();
            return verifyAndBuildDuplicate(wallet, existingTxOpt.get(), txType, direction, amount);
        }

        CreditWallet wallet = ensureAndLockWallet(appId, customer.getId());
        Instant now = Instant.now();

        if (direction == WalletTxDirection.CREDIT) {
            wallet.credit(amount, now);
        } else {
            if (!wallet.tryDebitDirect(amount, now)) {
                throw BillingException.paymentRequired("INSUFFICIENT_CREDITS",
                        "Insufficient available credits for debit adjustment");
            }
        }
        walletRepository.save(wallet);

        WalletTransaction tx = new WalletTransaction(
                UUID.randomUUID(),
                appId,
                wallet.getId(),
                txType,
                direction,
                amount,
                wallet.getBalance(),
                idempKey,
                referenceType,
                referenceId,
                req.description(),
                now
        );
        txRepository.saveAndFlush(tx);

        auditService.record(
                appId,
                actorType,
                actorId,
                "WALLET_" + txType.name(),
                "CREDIT_WALLET",
                wallet.getId().toString(),
                Map.of("direction", direction.name(), "amount", amount.toPlainString(), "balanceAfter", wallet.getBalance().toPlainString())
        );

        return new WalletCreditResponse(
                wallet.getId(),
                customer.getId(),
                wallet.getCurrency(),
                wallet.getBalance(),
                wallet.getReservedBalance(),
                wallet.getAvailableBalance(),
                toTxResponse(tx),
                false
        );
    }

    @Transactional(readOnly = true)
    public WalletCreditResponse findDuplicateEntryAfterConflict(UUID appId, UUID customerId, CreditWalletRequest req) {
        CreditWallet wallet = walletRepository.findByApplicationIdAndCustomerId(appId, customerId)
                .orElseThrow(() -> BillingException.notFound("WALLET_NOT_FOUND", "Wallet not found"));
        WalletTransaction existing = txRepository.findByApplicationIdAndIdempotencyKey(appId, req.idempotencyKey().trim())
                .orElseThrow(() -> BillingException.conflict("IDEMPOTENCY_CONFLICT", "Conflicting wallet transaction"));

        WalletTxType txType = req.txType() != null ? req.txType() : WalletTxType.CREDIT_GRANT;
        WalletTxDirection direction = txType.resolveDirection(req.direction());
        return verifyAndBuildDuplicate(wallet, existing, txType, direction, req.amount().setScale(4, RoundingMode.HALF_UP));
    }

    @Transactional(readOnly = true)
    public WalletSummaryResponse getWalletForDeveloper(UUID developerId, UUID appId, UUID customerId, int page, int size) {
        applicationService.getOwnedApplication(developerId, appId);
        customerRepository.findByIdAndApplicationId(customerId, appId)
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));
        return buildSummary(appId, customerId, page, size);
    }

    @Transactional(readOnly = true)
    public WalletSummaryResponse getWalletForCustomerPortal(UUID appId, UUID customerId, int page, int size) {
        return buildSummary(appId, customerId, page, size);
    }

    @Transactional(readOnly = true)
    public WalletSummaryResponse getWalletForSdk(UUID appId, String externalCustomerId, int page, int size) {
        Customer customer = customerRepository.findByApplicationIdAndExternalCustomerId(appId, externalCustomerId.trim())
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));
        return buildSummary(appId, customer.getId(), page, size);
    }

    private WalletSummaryResponse buildSummary(UUID appId, UUID customerId, int page, int size) {
        int boundedPage = Math.max(page, 0);
        int boundedSize = Math.min(Math.max(size, 1), 100);
        Optional<CreditWallet> walletOpt = walletRepository.findByApplicationIdAndCustomerId(appId, customerId);
        if (walletOpt.isEmpty()) {
            Application app = applicationRepository.findById(appId).orElseThrow();
            BigDecimal zero = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
            return new WalletSummaryResponse(null, customerId, app.getCurrency(), zero, zero, zero, List.of(), boundedPage, boundedSize, 0);
        }
        CreditWallet wallet = walletOpt.get();
        Page<WalletTransaction> txPage = txRepository.findByWalletIdOrderByCreatedAtDesc(wallet.getId(), PageRequest.of(boundedPage, boundedSize));
        return new WalletSummaryResponse(
                wallet.getId(),
                customerId,
                wallet.getCurrency(),
                wallet.getBalance(),
                wallet.getReservedBalance(),
                wallet.getAvailableBalance(),
                txPage.getContent().stream().map(this::toTxResponse).toList(),
                txPage.getNumber(),
                txPage.getSize(),
                txPage.getTotalElements()
        );
    }

    private CreditWallet ensureAndLockWallet(UUID appId, UUID customerId) {
        Application app = applicationRepository.findById(appId)
                .orElseThrow(() -> BillingException.notFound("APPLICATION_NOT_FOUND", "Application not found"));
        walletRepository.insertIfAbsent(UUID.randomUUID(), appId, customerId, app.getCurrency());
        return walletRepository.findForUpdate(appId, customerId)
                .orElseThrow(() -> new IllegalStateException("Wallet missing after insertIfAbsent"));
    }

    private WalletCreditResponse verifyAndBuildDuplicate(CreditWallet wallet, WalletTransaction existing,
                                                         WalletTxType txType, WalletTxDirection direction,
                                                         BigDecimal requestedAmount) {
        boolean same = existing.getWalletId().equals(wallet.getId())
                && existing.getTxType() == txType
                && existing.getDirection() == direction
                && existing.getAmount().compareTo(requestedAmount) == 0;
        if (!same) {
            throw BillingException.conflict("IDEMPOTENCY_CONFLICT",
                    "Wallet idempotency key already used with a different payload");
        }
        return new WalletCreditResponse(
                wallet.getId(),
                wallet.getCustomerId(),
                wallet.getCurrency(),
                wallet.getBalance(),
                wallet.getReservedBalance(),
                wallet.getAvailableBalance(),
                toTxResponse(existing),
                true
        );
    }

    private WalletTransactionResponse toTxResponse(WalletTransaction tx) {
        return new WalletTransactionResponse(
                tx.getId(),
                tx.getWalletId(),
                tx.getTxType(),
                tx.getDirection(),
                tx.getAmount(),
                tx.getBalanceAfter(),
                tx.getIdempotencyKey(),
                tx.getReferenceType(),
                tx.getReferenceId(),
                tx.getDescription(),
                tx.getCreatedAt()
        );
    }

    private BigDecimal normalizeAmount(BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        }
        return amount.setScale(4, RoundingMode.HALF_UP);
    }
}
