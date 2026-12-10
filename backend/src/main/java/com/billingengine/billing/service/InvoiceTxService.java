package com.billingengine.billing.service;

import com.billingengine.application.entity.Application;
import com.billingengine.application.service.ApplicationService;
import com.billingengine.audit.service.AuditService;
import com.billingengine.billing.dto.InvoiceDtos.*;
import com.billingengine.billing.entity.*;
import com.billingengine.billing.repository.InvoiceLineItemRepository;
import com.billingengine.billing.repository.InvoiceRepository;
import com.billingengine.common.exception.BillingException;
import com.billingengine.customer.entity.Customer;
import com.billingengine.customer.repository.CustomerRepository;
import com.billingengine.event.entity.UsageAggregate;
import com.billingengine.event.repository.UsageAggregateRepository;
import com.billingengine.event.service.BillingPeriodResolver;
import com.billingengine.metering.entity.BillableMetric;
import com.billingengine.metering.repository.BillableMetricRepository;
import com.billingengine.pricing.entity.*;
import com.billingengine.pricing.repository.*;
import com.billingengine.pricing.service.PricingCalculatorService;
import com.billingengine.subscription.entity.Subscription;
import com.billingengine.subscription.entity.SubscriptionStatus;
import com.billingengine.subscription.repository.SubscriptionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class InvoiceTxService {

    private static final DateTimeFormatter INV_YM = DateTimeFormatter.ofPattern("yyyyMM").withZone(ZoneOffset.UTC);

    private final ApplicationService applicationService;
    private final CustomerRepository customerRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final PricingPlanVersionRepository versionRepository;
    private final PricingPlanRepository planRepository;
    private final PlanMetricPricingRepository metricPricingRepository;
    private final PricingTierRepository tierRepository;
    private final BillableMetricRepository metricRepository;
    private final UsageAggregateRepository aggregateRepository;
    private final PricingCalculatorService calculatorService;
    private final InvoiceRepository invoiceRepository;
    private final InvoiceLineItemRepository lineItemRepository;
    private final BillingPeriodResolver periodResolver;
    private final AuditService auditService;

    public InvoiceTxService(ApplicationService applicationService,
                            CustomerRepository customerRepository,
                            SubscriptionRepository subscriptionRepository,
                            PricingPlanVersionRepository versionRepository,
                            PricingPlanRepository planRepository,
                            PlanMetricPricingRepository metricPricingRepository,
                            PricingTierRepository tierRepository,
                            BillableMetricRepository metricRepository,
                            UsageAggregateRepository aggregateRepository,
                            PricingCalculatorService calculatorService,
                            InvoiceRepository invoiceRepository,
                            InvoiceLineItemRepository lineItemRepository,
                            BillingPeriodResolver periodResolver,
                            AuditService auditService) {
        this.applicationService = applicationService;
        this.customerRepository = customerRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.versionRepository = versionRepository;
        this.planRepository = planRepository;
        this.metricPricingRepository = metricPricingRepository;
        this.tierRepository = tierRepository;
        this.metricRepository = metricRepository;
        this.aggregateRepository = aggregateRepository;
        this.calculatorService = calculatorService;
        this.invoiceRepository = invoiceRepository;
        this.lineItemRepository = lineItemRepository;
        this.periodResolver = periodResolver;
        this.auditService = auditService;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public InvoiceResponse generateInNewTx(UUID developerId, UUID appId, UUID customerId, GenerateInvoiceRequest req) {
        Application app = applicationService.getOwnedApplication(developerId, appId);
        Customer customer = customerRepository.findByIdAndApplicationId(customerId, appId)
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));

        Subscription sub = resolveSubscription(appId, customer.getId(), req);
        Instant periodStart = req.periodStart() != null ? req.periodStart() : sub.getCurrentPeriodStart();
        Instant periodEnd = req.periodEnd() != null ? req.periodEnd() : sub.getCurrentPeriodEnd();

        Optional<Invoice> existingOpt = invoiceRepository.findActiveForPeriod(appId, sub.getId(), periodStart, periodEnd);
        if (existingOpt.isPresent()) {
            Invoice existing = existingOpt.get();
            if (req.finalizeImmediately() && existing.getStatus() == InvoiceStatus.DRAFT) {
                finalizeInternal(existing, developerId, Instant.now());
            }
            return buildResponse(existing, true);
        }

        PricingPlanVersion version = versionRepository.findByIdAndApplicationId(sub.getPlanVersionId(), appId).orElseThrow();
        PricingPlan plan = planRepository.findByIdAndApplicationId(version.getPlanId(), appId).orElseThrow();

        UUID invoiceId = UUID.randomUUID();
        Instant now = Instant.now();
        List<InvoiceLineItem> items = new ArrayList<>();

        BigDecimal baseAmount = calculatorService.roundCurrency(version.getBasePrice()).setScale(4, RoundingMode.HALF_UP);
        Map<String, Object> baseSnapshot = Map.of(
                "planCode", plan.getCode(),
                "planVersionNumber", version.getVersionNumber(),
                "billingInterval", plan.getBillingInterval().name(),
                "basePrice", version.getBasePrice()
        );
        items.add(new InvoiceLineItem(
                UUID.randomUUID(), appId, invoiceId, InvoiceLineType.SUBSCRIPTION_BASE,
                null, plan.getName() + " Base Subscription (v" + version.getVersionNumber() + ")",
                BigDecimal.ONE.setScale(4, RoundingMode.HALF_UP),
                version.getBasePrice(),
                baseAmount,
                baseSnapshot
        ));

        Map<UUID, BillableMetric> metricsById = metricRepository.findByApplicationIdOrderByCreatedAtDesc(appId)
                .stream().collect(Collectors.toMap(BillableMetric::getId, Function.identity()));
        Map<UUID, UsageAggregate> aggsByMetric = aggregateRepository
                .findByApplicationIdAndCustomerIdAndPeriodStart(appId, customer.getId(), periodStart)
                .stream().collect(Collectors.toMap(UsageAggregate::getMetricId, Function.identity()));

        BigDecimal subtotal = baseAmount;
        BigDecimal prepaidApplied = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

        for (PlanMetricPricing pmp : metricPricingRepository.findByPlanVersionId(version.getId())) {
            BillableMetric metric = metricsById.get(pmp.getMetricId());
            UsageAggregate agg = aggsByMetric.get(pmp.getMetricId());
            BigDecimal qty = agg != null ? agg.getTotalQuantity() : BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
            List<PricingTier> tiers = tierRepository.findByPlanMetricPricingIdOrderByTierOrderAsc(pmp.getId());

            BigDecimal rawCharge = calculatorService.calculateMetricCharge(pmp, tiers, qty);
            BigDecimal roundedCharge = calculatorService.roundCurrency(rawCharge).setScale(4, RoundingMode.HALF_UP);

            Map<String, Object> snapshot = buildMetricSnapshot(plan, version, pmp, tiers, agg);

            InvoiceLineType lineType;
            String desc;
            if (plan.getBillingMode() == BillingMode.PREPAID) {
                lineType = InvoiceLineType.PREPAID_SETTLED;
                desc = (metric != null ? metric.getName() : "Usage") + " (Settled via Prepaid Wallet)";
                prepaidApplied = prepaidApplied.add(roundedCharge);
            } else if (pmp.getPricingModel() == PricingModel.INCLUDED_WITH_OVERAGE
                    && qty.compareTo(pmp.getIncludedQuantity()) <= 0) {
                lineType = InvoiceLineType.USAGE_INCLUDED;
                desc = (metric != null ? metric.getName() : "Usage") + " (Included in Plan Quota)";
            } else {
                lineType = InvoiceLineType.USAGE_CHARGE;
                desc = (metric != null ? metric.getName() : "Usage") + " (" + pmp.getPricingModel().name() + ")";
            }

            subtotal = subtotal.add(roundedCharge);
            items.add(new InvoiceLineItem(
                    UUID.randomUUID(),
                    appId,
                    invoiceId,
                    lineType,
                    metric != null ? metric.getCode() : null,
                    desc,
                    qty,
                    pmp.getUnitPrice(),
                    roundedCharge,
                    snapshot
            ));
        }

        BigDecimal totalDue = subtotal.subtract(prepaidApplied).max(BigDecimal.ZERO).setScale(4, RoundingMode.HALF_UP);
        PaymentStatus initialPayStatus = totalDue.compareTo(BigDecimal.ZERO) == 0 ? PaymentStatus.NOT_REQUIRED : PaymentStatus.UNPAID;
        String invoiceNumber = "INV-" + INV_YM.format(now) + "-" + invoiceId.toString().substring(0, 8).toUpperCase();

        Invoice invoice = new Invoice(
                invoiceId,
                appId,
                customer.getId(),
                sub.getId(),
                invoiceNumber,
                plan.getBillingMode(),
                app.getCurrency(),
                periodStart,
                periodEnd,
                subtotal,
                prepaidApplied,
                totalDue,
                InvoiceStatus.DRAFT,
                initialPayStatus,
                now
        );

        invoiceRepository.saveAndFlush(invoice);
        lineItemRepository.saveAll(items);

        if (req.finalizeImmediately()) {
            finalizeInternal(invoice, developerId, now);
        } else {
            auditService.record(appId, "DEVELOPER", developerId.toString(),
                    "INVOICE_CREATED_DRAFT", "INVOICE", invoice.getId().toString(),
                    Map.of("invoiceNumber", invoiceNumber, "totalDue", totalDue.toPlainString()));
        }

        return buildResponse(invoice, false);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public InvoiceResponse findExistingForPeriod(UUID appId, UUID customerId, GenerateInvoiceRequest req) {
        Subscription sub = resolveSubscription(appId, customerId, req);
        Instant periodStart = req.periodStart() != null ? req.periodStart() : sub.getCurrentPeriodStart();
        Instant periodEnd = req.periodEnd() != null ? req.periodEnd() : sub.getCurrentPeriodEnd();
        Invoice existing = invoiceRepository.findActiveForPeriod(appId, sub.getId(), periodStart, periodEnd)
                .orElseThrow(() -> BillingException.conflict("INVOICE_CONFLICT", "Conflicting invoice generation"));
        return buildResponse(existing, true);
    }

    @Transactional
    public InvoiceResponse finalizeInvoice(UUID developerId, UUID appId, UUID invoiceId) {
        applicationService.getOwnedApplication(developerId, appId);
        Invoice invoice = invoiceRepository.findByIdAndApplicationIdForUpdate(invoiceId, appId)
                .orElseThrow(() -> BillingException.notFound("INVOICE_NOT_FOUND", "Invoice not found"));

        if (invoice.getStatus() == InvoiceStatus.VOID) {
            throw BillingException.conflict("INVOICE_VOID", "Cannot finalize a voided invoice");
        }
        if (invoice.getStatus() == InvoiceStatus.DRAFT) {
            finalizeInternal(invoice, developerId, Instant.now());
            return buildResponse(invoice, false);
        }
        return buildResponse(invoice, true);
    }

    @Transactional
    public InvoiceResponse voidInvoice(UUID developerId, UUID appId, UUID invoiceId) {
        applicationService.getOwnedApplication(developerId, appId);
        Invoice invoice = invoiceRepository.findByIdAndApplicationIdForUpdate(invoiceId, appId)
                .orElseThrow(() -> BillingException.notFound("INVOICE_NOT_FOUND", "Invoice not found"));

        if (invoice.getPaymentStatus() == PaymentStatus.PAID) {
            throw BillingException.conflict("INVOICE_ALREADY_PAID", "Cannot void a paid invoice");
        }
        if (invoice.getStatus() != InvoiceStatus.VOID) {
            invoice.voidInvoice();
            invoiceRepository.save(invoice);
            auditService.record(appId, "DEVELOPER", developerId.toString(),
                    "INVOICE_VOIDED", "INVOICE", invoice.getId().toString(),
                    Map.of("invoiceNumber", invoice.getInvoiceNumber()));
        }
        return buildResponse(invoice, false);
    }

    @Transactional(readOnly = true)
    public List<InvoiceResponse> listInvoicesForDeveloper(UUID developerId, UUID appId, UUID customerId) {
        applicationService.getOwnedApplication(developerId, appId);
        List<Invoice> invoices = customerId != null
                ? invoiceRepository.findByApplicationIdAndCustomerIdOrderByCreatedAtDesc(appId, customerId)
                : invoiceRepository.findByApplicationIdOrderByCreatedAtDesc(appId);
        return invoices.stream().map(i -> buildResponse(i, false)).toList();
    }

    @Transactional(readOnly = true)
    public InvoiceResponse getInvoiceForDeveloper(UUID developerId, UUID appId, UUID invoiceId) {
        applicationService.getOwnedApplication(developerId, appId);
        Invoice invoice = invoiceRepository.findByIdAndApplicationId(invoiceId, appId)
                .orElseThrow(() -> BillingException.notFound("INVOICE_NOT_FOUND", "Invoice not found"));
        return buildResponse(invoice, false);
    }

    @Transactional(readOnly = true)
    public List<InvoiceResponse> listInvoicesForCustomerPortal(UUID appId, UUID customerId) {
        return invoiceRepository.findByApplicationIdAndCustomerIdOrderByCreatedAtDesc(appId, customerId)
                .stream().map(i -> buildResponse(i, false)).toList();
    }

    @Transactional(readOnly = true)
    public InvoiceResponse getInvoiceForCustomerPortal(UUID appId, UUID customerId, UUID invoiceId) {
        Invoice invoice = invoiceRepository.findByIdAndApplicationIdAndCustomerId(invoiceId, appId, customerId)
                .orElseThrow(() -> BillingException.notFound("INVOICE_NOT_FOUND", "Invoice not found"));
        return buildResponse(invoice, false);
    }

    private void finalizeInternal(Invoice invoice, UUID developerId, Instant now) {
        invoice.finalizeInvoice(now);
        invoiceRepository.save(invoice);
        periodResolver.finalizeWindow(invoice.getApplicationId(), invoice.getCustomerId(),
                invoice.getPeriodStart(), invoice.getPeriodEnd());
        auditService.record(
                invoice.getApplicationId(),
                "DEVELOPER",
                developerId.toString(),
                "INVOICE_FINALIZED",
                "INVOICE",
                invoice.getId().toString(),
                Map.of("invoiceNumber", invoice.getInvoiceNumber(), "totalDue", invoice.getTotalDue().toPlainString())
        );
    }

    private Subscription resolveSubscription(UUID appId, UUID customerId, GenerateInvoiceRequest req) {
        if (req.subscriptionId() != null) {
            Subscription sub = subscriptionRepository.findByIdAndApplicationId(req.subscriptionId(), appId)
                    .orElseThrow(() -> BillingException.notFound("SUBSCRIPTION_NOT_FOUND", "Subscription not found"));
            if (!sub.getCustomerId().equals(customerId)) {
                throw BillingException.notFound("SUBSCRIPTION_NOT_FOUND", "Subscription does not belong to customer");
            }
            return sub;
        }
        return subscriptionRepository.findByApplicationIdAndCustomerIdAndStatus(appId, customerId, SubscriptionStatus.ACTIVE)
                .orElseThrow(() -> BillingException.notFound("NO_ACTIVE_SUBSCRIPTION", "Customer has no active subscription"));
    }

    private Map<String, Object> buildMetricSnapshot(PricingPlan plan, PricingPlanVersion version,
                                                    PlanMetricPricing pmp, List<PricingTier> tiers, UsageAggregate agg) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("planCode", plan.getCode());
        map.put("planVersionNumber", version.getVersionNumber());
        map.put("pricingModel", pmp.getPricingModel().name());
        map.put("includedQuantity", pmp.getIncludedQuantity());
        map.put("hardLimit", pmp.getHardLimit());
        map.put("unitPrice", pmp.getUnitPrice());
        if (agg != null) {
            map.put("usageAggregateId", agg.getId().toString());
        }
        if (!tiers.isEmpty()) {
            map.put("tiers", tiers.stream().map(t -> Map.of(
                    "order", t.getTierOrder(),
                    "upToQuantity", t.getUpToQuantity() != null ? t.getUpToQuantity() : "UNBOUNDED",
                    "unitPrice", t.getUnitPrice()
            )).toList());
        }
        return map;
    }

    private InvoiceResponse buildResponse(Invoice invoice, boolean duplicate) {
        List<InvoiceLineItemResponse> items = lineItemRepository
                .findByInvoiceIdOrderByLineTypeAscMetricCodeAsc(invoice.getId())
                .stream()
                .map(li -> new InvoiceLineItemResponse(
                        li.getId(),
                        li.getLineType(),
                        li.getMetricCode(),
                        li.getDescription(),
                        li.getQuantity(),
                        li.getUnitPriceSnapshot(),
                        li.getAmount(),
                        li.getPricingSnapshotJson()
                ))
                .toList();

        return new InvoiceResponse(
                invoice.getId(),
                invoice.getApplicationId(),
                invoice.getCustomerId(),
                invoice.getSubscriptionId(),
                invoice.getInvoiceNumber(),
                invoice.getBillingMode(),
                invoice.getCurrency(),
                invoice.getPeriodStart(),
                invoice.getPeriodEnd(),
                invoice.getSubtotal(),
                invoice.getPrepaidApplied(),
                invoice.getTotalDue(),
                invoice.getStatus(),
                invoice.getPaymentStatus(),
                invoice.getFinalizedAt(),
                invoice.getPaidAt(),
                invoice.getCreatedAt(),
                items,
                duplicate
        );
    }
}
