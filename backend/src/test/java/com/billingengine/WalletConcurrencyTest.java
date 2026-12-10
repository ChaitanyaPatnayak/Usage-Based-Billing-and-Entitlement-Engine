package com.billingengine;

import com.billingengine.application.dto.ApplicationDtos.CreateApplicationRequest;
import com.billingengine.application.service.ApplicationService;
import com.billingengine.auth.dto.AuthDtos.DeveloperRegisterRequest;
import com.billingengine.auth.service.AuthService;
import com.billingengine.billing.dto.InvoiceDtos.GenerateInvoiceRequest;
import com.billingengine.billing.dto.InvoiceDtos.InvoiceResponse;
import com.billingengine.billing.service.InvoiceCoordinator;
import com.billingengine.common.exception.BillingException;
import com.billingengine.customer.dto.CustomerDtos.CreateCustomerRequest;
import com.billingengine.customer.service.CustomerService;
import com.billingengine.metering.dto.MetricDtos.CreateMetricRequest;
import com.billingengine.metering.entity.AggregationType;
import com.billingengine.metering.service.BillableMetricService;
import com.billingengine.pricing.dto.PlanDtos.*;
import com.billingengine.pricing.entity.BillingInterval;
import com.billingengine.pricing.entity.BillingMode;
import com.billingengine.pricing.entity.PricingModel;
import com.billingengine.pricing.service.PlanService;
import com.billingengine.quota.dto.QuotaDtos.AuthorizeAndConsumeRequest;
import com.billingengine.quota.service.QuotaEnforcementCoordinator;
import com.billingengine.subscription.dto.SubscriptionDtos.AssignPlanRequest;
import com.billingengine.subscription.service.SubscriptionService;
import com.billingengine.wallet.dto.WalletDtos.CreditWalletRequest;
import com.billingengine.wallet.dto.WalletDtos.WalletCreditResponse;
import com.billingengine.wallet.entity.WalletTxType;
import com.billingengine.wallet.repository.CreditWalletRepository;
import com.billingengine.wallet.service.WalletCoordinator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class WalletConcurrencyTest {

    @Autowired private AuthService authService;
    @Autowired private ApplicationService applicationService;
    @Autowired private CustomerService customerService;
    @Autowired private BillableMetricService metricService;
    @Autowired private PlanService planService;
    @Autowired private SubscriptionService subscriptionService;
    @Autowired private WalletCoordinator walletCoordinator;
    @Autowired private QuotaEnforcementCoordinator quotaCoordinator;
    @Autowired private CreditWalletRepository walletRepository;
    @Autowired private InvoiceCoordinator invoiceCoordinator;

    @Test
    void concurrentWalletDeductionsGrantsAndInvoiceGenerationRemainConsistent() throws Exception {
        String sfx = UUID.randomUUID().toString().substring(0, 8);
        UUID devId = authService.registerDeveloper(
                new DeveloperRegisterRequest("wconc-" + sfx + "@example.com", "StrongPass123!", "W Conc")
        ).developer().id();
        UUID appId = applicationService.createApplication(
                devId, new CreateApplicationRequest("WConcApp", "wconc-" + sfx, "INR", "ROLL_TO_CURRENT_PERIOD", 30)
        ).id();
        metricService.createMetric(devId, appId,
                new CreateMetricRequest("ai_requests", "AI Requests", AggregationType.SUM, "req"));

        UUID prepaidPlanId = planService.createPlan(devId, appId, new CreatePlanRequest(
                "pre2", "Prepaid 2", BillingMode.PREPAID, BillingInterval.MONTHLY, BigDecimal.ZERO,
                List.of(),
                List.of(new MetricPricingInput("ai_requests", PricingModel.PER_UNIT,
                        BigDecimal.ZERO, null, new BigDecimal("2.00"), List.of()))
        )).id();

        UUID postpaidPlanId = planService.createPlan(devId, appId, new CreatePlanRequest(
                "post1", "Postpaid 1", BillingMode.POSTPAID, BillingInterval.MONTHLY, new BigDecimal("99.00"),
                List.of(),
                List.of(new MetricPricingInput("ai_requests", PricingModel.PER_UNIT,
                        BigDecimal.ZERO, null, new BigDecimal("1.00"), List.of()))
        )).id();

        // 1. Overdraft prevention: Wallet has ₹10.00 (5 requests @ ₹2.00). 12 concurrent threads consume 1 each.
        UUID cust1Id = customerService.createCustomer(devId, appId,
                new CreateCustomerRequest("w-overdraft", "Overdraft Test", null, null)).id();
        subscriptionService.assignOrChangePlan(devId, appId, cust1Id, new AssignPlanRequest(prepaidPlanId, null, false));
        walletCoordinator.grantOrAdjustByDeveloper(devId, appId, cust1Id,
                new CreditWalletRequest(new BigDecimal("10.00"), WalletTxType.CREDIT_GRANT, null, "seed-10", "Seed"));

        int threads = 12;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch ready1 = new CountDownLatch(threads);
            CountDownLatch start1 = new CountDownLatch(1);
            AtomicInteger ok1 = new AtomicInteger();
            AtomicInteger fail1 = new AtomicInteger();
            List<Future<?>> f1 = new ArrayList<>();

            for (int i = 0; i < threads; i++) {
                final int idx = i;
                f1.add(pool.submit(() -> {
                    ready1.countDown();
                    start1.await();
                    try {
                        quotaCoordinator.authorizeAndConsume(appId, new AuthorizeAndConsumeRequest(
                                "w-overdraft", "ai_requests", BigDecimal.ONE, null, "wd-" + idx
                        ));
                        ok1.incrementAndGet();
                    } catch (BillingException ex) {
                        if ("INSUFFICIENT_CREDITS".equals(ex.getCode())) {
                            fail1.incrementAndGet();
                        } else {
                            throw ex;
                        }
                    }
                    return null;
                }));
            }
            ready1.await(10, TimeUnit.SECONDS);
            start1.countDown();
            for (Future<?> f : f1) f.get(15, TimeUnit.SECONDS);

            assertThat(ok1.get()).isEqualTo(5);
            assertThat(fail1.get()).isEqualTo(7);
            var w1 = walletRepository.findByApplicationIdAndCustomerId(appId, cust1Id).orElseThrow();
            assertThat(w1.getBalance()).isEqualByComparingTo("0.0000");

            // 2. Concurrent duplicate & distinct credit grants
            UUID cust2Id = customerService.createCustomer(devId, appId,
                    new CreateCustomerRequest("w-grants", "Grants Test", null, null)).id();

            CountDownLatch ready2 = new CountDownLatch(10);
            CountDownLatch start2 = new CountDownLatch(1);
            List<Future<WalletCreditResponse>> dupGrantFutures = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                dupGrantFutures.add(pool.submit(() -> {
                    ready2.countDown();
                    start2.await();
                    return walletCoordinator.grantOrAdjustByDeveloper(devId, appId, cust2Id,
                            new CreditWalletRequest(new BigDecimal("5.00"), WalletTxType.CREDIT_GRANT, null, "same-grant", "Dup"));
                }));
            }
            ready2.await(10, TimeUnit.SECONDS);
            start2.countDown();
            int grantNonDup = 0;
            for (Future<WalletCreditResponse> f : dupGrantFutures) {
                if (!f.get(15, TimeUnit.SECONDS).duplicate()) grantNonDup++;
            }
            assertThat(grantNonDup).isEqualTo(1);
            assertThat(walletRepository.findByApplicationIdAndCustomerId(appId, cust2Id).orElseThrow().getBalance())
                    .isEqualByComparingTo("5.0000");

            CountDownLatch ready3 = new CountDownLatch(10);
            CountDownLatch start3 = new CountDownLatch(1);
            List<Future<WalletCreditResponse>> distinctGrantFutures = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                final int idx = i;
                distinctGrantFutures.add(pool.submit(() -> {
                    ready3.countDown();
                    start3.await();
                    return walletCoordinator.grantOrAdjustByDeveloper(devId, appId, cust2Id,
                            new CreditWalletRequest(new BigDecimal("5.00"), WalletTxType.CREDIT_GRANT, null, "dist-grant-" + idx, "Add"));
                }));
            }
            ready3.await(10, TimeUnit.SECONDS);
            start3.countDown();
            for (Future<WalletCreditResponse> f : distinctGrantFutures) {
                assertThat(f.get(15, TimeUnit.SECONDS).duplicate()).isFalse();
            }
            assertThat(walletRepository.findByApplicationIdAndCustomerId(appId, cust2Id).orElseThrow().getBalance())
                    .isEqualByComparingTo("55.0000");

            // 3. Concurrent invoice generation for same customer & billing period -> exactly 1 created, 5 deduplicated
            UUID cust3Id = customerService.createCustomer(devId, appId,
                    new CreateCustomerRequest("inv-race", "Inv Race", null, null)).id();
            subscriptionService.assignOrChangePlan(devId, appId, cust3Id, new AssignPlanRequest(postpaidPlanId, null, false));
            quotaCoordinator.authorizeAndConsume(appId, new AuthorizeAndConsumeRequest(
                    "inv-race", "ai_requests", new BigDecimal("10"), null, "inv-use-1"
            ));

            CountDownLatch ready4 = new CountDownLatch(6);
            CountDownLatch start4 = new CountDownLatch(1);
            List<Future<InvoiceResponse>> invFutures = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                invFutures.add(pool.submit(() -> {
                    ready4.countDown();
                    start4.await();
                    return invoiceCoordinator.generateInvoice(devId, appId, cust3Id,
                            new GenerateInvoiceRequest(null, null, null, true));
                }));
            }
            ready4.await(10, TimeUnit.SECONDS);
            start4.countDown();

            Set<UUID> invoiceIds = new HashSet<>();
            int invCreated = 0;
            for (Future<InvoiceResponse> f : invFutures) {
                InvoiceResponse inv = f.get(15, TimeUnit.SECONDS);
                invoiceIds.add(inv.id());
                if (!inv.duplicate()) invCreated++;
            }
            assertThat(invCreated).isEqualTo(1);
            assertThat(invoiceIds).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
    }
}
