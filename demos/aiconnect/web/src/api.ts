export interface AiUser {
  id: string;
  email: string;
  name: string;
  externalCustomerId: string;
}

export interface AuthResponse {
  accessToken: string;
  user: AiUser;
}

export interface ChatBillingReceipt {
  reservationId: string;
  eventId: string | null;
  metricCode: string;
  featureCode: string;
  consumedQuantity: number;
  remainingQuota: number | null;
  walletBalance: number | null;
  duplicate: boolean;
}

export interface ChatMessage {
  id: string;
  requestId: string;
  role: 'user' | 'assistant' | 'system_error';
  mode: 'basic' | 'advanced';
  content: string;
  billingReceipt?: ChatBillingReceipt;
  createdAt: string;
}

export interface Conversation {
  id: string;
  userId: string;
  title: string;
  messages: ChatMessage[];
  createdAt: string;
  updatedAt: string;
}

export interface BillingStatusResponse {
  externalCustomerId: string;
  metricCode: string;
  billingPortalUrl: string;
  entitlements: {
    hasActiveSubscription: boolean;
    planCode: string | null;
    planName: string | null;
    billingMode: 'POSTPAID' | 'PREPAID' | null;
    periodStart: string | null;
    periodEnd: string | null;
    allowed: boolean;
    denialReason: string | null;
    features: Record<string, boolean>;
    quotas: Array<{
      metricCode: string;
      usedQuantity: number;
      reservedQuantity: number;
      includedQuantity: number;
      hardLimit: number | null;
      remainingQuota: number | null;
    }>;
  };
  usage: Array<{
    id: string;
    metricCode: string;
    metricName: string;
    unitLabel: string;
    totalQuantity: number;
    reservedQuantity: number;
    eventCount: number;
    periodStart: string;
    periodEnd: string;
  }>;
  wallet: {
    currency: string;
    balance: number;
    reservedBalance: number;
    availableBalance: number;
  };
}

export class AiConnectApiError extends Error {
  readonly status: number;
  readonly code: string;

  constructor(status: number, code: string, message: string) {
    super(message);
    this.status = status;
    this.code = code;
  }
}

async function req<T>(
  path: string,
  options: { method?: string; body?: unknown; token?: string | null; onUnauthorized?: () => void } = {}
): Promise<T> {
  const headers: Record<string, string> = {};
  if (options.token) headers['Authorization'] = `Bearer ${options.token}`;
  if (options.body !== undefined) headers['Content-Type'] = 'application/json';

  let res: Response;
  try {
    res = await fetch(path, {
      method: options.method ?? 'GET',
      headers,
      body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
    });
  } catch (err) {
    throw new AiConnectApiError(
      0,
      'AICONNECT_OFFLINE',
      err instanceof Error ? err.message : 'Unable to reach AIConnect backend server'
    );
  }

  let json: { success?: boolean; data?: T; error?: { code: string; message: string } } | undefined;
  try {
    json = await res.json();
  } catch {
    // non-json response
  }

  if (res.status === 401 && options.onUnauthorized) {
    options.onUnauthorized();
  }

  if (!res.ok || !json?.success) {
    throw new AiConnectApiError(
      res.status,
      json?.error?.code ?? `HTTP_${res.status}`,
      json?.error?.message ?? (res.statusText || 'Request failed')
    );
  }

  return json.data as T;
}

export const aiConnectApi = {
  register: (body: { name: string; email: string; password: string; externalCustomerId?: string }) =>
    req<AuthResponse>('/aiconnect/api/auth/register', { method: 'POST', body }),

  login: (body: { email: string; password: string }) =>
    req<AuthResponse>('/aiconnect/api/auth/login', { method: 'POST', body }),

  logout: (token: string) =>
    req<{ loggedOut: boolean }>('/aiconnect/api/auth/logout', { method: 'POST', token }),

  billingStatus: (token: string, onUnauthorized: () => void) =>
    req<BillingStatusResponse>('/aiconnect/api/billing-status', { token, onUnauthorized }),

  conversations: (token: string, onUnauthorized: () => void) =>
    req<Conversation[]>('/aiconnect/api/conversations', { token, onUnauthorized }),

  chat: (
    token: string,
    body: {
      prompt: string;
      mode: 'basic' | 'advanced';
      conversationId?: string;
      requestId: string;
      simulateFailure?: boolean;
    },
    onUnauthorized: () => void
  ) =>
    req<{
      conversationId: string;
      conversation: Conversation;
      userMessage: ChatMessage;
      assistantMessage: ChatMessage;
      duplicate: boolean;
    }>('/aiconnect/api/chat', { method: 'POST', body, token, onUnauthorized }),
};
