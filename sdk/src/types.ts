export interface BillingEngineClientConfig {
  baseUrl: string;
  apiKey: string;
  timeoutMs?: number;
  maxRetries?: number;
  /** Must remain false in production so API keys are never exposed in browser bundles. */
  allowUnsafeBrowser?: boolean;
}

export interface ApiEnvelope<T> {
  success: boolean;
  data?: T;
  error?: {
    code: string;
    message: string;
  };
  timestamp: string;
}

export interface UpsertCustomerRequest {
  externalCustomerId: string;
  name: string;
  email?: string;
  portalPassword?: string;
}

export interface CustomerResponse {
  id: string;
  applicationId: string;
  externalCustomerId: string;
  name: string;
  email?: string;
  status: string;
  createdAt: string;
  updatedAt: string;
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
  billingMode: 'POSTPAID' | 'PREPAID' | null;
  periodStart: string | null;
  periodEnd: string | null;
  allowed: boolean;
  denialReason: string | null;
  features: Record<string, boolean>;
  quotas: QuotaStatusItem[];
}

export interface AuthorizeAndConsumeRequest {
  externalCustomerId: string;
  metricCode: string;
  quantity: number;
  featureCode?: string;
  idempotencyKey?: string;
}

export interface AuthorizeAndConsumeResponse {
  authorized: boolean;
  eventId: string;
  customerId: string;
  metricCode: string;
  consumedQuantity: number;
  totalUsed: number | null;
  hardLimit: number | null;
  remainingQuota: number | null;
  walletBalance: number | null;
  duplicate: boolean;
}

export interface ReserveUsageRequest {
  externalCustomerId: string;
  metricCode: string;
  estimatedQuantity: number;
  featureCode?: string;
  idempotencyKey?: string;
  ttlSeconds?: number;
}

export interface CommitReservationRequest {
  actualQuantity: number;
  commitIdempotencyKey?: string;
}

export interface ReleaseReservationRequest {
  releaseIdempotencyKey?: string;
  reason?: string;
}

export interface ReservationResponse {
  reservationId: string;
  customerId: string;
  externalCustomerId: string;
  metricCode: string;
  status: 'RESERVED' | 'COMMITTED' | 'RELEASED' | 'EXPIRED';
  reservedQuantity: number;
  committedQuantity: number | null;
  reservedAmount: number;
  committedAmount: number | null;
  remainingQuota: number | null;
  walletBalance: number | null;
  eventId: string | null;
  expiresAt: string;
  resolvedAt: string | null;
  duplicate: boolean;
}

export interface IngestUsageEventRequest {
  externalCustomerId: string;
  metricCode: string;
  quantity: number;
  idempotencyKey?: string;
  occurredAt?: string;
  metadata?: Record<string, unknown>;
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

export interface WalletTransactionResponse {
  id: string;
  walletId: string;
  txType: 'CREDIT_GRANT' | 'CREDIT_PURCHASE' | 'USAGE_DEBIT' | 'REFUND' | 'ADJUSTMENT';
  direction: 'CREDIT' | 'DEBIT';
  amount: number;
  balanceAfter: number;
  idempotencyKey: string;
  referenceType: string;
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
