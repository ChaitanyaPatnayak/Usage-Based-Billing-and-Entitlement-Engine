export interface ApiErrorPayload {
  code: string;
  message: string;
}

export interface ApiEnvelope<T> {
  success: boolean;
  data?: T;
  error?: ApiErrorPayload;
  timestamp: string;
}

export interface HealthResponse {
  status: string;
  service: string;
  timestamp: string;
}

export type PrincipalRole = 'DEVELOPER' | 'CUSTOMER';

export interface DeveloperProfile {
  id: string;
  email: string;
  fullName: string;
}

export interface DeveloperAuthResponse {
  accessToken: string;
  developer: DeveloperProfile;
}

export interface CustomerProfile {
  id: string;
  applicationId: string;
  externalCustomerId: string;
  name: string;
  email: string;
}

export interface CustomerAuthResponse {
  accessToken: string;
  customer: CustomerProfile;
}

export interface ApplicationResponse {
  id: string;
  name: string;
  slug: string;
  currency: string;
  lateEventPolicy: 'ROLL_TO_CURRENT_PERIOD' | 'REJECT_AFTER_FINALIZATION';
  lateEventMaxDays: number;
  status: string;
  createdAt: string;
}

export interface ApiKeySummaryResponse {
  id: string;
  name: string;
  keyPrefix: string;
  scopes: string | null;
  revokedAt: string | null;
  lastUsedAt: string | null;
  createdAt: string;
}

export interface CreatedApiKeyResponse {
  id: string;
  name: string;
  keyPrefix: string;
  rawKey: string;
  scopes: string | null;
  createdAt: string;
}

export interface CustomerResponse {
  id: string;
  applicationId: string;
  externalCustomerId: string;
  name: string;
  email: string | null;
  status: string;
  createdAt: string;
  updatedAt: string;
}

export interface BillableMetricResponse {
  id: string;
  applicationId: string;
  code: string;
  name: string;
  aggregationType: 'SUM' | 'COUNT' | 'MAX';
  unitLabel: string;
  createdAt: string;
}

export type BillingMode = 'POSTPAID' | 'PREPAID';
export type BillingInterval = 'MONTHLY' | 'YEARLY';
export type PricingModel = 'PER_UNIT' | 'INCLUDED_WITH_OVERAGE' | 'GRADUATED';

export interface PlanFeatureResponse {
  id: string;
  featureCode: string;
  featureName: string;
  enabled: boolean;
}

export interface PricingTierResponse {
  tierOrder: number;
  upToQuantity: number | null;
  unitPrice: number;
}

export interface PlanMetricPricingResponse {
  id: string;
  metricId: string;
  metricCode: string;
  pricingModel: PricingModel;
  includedQuantity: number;
  hardLimit: number | null;
  unitPrice: number;
  tiers: PricingTierResponse[];
}

export interface PlanVersionResponse {
  id: string;
  planId: string;
  versionNumber: number;
  basePrice: number;
  published: boolean;
  createdAt: string;
  features: PlanFeatureResponse[];
  metricPricings: PlanMetricPricingResponse[];
}

export interface PlanResponse {
  id: string;
  applicationId: string;
  code: string;
  name: string;
  billingMode: BillingMode;
  billingInterval: BillingInterval;
  active: boolean;
  createdAt: string;
  latestVersion: PlanVersionResponse | null;
}

export interface SubscriptionResponse {
  id: string;
  applicationId: string;
  customerId: string;
  planId: string;
  planCode: string;
  planName: string;
  planVersionId: string;
  planVersionNumber: number;
  billingMode: BillingMode;
  billingInterval: BillingInterval;
  status: 'ACTIVE' | 'CANCELLED' | 'EXPIRED';
  currentPeriodStart: string;
  currentPeriodEnd: string;
  startedAt: string;
  cancelledAt: string | null;
}

export interface SubscriptionHistoryResponse {
  id: string;
  subscriptionId: string;
  fromPlanVersionId: string | null;
  toPlanVersionId: string;
  action: string;
  changedAt: string;
}

export interface SubscriptionDetailResponse {
  subscription: SubscriptionResponse;
  history: SubscriptionHistoryResponse[];
}

export interface CustomerSubscriptionOverview {
  activeSubscription: SubscriptionDetailResponse | null;
  subscriptions: SubscriptionDetailResponse[];
}

export interface QuotaStatusItem {
  metricCode: string;
  usedQuantity: number;
  reservedQuantity: number;
  includedQuantity: number;
  hardLimit: number | null;
  remainingQuota: number | null;
}

export interface EntitlementCheckResponse {
  customerId: string;
  externalCustomerId: string;
  hasActiveSubscription: boolean;
  planCode: string | null;
  planName: string | null;
  billingMode: BillingMode | null;
  periodStart: string | null;
  periodEnd: string | null;
  allowed: boolean;
  denialReason: string | null;
  features: Record<string, boolean>;
  quotas: QuotaStatusItem[];
}

export interface UsageAggregateResponse {
  id: string;
  customerId: string;
  externalCustomerId: string;
  metricCode: string;
  metricName: string;
  unitLabel: string;
  periodStart: string;
  periodEnd: string;
  totalQuantity: number;
  reservedQuantity: number;
  eventCount: number;
  updatedAt: string;
}

export interface UsageEventResponse {
  eventId: string;
  applicationId: string;
  customerId: string;
  externalCustomerId: string;
  metricCode: string;
  quantity: number;
  occurredAt: string;
  receivedAt: string;
  attributedPeriodStart: string;
  attributedPeriodEnd: string;
  attributionStatus: string;
  duplicate: boolean;
}

export interface PagedResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface WalletTransactionResponse {
  id: string;
  walletId: string;
  txType: string;
  direction: 'CREDIT' | 'DEBIT';
  amount: number;
  balanceAfter: number;
  idempotencyKey: string;
  referenceType: string | null;
  referenceId: string | null;
  description: string | null;
  createdAt: string;
}

export interface WalletSummaryResponse {
  walletId: string | null;
  customerId: string;
  currency: string;
  balance: number;
  reservedBalance: number;
  availableBalance: number;
  recentTransactions: WalletTransactionResponse[];
  page: number;
  size: number;
  totalTransactions: number;
}

export interface InvoiceLineItemResponse {
  id: string;
  lineType: string;
  metricCode: string | null;
  description: string;
  quantity: number;
  unitPriceSnapshot: number;
  amount: number;
  pricingSnapshotJson: Record<string, unknown> | null;
}

export interface InvoiceResponse {
  id: string;
  applicationId: string;
  customerId: string;
  subscriptionId: string;
  invoiceNumber: string;
  billingMode: BillingMode;
  currency: string;
  periodStart: string;
  periodEnd: string;
  subtotal: number;
  prepaidApplied: number;
  totalDue: number;
  status: 'DRAFT' | 'FINALIZED' | 'VOID';
  paymentStatus: 'UNPAID' | 'PENDING' | 'PAID' | 'NOT_REQUIRED';
  finalizedAt: string | null;
  paidAt: string | null;
  createdAt: string;
  lineItems: InvoiceLineItemResponse[];
  duplicate: boolean;
}

export interface EstimatedLineItemResponse {
  lineType: string;
  metricCode: string | null;
  description: string;
  pricingModel: PricingModel | null;
  consumedQuantity: number;
  reservedQuantity: number;
  includedQuantity: number | null;
  hardLimit: number | null;
  unitPrice: number;
  amount: number;
}

export interface EstimatedChargeResponse {
  hasActiveSubscription: boolean;
  customerId: string;
  subscriptionId: string | null;
  planCode: string | null;
  planName: string | null;
  planVersionNumber: number | null;
  billingMode: BillingMode | null;
  billingInterval: BillingInterval | null;
  currency: string;
  periodStart: string | null;
  periodEnd: string | null;
  activePeriodWindow: boolean;
  subtotal: number;
  prepaidApplied: number;
  estimatedTotalDue: number;
  lineItems: EstimatedLineItemResponse[];
  generatedAt: string;
}

export interface PaymentAttemptResponse {
  id: string;
  providerPaymentId: string;
  status: string;
  failureCode: string | null;
  failureReason: string | null;
  createdAt: string;
}

export interface RefundResponse {
  id: string;
  paymentId: string;
  provider: string;
  providerPaymentId: string;
  providerRefundId: string | null;
  amount: number;
  currency: string;
  status: string;
  reason: string | null;
  idempotencyKey: string;
  createdAt: string;
  processedAt: string | null;
  duplicate: boolean;
}

export interface PaymentResponse {
  id: string;
  applicationId: string;
  customerId: string;
  purpose: 'CREDIT_TOPUP' | 'INVOICE_SETTLEMENT';
  invoiceId: string | null;
  provider: string;
  providerOrderId: string | null;
  successfulProviderPaymentId: string | null;
  razorpayKeyId: string;
  amount: number;
  amountInPaise: number;
  currency: string;
  status: string;
  lastFailureReason: string | null;
  expiresAt: string;
  createdAt: string;
  attempts: PaymentAttemptResponse[];
  refunds: RefundResponse[];
  duplicate: boolean;
}

export interface DailyUsagePoint {
  day: string;
  metricCode: string;
  eventCount: number;
  totalQuantity: number;
}

export interface MetricUsageSummary {
  metricCode: string;
  metricName: string;
  unitLabel: string;
  eventCount: number;
  totalQuantity: number;
}

export interface AnalyticsOverviewResponse {
  applicationId: string;
  currency: string;
  simulatorMode: boolean;
  totalCustomers: number;
  activeCustomers: number;
  activeSubscriptions: number;
  prepaidSubscriptions: number;
  postpaidSubscriptions: number;
  draftInvoices: number;
  finalizedInvoices: number;
  paidInvoices: number;
  unpaidInvoices: number;
  totalBilledAmount: number;
  totalCollectedAmount: number;
  totalOutstandingAmount: number;
  succeededPayments: number;
  pendingPayments: number;
  refundedPayments: number;
  totalPaymentVolume: number;
  totalUsageEvents: number;
  totalUsageQuantity: number;
  dailyUsage: DailyUsagePoint[];
  metricBreakdown: MetricUsageSummary[];
  generatedAt: string;
}

export interface AuditLogDto {
  id: string;
  applicationId: string;
  actorType: string;
  actorId: string;
  action: string;
  resourceType: string;
  resourceId: string | null;
  details: Record<string, unknown> | null;
  createdAt: string;
}
