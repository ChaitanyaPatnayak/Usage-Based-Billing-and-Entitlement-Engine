package com.billingengine;

import com.billingengine.application.dto.ApplicationDtos.CreateApplicationRequest;
import com.billingengine.application.service.ApplicationService;
import com.billingengine.auth.dto.AuthDtos.DeveloperRegisterRequest;
import com.billingengine.auth.service.AuthService;
import com.billingengine.customer.dto.CustomerDtos.CreateCustomerRequest;
import com.billingengine.customer.service.CustomerService;
import com.billingengine.event.dto.UsageDtos.IngestUsageEventRequest;
import com.billingengine.event.dto.UsageDtos.UsageEventResponse;
import com.billingengine.event.repository.UsageAggregateRepository;
import com.billingengine.event.service.UsageEventCoordinator;
import com.billingengine.metering.dto.MetricDtos.CreateMetricRequest;
import com.billingengine.metering.entity.AggregationType;
import com.billingengine.metering.service.BillableMetricService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class UsageEventConcurrencyTest {

    @Autowired private AuthService authService;
    @Autowired private ApplicationService applicationService;
    @Autowired private CustomerService customerService;
    @Autowired private BillableMetricService metricService;
    @Autowired private UsageEventCoordinator coordinator;
    @Autowired private UsageAggregateRepository aggregateRepository;

    @Test
    void concurrentDuplicateEventsAndConcurrentDistinctEventsRemainConsistent() throws Exception {
        String sfx = UUID.randomUUID().toString().substring(0, 8);
        var dev = authService.registerDeveloper(new DeveloperRegisterRequest("conc-" + sfx + "@example.com", "StrongPass123!", "Conc Dev"));
        UUID devId = dev.developer().id();
        UUID appId = applicationService.createApplication(devId, new CreateApplicationRequest("ConcApp", "conc-" + sfx, "INR", "ROLL_TO_CURRENT_PERIOD", 30)).id();
        UUID custId = customerService.createCustomer(devId, appId, new CreateCustomerRequest("cust-conc", "Conc User", null, null)).id();
        metricService.createMetric(devId, appId, new CreateMetricRequest("api_requests", "API Requests", AggregationType.SUM, "req"));

        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            // 1. 10 concurrent threads submitting the EXACT same idempotencyKey
            CountDownLatch ready1 = new CountDownLatch(threads);
            CountDownLatch start1 = new CountDownLatch(1);
            List<Future<UsageEventResponse>> dupFutures = new ArrayList<>();

            for (int i = 0; i < threads; i++) {
                dupFutures.add(pool.submit(() -> {
                    ready1.countDown();
                    start1.await();
                    return coordinator.ingest(appId, new IngestUsageEventRequest(
                            "cust-conc", "api_requests", new BigDecimal("3.5000"), "same-key-" + sfx, null, null
                    ));
                }));
            }
            ready1.await(10, TimeUnit.SECONDS);
            start1.countDown();

            int nonDupCount = 0;
            int dupCount = 0;
            for (Future<UsageEventResponse> f : dupFutures) {
                UsageEventResponse r = f.get(15, TimeUnit.SECONDS);
                if (r.duplicate()) dupCount++; else nonDupCount++;
            }
            assertThat(nonDupCount).isEqualTo(1);
            assertThat(dupCount).isEqualTo(threads - 1);

            var aggsAfterDup = aggregateRepository.findByApplicationIdAndCustomerIdOrderByPeriodStartDesc(appId, custId);
            assertThat(aggsAfterDup).hasSize(1);
            assertThat(aggsAfterDup.get(0).getTotalQuantity()).isEqualByComparingTo(new BigDecimal("3.5000"));
            assertThat(aggsAfterDup.get(0).getEventCount()).isEqualTo(1L);

            // 2. 10 concurrent threads submitting DISTINCT idempotencyKeys for a second metric (first-row race)
            metricService.createMetric(devId, appId, new CreateMetricRequest("ai_tokens", "AI Tokens", AggregationType.SUM, "tok"));
            CountDownLatch ready2 = new CountDownLatch(threads);
            CountDownLatch start2 = new CountDownLatch(1);
            List<Future<UsageEventResponse>> distinctFutures = new ArrayList<>();

            for (int i = 0; i < threads; i++) {
                final int idx = i;
                distinctFutures.add(pool.submit(() -> {
                    ready2.countDown();
                    start2.await();
                    return coordinator.ingest(appId, new IngestUsageEventRequest(
                            "cust-conc", "ai_tokens", new BigDecimal("1.5000"), "distinct-" + idx + "-" + sfx, null, null
                    ));
                }));
            }
            ready2.await(10, TimeUnit.SECONDS);
            start2.countDown();

            for (Future<UsageEventResponse> f : distinctFutures) {
                UsageEventResponse r = f.get(15, TimeUnit.SECONDS);
                assertThat(r.duplicate()).isFalse();
            }

            var aggsAfterDistinct = aggregateRepository.findByApplicationIdAndCustomerIdOrderByPeriodStartDesc(appId, custId);
            var tokenAgg = aggsAfterDistinct.stream()
                    .filter(a -> a.getEventCount() == 10L)
                    .findFirst()
                    .orElseThrow();
            assertThat(tokenAgg.getTotalQuantity()).isEqualByComparingTo(new BigDecimal("15.0000"));
        } finally {
            pool.shutdownNow();
        }
    }
}
