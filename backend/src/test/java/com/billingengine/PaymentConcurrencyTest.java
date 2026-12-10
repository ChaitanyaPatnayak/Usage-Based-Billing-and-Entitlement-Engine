package com.billingengine;

import com.billingengine.application.dto.ApplicationDtos.CreateApplicationRequest;
import com.billingengine.application.service.ApplicationService;
import com.billingengine.auth.dto.AuthDtos.DeveloperRegisterRequest;
import com.billingengine.auth.service.AuthService;
import com.billingengine.billing.dto.InvoiceDtos.GenerateInvoiceRequest;
import com.billingengine.billing.service.InvoiceCoordinator;
import com.billingengine.customer.dto.CustomerDtos.CreateCustomerRequest;
import com.billingengine.customer.service.CustomerService;
import com.billingengine.metering.dto.MetricDtos.CreateMetricRequest;
import com.billingengine.metering.entity.AggregationType;
import com.billingengine.metering.service.BillableMetricService;
import com.billingengine.payment.dto.PaymentDtos.CreateCheckoutRequest;
import com.billingengine.payment.dto.PaymentDtos.PaymentResponse;
import com.billingengine.payment.dto.PaymentDtos.VerifyPaymentRequest;
import com.billingengine.payment.entity.PaymentPurpose;
import com.billingengine.payment.gateway.LocalTestGatewayClient;
import com.billingengine.payment.repository.PaymentRepository;
import com.billingengine.payment.service.PaymentCheckoutService;
import com.billingengine.payment.service.WebhookService;
import com.billingengine.pricing.dto.PlanDtos.*;
import com.billingengine.pricing.entity.BillingInterval;
import com.billingengine.pricing.entity.BillingMode;
import com.billingengine.pricing.entity.PricingModel;
import com.billingengine.pricing.service.PlanService;
import com.billingengine.subscription.dto.SubscriptionDtos.AssignPlanRequest;
import com.billingengine.subscription.service.SubscriptionService;
import com.billingengine.wallet.repository.CreditWalletRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class PaymentConcurrencyTest {

    @Autowired private AuthService authService;
    @Autowired private ApplicationService applicationService;
    @Autowired private CustomerService customerService;
    @Autowired private BillableMetricService metricService;
    @Autowired private PlanService planService;
    @Autowired private SubscriptionService subscriptionService;
    @Autowired private InvoiceCoordinator invoiceCoordinator;
    @Autowired private PaymentCheckoutService checkoutService;
    @Autowired private WebhookService webhookService;
    @Autowired private LocalTestGatewayClient localGateway;
    @Autowired private CreditWalletRepository walletRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private ObjectMapper objectMapper;

    @Test
    void concurrentWebhookAndVerifySettlementsCreditWalletOnceAndInvoiceCheckoutDeduplicates() throws Exception {
        String sfx = UUID.randomUUID().toString().substring(0, 8);
        UUID devId = authService.registerDeveloper(
                new DeveloperRegisterRequest("pconc-" + sfx + "@example.com", "StrongPass123!", "P Conc")
        ).developer().id();
        UUID appId = applicationService.createApplication(
                devId, new CreateApplicationRequest("PConcApp", "pconc-" + sfx, "INR", "ROLL_TO_CURRENT_PERIOD", 30)
        ).id();
        UUID custId = customerService.createCustomer(devId, appId,
                new CreateCustomerRequest("pconc-cust", "PConc Cust", null, null)).id();

        // 1. Concurrent webhook + verify race for a single ₹75.00 top-up
        PaymentResponse topup = checkoutService.createCheckoutByDeveloper(
                devId, appId, custId,
                new CreateCheckoutRequest(PaymentPurpose.CREDIT_TOPUP, new BigDecimal("75.00"), null, "pconc-topup-" + sfx)
        );
        String orderId = topup.providerOrderId();
        String payId = "pay_conc_" + sfx;
        localGateway.registerCapturedPayment(payId, orderId, 7500L, "INR");
        String sig = localGateway.signCheckout(orderId, payId);

        byte[] rawWebhook = objectMapper.writeValueAsString(Map.of(
                "event", "payment.captured",
                "payload", Map.of("payment", Map.of("entity", Map.of(
                        "id", payId, "order_id", orderId, "amount", 7500L, "currency", "INR", "status", "captured"
                )))
        )).getBytes(StandardCharsets.UTF_8);
        String whSig = localGateway.signWebhook(rawWebhook);

        int threads = 12;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch ready1 = new CountDownLatch(threads);
            CountDownLatch start1 = new CountDownLatch(1);
            List<Future<?>> futures1 = new ArrayList<>();

            for (int i = 0; i < threads; i++) {
                final int idx = i;
                futures1.add(pool.submit(() -> {
                    ready1.countDown();
                    start1.await();
                    if (idx < 8) {
                        webhookService.handleRazorpayWebhook(rawWebhook, whSig, "evt_conc_" + sfx);
                    } else {
                        checkoutService.verifyByDeveloper(devId, appId, new VerifyPaymentRequest(orderId, payId, sig));
                    }
                    return null;
                }));
            }
            ready1.await(10, TimeUnit.SECONDS);
            start1.countDown();
            for (Future<?> f : futures1) f.get(15, TimeUnit.SECONDS);

            var wallet = walletRepository.findByApplicationIdAndCustomerId(appId, custId).orElseThrow();
            assertThat(wallet.getBalance()).isEqualByComparingTo("75.0000");

            // 2. Concurrent invoice checkout attempts for the same invoice -> only 1 active payment order created
            metricService.createMetric(devId, appId,
                    new CreateMetricRequest("api_requests", "API", AggregationType.SUM, "req"));
            UUID planId = planService.createPlan(devId, appId, new CreatePlanRequest(
                    "pconc-plan", "PConc Plan", BillingMode.POSTPAID, BillingInterval.MONTHLY, new BigDecimal("50.00"),
                    List.of(), List.of()
            )).id();
            subscriptionService.assignOrChangePlan(devId, appId, custId, new AssignPlanRequest(planId, null, false));
            UUID invoiceId = invoiceCoordinator.generateInvoice(devId, appId, custId,
                    new GenerateInvoiceRequest(null, null, null, true)).id();

            CountDownLatch ready2 = new CountDownLatch(6);
            CountDownLatch start2 = new CountDownLatch(1);
            List<Future<PaymentResponse>> futures2 = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                final int idx = i;
                futures2.add(pool.submit(() -> {
                    ready2.countDown();
                    start2.await();
                    return checkoutService.createCheckoutByDeveloper(devId, appId, custId,
                            new CreateCheckoutRequest(PaymentPurpose.INVOICE_SETTLEMENT, null, invoiceId, "inv-race-" + idx));
                }));
            }
            ready2.await(10, TimeUnit.SECONDS);
            start2.countDown();

            Set<UUID> paymentIds = new HashSet<>();
            for (Future<PaymentResponse> f : futures2) {
                paymentIds.add(f.get(15, TimeUnit.SECONDS).id());
            }
            assertThat(paymentIds).hasSize(1);
            assertThat(paymentRepository.findActiveForInvoice(appId, invoiceId)).isPresent();
        } finally {
            pool.shutdownNow();
        }
    }
}
