package com.billingengine.customer.controller;

import com.billingengine.auth.security.AuthPrincipal;
import com.billingengine.billing.dto.InvoiceDtos.EstimatedChargeResponse;
import com.billingengine.billing.dto.InvoiceDtos.InvoiceResponse;
import com.billingengine.billing.service.EstimatedChargeService;
import com.billingengine.billing.service.InvoiceTxService;
import com.billingengine.common.api.ApiResponse;
import com.billingengine.common.exception.BillingException;
import com.billingengine.customer.dto.CustomerDtos.CustomerResponse;
import com.billingengine.customer.service.CustomerService;
import com.billingengine.entitlement.dto.EntitlementDtos.EntitlementCheckResponse;
import com.billingengine.entitlement.service.EntitlementService;
import com.billingengine.event.dto.UsageDtos.PagedUsageEvents;
import com.billingengine.event.dto.UsageDtos.UsageAggregateResponse;
import com.billingengine.event.service.UsageQueryService;
import com.billingengine.subscription.dto.SubscriptionDtos.SubscriptionDetailResponse;
import com.billingengine.subscription.entity.SubscriptionStatus;
import com.billingengine.subscription.service.SubscriptionService;
import com.billingengine.wallet.dto.WalletDtos.WalletSummaryResponse;
import com.billingengine.wallet.service.PrepaidWalletService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/customer-portal/me")
public class CustomerPortalController {

    private final CustomerService customerService;
    private final PrepaidWalletService walletService;
    private final InvoiceTxService invoiceTxService;
    private final SubscriptionService subscriptionService;
    private final EntitlementService entitlementService;
    private final UsageQueryService usageQueryService;
    private final EstimatedChargeService estimatedChargeService;

    public CustomerPortalController(CustomerService customerService,
                                    PrepaidWalletService walletService,
                                    InvoiceTxService invoiceTxService,
                                    SubscriptionService subscriptionService,
                                    EntitlementService entitlementService,
                                    UsageQueryService usageQueryService,
                                    EstimatedChargeService estimatedChargeService) {
        this.customerService = customerService;
        this.walletService = walletService;
        this.invoiceTxService = invoiceTxService;
        this.subscriptionService = subscriptionService;
        this.entitlementService = entitlementService;
        this.usageQueryService = usageQueryService;
        this.estimatedChargeService = estimatedChargeService;
    }

    @GetMapping
    public ApiResponse<CustomerResponse> me(@AuthenticationPrincipal AuthPrincipal principal) {
        assertCustomer(principal);
        return ApiResponse.ok(customerService.getMyProfile(principal.applicationId(), principal.id()));
    }

    @GetMapping("/subscription")
    public ApiResponse<CustomerSubscriptionOverview> mySubscription(@AuthenticationPrincipal AuthPrincipal principal) {
        assertCustomer(principal);
        List<SubscriptionDetailResponse> all = subscriptionService.listCustomerSubscriptionsForPortal(
                principal.applicationId(), principal.id());
        SubscriptionDetailResponse active = all.stream()
                .filter(s -> s.subscription().status() == SubscriptionStatus.ACTIVE)
                .findFirst()
                .orElse(null);
        return ApiResponse.ok(new CustomerSubscriptionOverview(active, all));
    }

    @GetMapping("/entitlements")
    public ApiResponse<EntitlementCheckResponse> myEntitlements(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam(required = false) String featureCode
    ) {
        assertCustomer(principal);
        return ApiResponse.ok(entitlementService.evaluateForCustomer(
                principal.applicationId(), principal.id(), featureCode));
    }

    @GetMapping("/usage")
    public ApiResponse<List<UsageAggregateResponse>> myUsage(@AuthenticationPrincipal AuthPrincipal principal) {
        assertCustomer(principal);
        return ApiResponse.ok(usageQueryService.listAggregatesForCustomerPortal(
                principal.applicationId(), principal.id()));
    }

    @GetMapping("/usage/events")
    public ApiResponse<PagedUsageEvents> myUsageEvents(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        assertCustomer(principal);
        return ApiResponse.ok(usageQueryService.listEventsForCustomerPortal(
                principal.applicationId(), principal.id(), page, size));
    }

    @GetMapping("/estimated-charges")
    public ApiResponse<EstimatedChargeResponse> myEstimatedCharges(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam(required = false) Instant periodStart,
            @RequestParam(required = false) Instant periodEnd
    ) {
        assertCustomer(principal);
        return ApiResponse.ok(estimatedChargeService.estimateForCustomerPortal(
                principal.applicationId(), principal.id(), periodStart, periodEnd));
    }

    @GetMapping("/wallet")
    public ApiResponse<WalletSummaryResponse> myWallet(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        assertCustomer(principal);
        return ApiResponse.ok(walletService.getWalletForCustomerPortal(
                principal.applicationId(), principal.id(), page, size));
    }

    @GetMapping("/invoices")
    public ApiResponse<List<InvoiceResponse>> myInvoices(@AuthenticationPrincipal AuthPrincipal principal) {
        assertCustomer(principal);
        return ApiResponse.ok(invoiceTxService.listInvoicesForCustomerPortal(
                principal.applicationId(), principal.id()));
    }

    @GetMapping("/invoices/{invoiceId}")
    public ApiResponse<InvoiceResponse> myInvoice(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID invoiceId
    ) {
        assertCustomer(principal);
        return ApiResponse.ok(invoiceTxService.getInvoiceForCustomerPortal(
                principal.applicationId(), principal.id(), invoiceId));
    }

    private void assertCustomer(AuthPrincipal principal) {
        if (principal == null || principal.type() != AuthPrincipal.PrincipalType.CUSTOMER || principal.applicationId() == null) {
            throw BillingException.forbidden("FORBIDDEN", "Customer authentication required");
        }
    }

    public record CustomerSubscriptionOverview(
            SubscriptionDetailResponse activeSubscription,
            List<SubscriptionDetailResponse> subscriptions
    ) {}
}
