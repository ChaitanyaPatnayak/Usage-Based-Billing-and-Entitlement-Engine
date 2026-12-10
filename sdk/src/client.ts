import { randomUUID } from 'node:crypto';
import { BillingEngineError } from './errors.js';
import type {
  ApiEnvelope,
  AuthorizeAndConsumeRequest,
  AuthorizeAndConsumeResponse,
  BillingEngineClientConfig,
  CommitReservationRequest,
  CustomerResponse,
  EntitlementCheckResponse,
  IngestUsageEventRequest,
  ReleaseReservationRequest,
  ReservationResponse,
  ReserveUsageRequest,
  UpsertCustomerRequest,
  UsageAggregateResponse,
  UsageEventResponse,
  WalletSummaryResponse,
} from './types.js';

export class BillingEngineClient {
  private readonly baseUrl: string;
  private readonly apiKey: string;
  private readonly timeoutMs: number;
  private readonly maxRetries: number;

  constructor(config: BillingEngineClientConfig) {
    if (!config.allowUnsafeBrowser && typeof (globalThis as { window?: unknown }).window !== 'undefined') {
      throw new Error(
        'BillingEngineClient must only be used in server-side code. Never expose application API keys to browser clients.'
      );
    }
    if (!config.baseUrl?.trim()) {
      throw new Error('baseUrl is required');
    }
    if (!config.apiKey?.trim()) {
      throw new Error('apiKey is required');
    }
    this.baseUrl = config.baseUrl.replace(/\/+$/, '');
    this.apiKey = config.apiKey.trim();
    this.timeoutMs = config.timeoutMs ?? 10_000;
    this.maxRetries = Math.max(1, config.maxRetries ?? 3);
  }

  generateIdempotencyKey(prefix = 'sdk'): string {
    return `${prefix}_${randomUUID()}`;
  }

  async upsertCustomer(request: UpsertCustomerRequest): Promise<CustomerResponse> {
    return this.request('POST', '/api/v1/sdk/customers', request, false);
  }

  async getCustomer(externalCustomerId: string): Promise<CustomerResponse> {
    return this.request('GET', `/api/v1/sdk/customers/${encodeURIComponent(externalCustomerId)}`, undefined, true);
  }

  async checkEntitlements(externalCustomerId: string, featureCode?: string): Promise<EntitlementCheckResponse> {
    const qs = featureCode ? `?featureCode=${encodeURIComponent(featureCode)}` : '';
    return this.request('GET', `/api/v1/sdk/entitlements/${encodeURIComponent(externalCustomerId)}${qs}`, undefined, true);
  }

  async authorizeAndConsume(request: AuthorizeAndConsumeRequest): Promise<AuthorizeAndConsumeResponse> {
    const payload: AuthorizeAndConsumeRequest = {
      ...request,
      idempotencyKey: request.idempotencyKey ?? this.generateIdempotencyKey('auth'),
    };
    return this.request('POST', '/api/v1/sdk/usage/authorize-and-consume', payload, true);
  }

  async reserveUsage(request: ReserveUsageRequest): Promise<ReservationResponse> {
    const payload: ReserveUsageRequest = {
      ...request,
      idempotencyKey: request.idempotencyKey ?? this.generateIdempotencyKey('res'),
    };
    return this.request('POST', '/api/v1/sdk/usage/reservations', payload, true);
  }

  async commitReservation(reservationId: string, request: CommitReservationRequest): Promise<ReservationResponse> {
    const payload: CommitReservationRequest = {
      ...request,
      commitIdempotencyKey: request.commitIdempotencyKey ?? this.generateIdempotencyKey('commit'),
    };
    return this.request(
      'POST',
      `/api/v1/sdk/usage/reservations/${encodeURIComponent(reservationId)}/commit`,
      payload,
      true
    );
  }

  async releaseReservation(reservationId: string, request: ReleaseReservationRequest = {}): Promise<ReservationResponse> {
    const payload: ReleaseReservationRequest = {
      ...request,
      releaseIdempotencyKey: request.releaseIdempotencyKey ?? this.generateIdempotencyKey('rel'),
    };
    return this.request(
      'POST',
      `/api/v1/sdk/usage/reservations/${encodeURIComponent(reservationId)}/release`,
      payload,
      true
    );
  }

  async ingestUsageEvent(request: IngestUsageEventRequest): Promise<UsageEventResponse> {
    const payload: IngestUsageEventRequest = {
      ...request,
      idempotencyKey: request.idempotencyKey ?? this.generateIdempotencyKey('evt'),
    };
    return this.request('POST', '/api/v1/sdk/usage/events', payload, true);
  }

  async getCustomerUsage(externalCustomerId: string): Promise<UsageAggregateResponse[]> {
    return this.request(
      'GET',
      `/api/v1/sdk/usage/customers/${encodeURIComponent(externalCustomerId)}`,
      undefined,
      true
    );
  }

  async getCustomerWallet(externalCustomerId: string, page = 0, size = 25): Promise<WalletSummaryResponse> {
    return this.request(
      'GET',
      `/api/v1/sdk/customers/${encodeURIComponent(externalCustomerId)}/wallet?page=${page}&size=${size}`,
      undefined,
      true
    );
  }

  private async request<T>(method: 'GET' | 'POST', path: string, body: unknown, idempotent: boolean): Promise<T> {
    const attempts = idempotent ? this.maxRetries : 1;
    let lastError: BillingEngineError | undefined;

    for (let attempt = 1; attempt <= attempts; attempt++) {
      try {
        const res = await fetch(`${this.baseUrl}${path}`, {
          method,
          headers: {
            'X-API-Key': this.apiKey,
            ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
          },
          body: body !== undefined ? JSON.stringify(body) : undefined,
          signal: AbortSignal.timeout(this.timeoutMs),
        });

        let envelope: ApiEnvelope<T> | undefined;
        try {
          envelope = (await res.json()) as ApiEnvelope<T>;
        } catch {
          // Non-JSON response
        }

        if (!res.ok || !envelope?.success) {
          const err = new BillingEngineError(
            res.status,
            envelope?.error?.code ?? 'HTTP_ERROR',
            envelope?.error?.message ?? `Request failed with status ${res.status}`
          );
          if (err.isRetryable && attempt < attempts) {
            lastError = err;
            await sleepWithJitter(attempt);
            continue;
          }
          throw err;
        }

        return envelope.data as T;
      } catch (err) {
        if (err instanceof BillingEngineError) {
          throw err;
        }
        const netErr = new BillingEngineError(
          0,
          'NETWORK_ERROR',
          err instanceof Error ? err.message : 'Network request failed'
        );
        if (attempt < attempts) {
          lastError = netErr;
          await sleepWithJitter(attempt);
          continue;
        }
        throw netErr;
      }
    }

    throw lastError ?? new BillingEngineError(0, 'UNKNOWN_ERROR', 'Request failed');
  }
}

function sleepWithJitter(attempt: number): Promise<void> {
  const baseMs = 100 * Math.pow(2, attempt - 1);
  const jitterMs = Math.floor(Math.random() * 50);
  return new Promise((resolve) => setTimeout(resolve, baseMs + jitterMs));
}
