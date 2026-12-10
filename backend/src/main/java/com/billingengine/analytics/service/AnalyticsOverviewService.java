package com.billingengine.analytics.service;

import com.billingengine.analytics.dto.AnalyticsDtos.*;
import com.billingengine.application.entity.Application;
import com.billingengine.application.service.ApplicationService;
import com.billingengine.billing.entity.Invoice;
import com.billingengine.billing.entity.InvoiceStatus;
import com.billingengine.billing.entity.PaymentStatus;
import com.billingengine.billing.repository.InvoiceRepository;
import com.billingengine.customer.entity.Customer;
import com.billingengine.customer.repository.CustomerRepository;
import com.billingengine.event.repository.UsageEventRepository;
import com.billingengine.payment.entity.Payment;
import com.billingengine.payment.entity.PaymentRecordStatus;
import com.billingengine.payment.gateway.RoutingPaymentGatewayClient;
import com.billingengine.payment.repository.PaymentRepository;
import com.billingengine.pricing.entity.BillingMode;
import com.billingengine.pricing.entity.PricingPlan;
import com.billingengine.pricing.entity.PricingPlanVersion;
import com.billingengine.pricing.repository.PricingPlanRepository;
import com.billingengine.pricing.repository.PricingPlanVersionRepository;
import com.billingengine.subscription.entity.Subscription;
import com.billingengine.subscription.entity.SubscriptionStatus;
import com.billingengine.subscription.repository.SubscriptionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class AnalyticsOverviewService {

    private final ApplicationService applicationService;
    private final CustomerRepository customerRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final PricingPlanVersionRepository versionRepository;
    private final PricingPlanRepository planRepository;
    private final InvoiceRepository invoiceRepository;
    private final PaymentRepository paymentRepository;
    private final UsageEventRepository usageEventRepository;
    private final RoutingPaymentGatewayClient routingGatewayClient;

    public AnalyticsOverviewService(ApplicationService applicationService,
                                    CustomerRepository customerRepository,
                                    SubscriptionRepository subscriptionRepository,
                                    PricingPlanVersionRepository versionRepository,
                                    PricingPlanRepository planRepository,
                                    InvoiceRepository invoiceRepository,
                                    PaymentRepository paymentRepository,
                                    UsageEventRepository usageEventRepository,
                                    RoutingPaymentGatewayClient routingGatewayClient) {
        this.applicationService = applicationService;
        this.customerRepository = customerRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.versionRepository = versionRepository;
        this.planRepository = planRepository;
        this.invoiceRepository = invoiceRepository;
        this.paymentRepository = paymentRepository;
        this.usageEventRepository = usageEventRepository;
        this.routingGatewayClient = routingGatewayClient;
    }

    @Transactional(readOnly = true)
    public AnalyticsOverviewResponse getOverview(UUID developerId, UUID appId, int days) {
        Application app = applicationService.getOwnedApplication(developerId, appId);
        int boundedDays = Math.min(Math.max(days, 1), 90);
        Instant now = Instant.now();
        Instant since = now.minus(boundedDays, ChronoUnit.DAYS);

        List<Customer> customers = customerRepository.findByApplicationIdOrderByCreatedAtDesc(appId);
        long totalCustomers = customers.size();
        long activeCustomers = customers.stream().filter(c -> "ACTIVE".equalsIgnoreCase(c.getStatus())).count();

        List<Subscription> subs = subscriptionRepository.findByApplicationIdOrderByCreatedAtDesc(appId);
        Map<UUID, PricingPlanVersion> versions = versionRepository.findByApplicationId(appId)
                .stream().collect(Collectors.toMap(PricingPlanVersion::getId, Function.identity()));
        Map<UUID, PricingPlan> plans = planRepository.findByApplicationIdOrderByCreatedAtDesc(appId)
                .stream().collect(Collectors.toMap(PricingPlan::getId, Function.identity()));

        long activeSubscriptions = 0;
        long prepaidSubscriptions = 0;
        long postpaidSubscriptions = 0;
        for (Subscription s : subs) {
            if (s.getStatus() == SubscriptionStatus.ACTIVE) {
                activeSubscriptions++;
                PricingPlanVersion v = versions.get(s.getPlanVersionId());
                PricingPlan p = v != null ? plans.get(v.getPlanId()) : null;
                if (p != null) {
                    if (p.getBillingMode() == BillingMode.PREPAID) prepaidSubscriptions++;
                    else postpaidSubscriptions++;
                }
            }
        }

        List<Invoice> invoices = invoiceRepository.findByApplicationIdOrderByCreatedAtDesc(appId);
        long draftInvoices = 0;
        long finalizedInvoices = 0;
        long paidInvoices = 0;
        long unpaidInvoices = 0;
        BigDecimal totalBilled = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        BigDecimal totalCollected = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        BigDecimal totalOutstanding = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

        for (Invoice inv : invoices) {
            if (inv.getStatus() == InvoiceStatus.DRAFT) {
                draftInvoices++;
            } else if (inv.getStatus() == InvoiceStatus.FINALIZED) {
                finalizedInvoices++;
                totalBilled = totalBilled.add(inv.getTotalDue());
                if (inv.getPaymentStatus() == PaymentStatus.PAID) {
                    paidInvoices++;
                    totalCollected = totalCollected.add(inv.getTotalDue());
                } else if (inv.getPaymentStatus() == PaymentStatus.UNPAID || inv.getPaymentStatus() == PaymentStatus.PENDING) {
                    unpaidInvoices++;
                    totalOutstanding = totalOutstanding.add(inv.getTotalDue());
                }
            }
        }

        List<Payment> payments = paymentRepository.findByApplicationIdOrderByCreatedAtDesc(appId);
        long succeededPayments = 0;
        long pendingPayments = 0;
        long refundedPayments = 0;
        BigDecimal totalPaymentVolume = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        for (Payment p : payments) {
            switch (p.getStatus()) {
                case SUCCEEDED -> {
                    succeededPayments++;
                    totalPaymentVolume = totalPaymentVolume.add(p.getAmount());
                }
                case INITIATING, PENDING, ATTEMPTED -> pendingPayments++;
                case REFUND_PENDING, REFUNDED -> refundedPayments++;
                default -> { }
            }
        }

        List<DailyUsagePoint> dailyUsage = usageEventRepository.aggregateDailyUsageSince(appId, since).stream()
                .map(row -> new DailyUsagePoint(
                        String.valueOf(row[0]),
                        String.valueOf(row[1]),
                        ((Number) row[2]).longValue(),
                        toBigDecimal(row[3])
                ))
                .toList();

        List<MetricUsageSummary> metricBreakdown = usageEventRepository.aggregateUsageByMetric(appId).stream()
                .map(row -> new MetricUsageSummary(
                        String.valueOf(row[0]),
                        String.valueOf(row[1]),
                        String.valueOf(row[2]),
                        ((Number) row[3]).longValue(),
                        toBigDecimal(row[4])
                ))
                .toList();

        long totalUsageEvents = metricBreakdown.stream().mapToLong(MetricUsageSummary::eventCount).sum();
        BigDecimal totalUsageQuantity = metricBreakdown.stream()
                .map(MetricUsageSummary::totalQuantity)
                .reduce(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP), BigDecimal::add);

        return new AnalyticsOverviewResponse(
                appId,
                app.getCurrency(),
                routingGatewayClient.isSimulatorMode(),
                totalCustomers,
                activeCustomers,
                activeSubscriptions,
                prepaidSubscriptions,
                postpaidSubscriptions,
                draftInvoices,
                finalizedInvoices,
                paidInvoices,
                unpaidInvoices,
                totalBilled.setScale(4, RoundingMode.HALF_UP),
                totalCollected.setScale(4, RoundingMode.HALF_UP),
                totalOutstanding.setScale(4, RoundingMode.HALF_UP),
                succeededPayments,
                pendingPayments,
                refundedPayments,
                totalPaymentVolume.setScale(2, RoundingMode.HALF_UP),
                totalUsageEvents,
                totalUsageQuantity.setScale(4, RoundingMode.HALF_UP),
                dailyUsage,
                metricBreakdown,
                now
        );
    }

    private BigDecimal toBigDecimal(Object val) {
        if (val == null) return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        if (val instanceof BigDecimal bd) return bd.setScale(4, RoundingMode.HALF_UP);
        return new BigDecimal(val.toString()).setScale(4, RoundingMode.HALF_UP);
    }
}
