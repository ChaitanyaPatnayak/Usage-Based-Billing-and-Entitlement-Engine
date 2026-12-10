import { apiRequest } from '../lib/http';
import type {
  AnalyticsOverviewResponse,
  ApiKeySummaryResponse,
  ApplicationResponse,
  AuditLogDto,
  BillableMetricResponse,
  CreatedApiKeyResponse,
  CustomerAuthResponse,
  CustomerResponse,
  CustomerSubscriptionOverview,
  DeveloperAuthResponse,
  EntitlementCheckResponse,
  EstimatedChargeResponse,
  HealthResponse,
  InvoiceResponse,
  PagedResponse,
  PaymentResponse,
  PlanResponse,
  RefundResponse,
  SubscriptionDetailResponse,
  UsageAggregateResponse,
  UsageEventResponse,
  WalletSummaryResponse,
} from '../types/api';

export const systemApi = {
  health: () => apiRequest<HealthResponse>('/api/v1/health'),
};

export const authApi = {
  registerDeveloper: (body: { email: string; password: string; fullName: string }) =>
    apiRequest<DeveloperAuthResponse>('/api/v1/auth/developers/register', { method: 'POST', body }),

  loginDeveloper: (body: { email: string; password: string }) =>
    apiRequest<DeveloperAuthResponse>('/api/v1/auth/developers/login', { method: 'POST', body }),

  loginCustomer: (body: { applicationSlug: string; email: string; password: string }) =>
    apiRequest<CustomerAuthResponse>('/api/v1/auth/customers/login', { method: 'POST', body }),
};

export function createDeveloperApi(token: string, onUnauthorized: () => void) {
  const req = <T,>(path: string, method: 'GET' | 'POST' | 'PUT' | 'DELETE' = 'GET', body?: unknown) =>
    apiRequest<T>(path, { method, body, token, onUnauthorized });

  return {
    listApps: () => req<ApplicationResponse[]>('/api/v1/apps'),
    getApp: (appId: string) => req<ApplicationResponse>(`/api/v1/apps/${appId}`),
    createApp: (body: {
      name: string;
      slug: string;
      currency?: string;
      lateEventPolicy?: string;
      lateEventMaxDays?: number;
    }) => req<ApplicationResponse>('/api/v1/apps', 'POST', body),
    updateApp: (appId: string, body: { name: string; lateEventPolicy: string; lateEventMaxDays: number }) =>
      req<ApplicationResponse>(`/api/v1/apps/${appId}`, 'PUT', body),

    listApiKeys: (appId: string) => req<ApiKeySummaryResponse[]>(`/api/v1/apps/${appId}/api-keys`),
    createApiKey: (appId: string, body: { name: string; scopes?: string }) =>
      req<CreatedApiKeyResponse>(`/api/v1/apps/${appId}/api-keys`, 'POST', body),
    revokeApiKey: (appId: string, keyId: string) =>
      req<void>(`/api/v1/apps/${appId}/api-keys/${keyId}`, 'DELETE'),

    getAnalyticsOverview: (appId: string, days = 14) =>
      req<AnalyticsOverviewResponse>(`/api/v1/apps/${appId}/analytics/overview?days=${days}`),

    listCustomers: (appId: string) => req<CustomerResponse[]>(`/api/v1/apps/${appId}/customers`),
    getCustomer: (appId: string, customerId: string) =>
      req<CustomerResponse>(`/api/v1/apps/${appId}/customers/${customerId}`),
    createCustomer: (
      appId: string,
      body: { externalCustomerId: string; name: string; email?: string; portalPassword?: string }
    ) => req<CustomerResponse>(`/api/v1/apps/${appId}/customers`, 'POST', body),

    listMetrics: (appId: string) => req<BillableMetricResponse[]>(`/api/v1/apps/${appId}/metrics`),
    createMetric: (
      appId: string,
      body: { code: string; name: string; aggregationType: 'SUM' | 'COUNT' | 'MAX'; unitLabel: string }
    ) => req<BillableMetricResponse>(`/api/v1/apps/${appId}/metrics`, 'POST', body),

    listPlans: (appId: string) => req<PlanResponse[]>(`/api/v1/apps/${appId}/plans`),
    getPlan: (appId: string, planId: string) => req<PlanResponse>(`/api/v1/apps/${appId}/plans/${planId}`),
    createPlan: (appId: string, body: unknown) => req<PlanResponse>(`/api/v1/apps/${appId}/plans`, 'POST', body),
    updatePlan: (appId: string, planId: string, body: unknown) =>
      req<PlanResponse>(`/api/v1/apps/${appId}/plans/${planId}`, 'PUT', body),

    listAppSubscriptions: (appId: string) => req<SubscriptionDetailResponse[]>(`/api/v1/apps/${appId}/subscriptions`),
    listCustomerSubscriptions: (appId: string, customerId: string) =>
      req<SubscriptionDetailResponse[]>(`/api/v1/apps/${appId}/customers/${customerId}/subscriptions`),
    assignPlan: (
      appId: string,
      customerId: string,
      body: { planId: string; startAt?: string; resetPeriodOnChange: boolean }
    ) => req(`/api/v1/apps/${appId}/customers/${customerId}/subscriptions`, 'POST', body),
    renewSubscription: (appId: string, subscriptionId: string) =>
      req(`/api/v1/apps/${appId}/subscriptions/${subscriptionId}/renew`, 'POST'),
    cancelSubscription: (appId: string, subscriptionId: string) =>
      req(`/api/v1/apps/${appId}/subscriptions/${subscriptionId}/cancel`, 'POST'),

    listUsageAggregates: (appId: string, customerId?: string) =>
      req<UsageAggregateResponse[]>(
        `/api/v1/apps/${appId}/usage/aggregates${customerId ? `?customerId=${customerId}` : ''}`
      ),
    listUsageEvents: (appId: string, page = 0, size = 25, customerId?: string) =>
      req<PagedResponse<UsageEventResponse>>(
        `/api/v1/apps/${appId}/usage/events?page=${page}&size=${size}${customerId ? `&customerId=${customerId}` : ''}`
      ),
    finalizePeriod: (appId: string, body: { externalCustomerId: string; periodStart: string }) =>
      req(`/api/v1/apps/${appId}/usage/periods/finalize`, 'POST', body),

    getWallet: (appId: string, customerId: string, page = 0, size = 25) =>
      req<WalletSummaryResponse>(`/api/v1/apps/${appId}/customers/${customerId}/wallet?page=${page}&size=${size}`),
    creditWallet: (appId: string, customerId: string, body: unknown) =>
      req(`/api/v1/apps/${appId}/customers/${customerId}/wallet/credits`, 'POST', body),

    getEstimatedCharges: (appId: string, customerId: string) =>
      req<EstimatedChargeResponse>(`/api/v1/apps/${appId}/customers/${customerId}/estimated-charges`),
    listInvoices: (appId: string, customerId?: string) =>
      req<InvoiceResponse[]>(`/api/v1/apps/${appId}/invoices${customerId ? `?customerId=${customerId}` : ''}`),
    generateInvoice: (appId: string, customerId: string, body: { finalizeImmediately?: boolean } = {}) =>
      req<InvoiceResponse>(`/api/v1/apps/${appId}/customers/${customerId}/invoices/generate`, 'POST', body),
    finalizeInvoice: (appId: string, invoiceId: string) =>
      req<InvoiceResponse>(`/api/v1/apps/${appId}/invoices/${invoiceId}/finalize`, 'POST'),
    voidInvoice: (appId: string, invoiceId: string) =>
      req<InvoiceResponse>(`/api/v1/apps/${appId}/invoices/${invoiceId}/void`, 'POST'),

    listPayments: (appId: string, customerId?: string) =>
      req<PaymentResponse[]>(`/api/v1/apps/${appId}/payments${customerId ? `?customerId=${customerId}` : ''}`),
    createCheckout: (
      appId: string,
      customerId: string,
      body: { purpose: 'CREDIT_TOPUP' | 'INVOICE_SETTLEMENT'; amount?: number; invoiceId?: string; idempotencyKey: string }
    ) => req<PaymentResponse>(`/api/v1/apps/${appId}/customers/${customerId}/payments/checkout`, 'POST', body),
    simulatePayment: (appId: string, paymentId: string, outcome: 'SUCCESS' | 'FAILED') =>
      req<PaymentResponse>(`/api/v1/apps/${appId}/payments/${paymentId}/simulate`, 'POST', { outcome }),
    reconcilePayment: (appId: string, paymentId: string) =>
      req<PaymentResponse>(`/api/v1/apps/${appId}/payments/${paymentId}/reconcile`, 'POST'),
    cancelPayment: (appId: string, paymentId: string) =>
      req<PaymentResponse>(`/api/v1/apps/${appId}/payments/${paymentId}/cancel`, 'POST'),
    initiateRefund: (appId: string, paymentId: string, body: { idempotencyKey: string; reason?: string }) =>
      req<RefundResponse>(`/api/v1/apps/${appId}/payments/${paymentId}/refund`, 'POST', body),
    listRefunds: (appId: string) => req<RefundResponse[]>(`/api/v1/apps/${appId}/refunds`),
    retryRefund: (appId: string, refundId: string) =>
      req<RefundResponse>(`/api/v1/apps/${appId}/refunds/${refundId}/retry`, 'POST'),

    listAuditLogs: (appId: string, page = 0, size = 25) =>
      req<PagedResponse<AuditLogDto>>(`/api/v1/apps/${appId}/audit-logs?page=${page}&size=${size}`),
  };
}

export function createCustomerPortalApi(token: string, onUnauthorized: () => void) {
  const req = <T,>(path: string, method: 'GET' | 'POST' = 'GET', body?: unknown) =>
    apiRequest<T>(path, { method, body, token, onUnauthorized });

  return {
    me: () => req<CustomerResponse>('/api/v1/customer-portal/me'),
    subscription: () => req<CustomerSubscriptionOverview>('/api/v1/customer-portal/me/subscription'),
    entitlements: (featureCode?: string) =>
      req<EntitlementCheckResponse>(
        `/api/v1/customer-portal/me/entitlements${featureCode ? `?featureCode=${encodeURIComponent(featureCode)}` : ''}`
      ),
    usage: () => req<UsageAggregateResponse[]>('/api/v1/customer-portal/me/usage'),
    usageEvents: (page = 0, size = 25) =>
      req<PagedResponse<UsageEventResponse>>(`/api/v1/customer-portal/me/usage/events?page=${page}&size=${size}`),
    estimatedCharges: () => req<EstimatedChargeResponse>('/api/v1/customer-portal/me/estimated-charges'),
    wallet: (page = 0, size = 25) =>
      req<WalletSummaryResponse>(`/api/v1/customer-portal/me/wallet?page=${page}&size=${size}`),
    invoices: () => req<InvoiceResponse[]>('/api/v1/customer-portal/me/invoices'),
    invoiceDetail: (invoiceId: string) => req<InvoiceResponse>(`/api/v1/customer-portal/me/invoices/${invoiceId}`),
    gatewayMode: () => req<{ simulatorMode: boolean }>('/api/v1/customer-portal/me/payments/mode'),
    payments: () => req<PaymentResponse[]>('/api/v1/customer-portal/me/payments'),
    createCheckout: (body: {
      purpose: 'CREDIT_TOPUP' | 'INVOICE_SETTLEMENT';
      amount?: number;
      invoiceId?: string;
      idempotencyKey: string;
    }) => req<PaymentResponse>('/api/v1/customer-portal/me/payments/checkout', 'POST', body),
    verifyPayment: (body: { providerOrderId: string; providerPaymentId: string; providerSignature: string }) =>
      req<PaymentResponse>('/api/v1/customer-portal/me/payments/verify', 'POST', body),
    simulatePayment: (paymentId: string, outcome: 'SUCCESS' | 'FAILED') =>
      req<PaymentResponse>(`/api/v1/customer-portal/me/payments/${paymentId}/simulate`, 'POST', { outcome }),
    cancelPayment: (paymentId: string) =>
      req<PaymentResponse>(`/api/v1/customer-portal/me/payments/${paymentId}/cancel`, 'POST'),
  };
}
