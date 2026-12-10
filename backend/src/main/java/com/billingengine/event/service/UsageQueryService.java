package com.billingengine.event.service;

import com.billingengine.application.service.ApplicationService;
import com.billingengine.audit.service.AuditService;
import com.billingengine.common.exception.BillingException;
import com.billingengine.customer.entity.Customer;
import com.billingengine.customer.repository.CustomerRepository;
import com.billingengine.event.dto.UsageDtos.*;
import com.billingengine.event.entity.CustomerBillingPeriod;
import com.billingengine.event.entity.UsageAggregate;
import com.billingengine.event.entity.UsageEvent;
import com.billingengine.event.repository.UsageAggregateRepository;
import com.billingengine.event.repository.UsageEventRepository;
import com.billingengine.metering.entity.BillableMetric;
import com.billingengine.metering.repository.BillableMetricRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class UsageQueryService {

    private final ApplicationService applicationService;
    private final CustomerRepository customerRepository;
    private final BillableMetricRepository metricRepository;
    private final UsageAggregateRepository aggregateRepository;
    private final UsageEventRepository eventRepository;
    private final BillingPeriodResolver periodResolver;
    private final AuditService auditService;

    public UsageQueryService(ApplicationService applicationService,
                             CustomerRepository customerRepository,
                             BillableMetricRepository metricRepository,
                             UsageAggregateRepository aggregateRepository,
                             UsageEventRepository eventRepository,
                             BillingPeriodResolver periodResolver,
                             AuditService auditService) {
        this.applicationService = applicationService;
        this.customerRepository = customerRepository;
        this.metricRepository = metricRepository;
        this.aggregateRepository = aggregateRepository;
        this.eventRepository = eventRepository;
        this.periodResolver = periodResolver;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<UsageAggregateResponse> listAggregatesForDeveloper(UUID developerId, UUID appId, UUID customerId) {
        applicationService.getOwnedApplication(developerId, appId);
        List<UsageAggregate> aggregates = customerId != null
                ? aggregateRepository.findByApplicationIdAndCustomerIdOrderByPeriodStartDesc(appId, customerId)
                : aggregateRepository.findByApplicationIdOrderByPeriodStartDesc(appId);
        return mapAggregates(appId, aggregates);
    }

    @Transactional(readOnly = true)
    public List<UsageAggregateResponse> listAggregatesForSdk(UUID appId, String externalCustomerId) {
        Customer customer = customerRepository
                .findByApplicationIdAndExternalCustomerId(appId, externalCustomerId.trim())
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));
        List<UsageAggregate> aggregates = aggregateRepository
                .findByApplicationIdAndCustomerIdOrderByPeriodStartDesc(appId, customer.getId());
        return mapAggregates(appId, aggregates);
    }

    @Transactional(readOnly = true)
    public List<UsageAggregateResponse> listAggregatesForCustomerPortal(UUID appId, UUID customerId) {
        customerRepository.findByIdAndApplicationId(customerId, appId)
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));
        List<UsageAggregate> aggregates = aggregateRepository
                .findByApplicationIdAndCustomerIdOrderByPeriodStartDesc(appId, customerId);
        return mapAggregates(appId, aggregates);
    }

    @Transactional(readOnly = true)
    public PagedUsageEvents listEventsForDeveloper(UUID developerId, UUID appId, UUID customerId, int page, int size) {
        applicationService.getOwnedApplication(developerId, appId);
        int boundedPage = Math.max(page, 0);
        int boundedSize = Math.min(Math.max(size, 1), 100);
        PageRequest pageable = PageRequest.of(boundedPage, boundedSize);

        Page<UsageEvent> eventsPage = customerId != null
                ? eventRepository.findByApplicationIdAndCustomerIdOrderByReceivedAtDesc(appId, customerId, pageable)
                : eventRepository.findByApplicationIdOrderByReceivedAtDesc(appId, pageable);

        return mapPagedEvents(appId, eventsPage);
    }

    @Transactional(readOnly = true)
    public PagedUsageEvents listEventsForCustomerPortal(UUID appId, UUID customerId, int page, int size) {
        customerRepository.findByIdAndApplicationId(customerId, appId)
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));
        int boundedPage = Math.max(page, 0);
        int boundedSize = Math.min(Math.max(size, 1), 100);
        Page<UsageEvent> eventsPage = eventRepository.findByApplicationIdAndCustomerIdOrderByReceivedAtDesc(
                appId, customerId, PageRequest.of(boundedPage, boundedSize)
        );
        return mapPagedEvents(appId, eventsPage);
    }

    private PagedUsageEvents mapPagedEvents(UUID appId, Page<UsageEvent> eventsPage) {
        Map<UUID, Customer> customersById = customerRepository.findByApplicationIdOrderByCreatedAtDesc(appId)
                .stream().collect(Collectors.toMap(Customer::getId, Function.identity()));
        Map<UUID, BillableMetric> metricsById = metricRepository.findByApplicationIdOrderByCreatedAtDesc(appId)
                .stream().collect(Collectors.toMap(BillableMetric::getId, Function.identity()));

        List<UsageEventResponse> items = eventsPage.getContent().stream()
                .map(e -> {
                    Customer c = customersById.get(e.getCustomerId());
                    BillableMetric m = metricsById.get(e.getMetricId());
                    return new UsageEventResponse(
                            e.getId(),
                            e.getApplicationId(),
                            e.getCustomerId(),
                            c != null ? c.getExternalCustomerId() : "",
                            m != null ? m.getCode() : "",
                            e.getQuantity(),
                            e.getOccurredAt(),
                            e.getReceivedAt(),
                            e.getAttributedPeriodStart(),
                            e.getAttributedPeriodEnd(),
                            e.getAttributionStatus(),
                            false
                    );
                })
                .toList();

        return new PagedUsageEvents(
                items,
                eventsPage.getNumber(),
                eventsPage.getSize(),
                eventsPage.getTotalElements(),
                eventsPage.getTotalPages()
        );
    }

    @Transactional
    public BillingPeriodResponse finalizePeriod(UUID developerId, UUID appId, FinalizePeriodRequest req) {
        applicationService.getOwnedApplication(developerId, appId);
        Customer customer = customerRepository
                .findByApplicationIdAndExternalCustomerId(appId, req.externalCustomerId().trim())
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));

        CustomerBillingPeriod finalized = periodResolver.finalizePeriod(appId, customer.getId(), req.periodStart());
        auditService.record(
                appId,
                "DEVELOPER",
                developerId.toString(),
                "BILLING_PERIOD_FINALIZED",
                "CUSTOMER_BILLING_PERIOD",
                finalized.getId().toString(),
                Map.of("externalCustomerId", customer.getExternalCustomerId(), "periodStart", finalized.getPeriodStart().toString())
        );

        return new BillingPeriodResponse(
                finalized.getId(),
                finalized.getCustomerId(),
                finalized.getPeriodStart(),
                finalized.getPeriodEnd(),
                finalized.getStatus(),
                finalized.getFinalizedAt()
        );
    }

    private List<UsageAggregateResponse> mapAggregates(UUID appId, List<UsageAggregate> aggregates) {
        if (aggregates.isEmpty()) {
            return List.of();
        }
        Map<UUID, Customer> customersById = customerRepository.findByApplicationIdOrderByCreatedAtDesc(appId)
                .stream().collect(Collectors.toMap(Customer::getId, Function.identity()));
        Map<UUID, BillableMetric> metricsById = metricRepository.findByApplicationIdOrderByCreatedAtDesc(appId)
                .stream().collect(Collectors.toMap(BillableMetric::getId, Function.identity()));

        return aggregates.stream()
                .map(a -> {
                    Customer c = customersById.get(a.getCustomerId());
                    BillableMetric m = metricsById.get(a.getMetricId());
                    return new UsageAggregateResponse(
                            a.getId(),
                            a.getCustomerId(),
                            c != null ? c.getExternalCustomerId() : "",
                            m != null ? m.getCode() : "",
                            m != null ? m.getName() : "",
                            m != null ? m.getUnitLabel() : "",
                            a.getPeriodStart(),
                            a.getPeriodEnd(),
                            a.getTotalQuantity(),
                            a.getReservedQuantity(),
                            a.getEventCount(),
                            a.getUpdatedAt()
                    );
                })
                .toList();
    }
}
