package com.billingengine;

import com.billingengine.application.dto.ApplicationDtos.CreateApplicationRequest;
import com.billingengine.application.service.ApplicationService;
import com.billingengine.auth.dto.AuthDtos.DeveloperRegisterRequest;
import com.billingengine.auth.service.AuthService;
import com.billingengine.common.exception.BillingException;
import com.billingengine.customer.dto.CustomerDtos.CreateCustomerRequest;
import com.billingengine.customer.service.CustomerService;
import com.billingengine.event.repository.UsageAggregateRepository;
import com.billingengine.metering.dto.MetricDtos.CreateMetricRequest;
import com.billingengine.metering.entity.AggregationType;
import com.billingengine.metering.service.BillableMetricService;
import com.billingengine.pricing.dto.PlanDtos.*;
import com.billingengine.pricing.entity.BillingInterval;
import com.billingengine.pricing.entity.BillingMode;
import com.billingengine.pricing.entity.PricingModel;
import com.billingengine.pricing.service.PlanService;
import com.billingengine.quota.dto.QuotaDtos.*;
import com.billingengine.quota.service.QuotaEnforcementCoordinator;
import com.billingengine.quota.service.ReservationCoordinator;
import com.billingengine.quota.service.ReservationExpirationSweeper;
import com.billingengine.subscription.dto.SubscriptionDtos.AssignPlanRequest;
import com.billingengine.subscription.service.SubscriptionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class QuotaConcurrencyTest {

    @Autowired private AuthService authService;
    @Autowired private ApplicationService applicationService;
    @Autowired private CustomerService customerService;
    @Autowired private BillableMetricService metricService;
    @Autowired private PlanService planService;
    @Autowired private SubscriptionService subscriptionService;
    @Autowired private QuotaEnforcementCoordinator quotaCoordinator;
    @Autowired private ReservationCoordinator reservationCoordinator;
    @Autowired private ReservationExpirationSweeper sweeper;
    @Autowired private UsageAggregateRepository aggregateRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    void lastRemainingUnitConcurrencyAndConcurrentReservationsAndCommitSweeperRace() throws Exception {
        String sfx = UUID.randomUUID().toString().substring(0, 8);
        UUID devId = authService.registerDeveloper(
                new DeveloperRegisterRequest("qconc-" + sfx + "@example.com", "StrongPass123!", "Q Conc")
        ).developer().id();
        UUID appId = applicationService.createApplication(
                devId, new CreateApplicationRequest("QConcApp", "qconc-" + sfx, "INR", "ROLL_TO_CURRENT_PERIOD", 30)
        ).id();
        metricService.createMetric(devId, appId,
                new CreateMetricRequest("api_requests", "API Requests", AggregationType.SUM, "req"));

        UUID planId = planService.createPlan(devId, appId, new CreatePlanRequest(
                "limit5", "Limit 5", BillingMode.POSTPAID, BillingInterval.MONTHLY, BigDecimal.ZERO,
                List.of(new FeatureInput("basic", "Basic", true)),
                List.of(new MetricPricingInput("api_requests", PricingModel.INCLUDED_WITH_OVERAGE,
                        new BigDecimal("5"), new BigDecimal("5"), BigDecimal.ZERO, List.of()))
        )).id();

        // Scenario 1: Customer has 4 used -> 1 remaining. 10 simultaneous threads compete for the last unit.
        UUID cust1Id = customerService.createCustomer(devId, appId,
                new CreateCustomerRequest("cust-last1", "Last One", null, null)).id();
        subscriptionService.assignOrChangePlan(devId, appId, cust1Id, new AssignPlanRequest(planId, null, false));
        for (int i = 1; i <= 4; i++) {
            quotaCoordinator.authorizeAndConsume(appId, new AuthorizeAndConsumeRequest(
                    "cust-last1", "api_requests", BigDecimal.ONE, "basic", "pre-" + i
            ));
        }

        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch ready1 = new CountDownLatch(threads);
            CountDownLatch start1 = new CountDownLatch(1);
            AtomicInteger succeeded1 = new AtomicInteger();
            AtomicInteger rejected1 = new AtomicInteger();

            List<Future<?>> futures1 = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                futures1.add(pool.submit(() -> {
                    ready1.countDown();
                    start1.await();
                    try {
                        quotaCoordinator.authorizeAndConsume(appId, new AuthorizeAndConsumeRequest(
                                "cust-last1", "api_requests", BigDecimal.ONE, "basic", "race-" + idx
                        ));
                        succeeded1.incrementAndGet();
                    } catch (BillingException ex) {
                        if ("QUOTA_EXCEEDED".equals(ex.getCode())) {
                            rejected1.incrementAndGet();
                        } else {
                            throw ex;
                        }
                    }
                    return null;
                }));
            }
            ready1.await(10, TimeUnit.SECONDS);
            start1.countDown();
            for (Future<?> f : futures1) {
                f.get(15, TimeUnit.SECONDS);
            }

            assertThat(succeeded1.get()).isEqualTo(1);
            assertThat(rejected1.get()).isEqualTo(threads - 1);
            var agg1 = aggregateRepository.findByApplicationIdAndCustomerIdOrderByPeriodStartDesc(appId, cust1Id).get(0);
            assertThat(agg1.getTotalQuantity()).isEqualByComparingTo("5.0000");

            // Scenario 2: 10 threads simultaneously reserve 2 units each against hard limit 5 -> at most 2 succeed (4 reserved)
            UUID cust2Id = customerService.createCustomer(devId, appId,
                    new CreateCustomerRequest("cust-res-race", "Res Race", null, null)).id();
            subscriptionService.assignOrChangePlan(devId, appId, cust2Id, new AssignPlanRequest(planId, null, false));

            CountDownLatch ready2 = new CountDownLatch(threads);
            CountDownLatch start2 = new CountDownLatch(1);
            AtomicInteger resSucceeded = new AtomicInteger();
            AtomicInteger resRejected = new AtomicInteger();
            List<Future<?>> futures2 = new ArrayList<>();

            for (int i = 0; i < threads; i++) {
                final int idx = i;
                futures2.add(pool.submit(() -> {
                    ready2.countDown();
                    start2.await();
                    try {
                        reservationCoordinator.reserve(appId, new CreateReservationRequest(
                                "cust-res-race", "api_requests", new BigDecimal("2"), "basic", "r-race-" + idx, 300
                        ));
                        resSucceeded.incrementAndGet();
                    } catch (BillingException ex) {
                        if ("QUOTA_EXCEEDED".equals(ex.getCode())) {
                            resRejected.incrementAndGet();
                        } else {
                            throw ex;
                        }
                    }
                    return null;
                }));
            }
            ready2.await(10, TimeUnit.SECONDS);
            start2.countDown();
            for (Future<?> f : futures2) {
                f.get(15, TimeUnit.SECONDS);
            }

            assertThat(resSucceeded.get()).isEqualTo(2);
            assertThat(resRejected.get()).isEqualTo(threads - 2);
            var agg2 = aggregateRepository.findByApplicationIdAndCustomerIdOrderByPeriodStartDesc(appId, cust2Id).get(0);
            assertThat(agg2.getReservedQuantity()).isEqualByComparingTo("4.0000");

            // Scenario 3: Concurrent commit vs. expiration sweeper race -> no negative reservedQuantity or double-release
            UUID cust3Id = customerService.createCustomer(devId, appId,
                    new CreateCustomerRequest("cust-sweep-race", "Sweep Race", null, null)).id();
            subscriptionService.assignOrChangePlan(devId, appId, cust3Id, new AssignPlanRequest(planId, null, false));

            UUID resId = reservationCoordinator.reserve(appId, new CreateReservationRequest(
                    "cust-sweep-race", "api_requests", new BigDecimal("3"), "basic", "sweep-race-" + sfx, 300
            )).reservationId();
            jdbcTemplate.update("UPDATE usage_reservations SET expires_at = now() - interval '1 second' WHERE id = ?", resId);

            CountDownLatch ready3 = new CountDownLatch(2);
            CountDownLatch start3 = new CountDownLatch(1);
            Future<?> commitFuture = pool.submit(() -> {
                ready3.countDown();
                start3.await();
                try {
                    reservationCoordinator.commit(appId, resId, new CommitReservationRequest(new BigDecimal("2"), "commit-sweep-race"));
                } catch (BillingException ignored) {
                    // Expected if sweeper expired first
                }
                return null;
            });
            Future<?> sweepFuture = pool.submit(() -> {
                ready3.countDown();
                start3.await();
                sweeper.sweepExpired();
                return null;
            });

            ready3.await(10, TimeUnit.SECONDS);
            start3.countDown();
            commitFuture.get(15, TimeUnit.SECONDS);
            sweepFuture.get(15, TimeUnit.SECONDS);

            var agg3 = aggregateRepository.findByApplicationIdAndCustomerIdOrderByPeriodStartDesc(appId, cust3Id).get(0);
            assertThat(agg3.getReservedQuantity()).isEqualByComparingTo("0.0000");
            assertThat(agg3.getTotalQuantity()).isEqualByComparingTo("0.0000");
        } finally {
            pool.shutdownNow();
        }
    }
}
