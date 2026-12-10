import {
  BillingEngineClient,
  BillingEngineError,
  type CommitReservationRequest,
  type CustomerResponse,
  type EntitlementCheckResponse,
  type ReleaseReservationRequest,
  type ReservationResponse,
  type ReserveUsageRequest,
  type UpsertCustomerRequest,
  type UsageAggregateResponse,
  type WalletSummaryResponse,
} from '@billing-engine/sdk';

export interface BillingClientPort {
  upsertCustomer(request: UpsertCustomerRequest): Promise<CustomerResponse>;
  getCustomer(externalCustomerId: string): Promise<CustomerResponse>;
  checkEntitlements(externalCustomerId: string, featureCode?: string): Promise<EntitlementCheckResponse>;
  reserveUsage(request: ReserveUsageRequest): Promise<ReservationResponse>;
  commitReservation(reservationId: string, request: CommitReservationRequest): Promise<ReservationResponse>;
  releaseReservation(reservationId: string, request?: ReleaseReservationRequest): Promise<ReservationResponse>;
  getCustomerUsage(externalCustomerId: string): Promise<UsageAggregateResponse[]>;
  getCustomerWallet(externalCustomerId: string, page?: number, size?: number): Promise<WalletSummaryResponse>;
}

export function createSdkBillingClient(baseUrl: string, apiKey: string): BillingClientPort {
  return new BillingEngineClient({
    baseUrl,
    apiKey,
    timeoutMs: 8000,
    maxRetries: 3,
    allowUnsafeBrowser: false,
  });
}

export interface MappedBillingFailure {
  httpStatus: number;
  code: string;
  message: string;
  uncertain: boolean;
}

export function mapBillingError(err: unknown): MappedBillingFailure {
  if (err instanceof BillingEngineError) {
    if (err.isQuotaExceeded) {
      return {
        httpStatus: 429,
        code: err.code || 'QUOTA_EXCEEDED',
        message: err.message,
        uncertain: false,
      };
    }
    if (err.isInsufficientCredits) {
      return {
        httpStatus: 402,
        code: err.code || 'INSUFFICIENT_CREDITS',
        message: err.message,
        uncertain: false,
      };
    }
    if (err.isNotEntitled) {
      return {
        httpStatus: 403,
        code: err.code,
        message: err.message,
        uncertain: false,
      };
    }
    if (err.httpStatus === 0 || err.httpStatus >= 500) {
      return {
        httpStatus: 503,
        code: err.httpStatus === 0 ? 'BILLING_ENGINE_UNAVAILABLE' : err.code,
        message: err.message,
        uncertain: true,
      };
    }
    return {
      httpStatus: err.httpStatus || 400,
      code: err.code,
      message: err.message,
      uncertain: false,
    };
  }

  return {
    httpStatus: 503,
    code: 'BILLING_ENGINE_UNAVAILABLE',
    message: err instanceof Error ? err.message : 'Unable to communicate with Billing Engine',
    uncertain: true,
  };
}
