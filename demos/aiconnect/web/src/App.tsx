import { useCallback, useEffect, useState, type FormEvent } from 'react';
import {
  aiConnectApi,
  AiConnectApiError,
  type AiUser,
  type BillingStatusResponse,
  type Conversation,
} from './api';

const SESSION_KEY = 'aiconnect_session';

interface StoredSession {
  accessToken: string;
  user: AiUser;
}

function loadSession(): StoredSession | null {
  try {
    const raw = localStorage.getItem(SESSION_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as StoredSession;
    return parsed?.accessToken && parsed?.user?.id ? parsed : null;
  } catch {
    return null;
  }
}

export default function App() {
  const [session, setSession] = useState<StoredSession | null>(() => loadSession());
  const [authTab, setAuthTab] = useState<'login' | 'register'>('login');
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [externalCustomerId, setExternalCustomerId] = useState('');
  const [authBusy, setAuthBusy] = useState(false);
  const [authError, setAuthError] = useState<string | null>(null);

  const [billingStatus, setBillingStatus] = useState<BillingStatusResponse | null>(null);
  const [billingError, setBillingError] = useState<{ code: string; message: string } | null>(null);
  const [conversations, setConversations] = useState<Conversation[]>([]);
  const [activeConvId, setActiveConvId] = useState<string>(() => crypto.randomUUID());

  const [mode, setMode] = useState<'basic' | 'advanced'>('basic');
  const [prompt, setPrompt] = useState('');
  const [simulateFailure, setSimulateFailure] = useState(false);
  const [sending, setSending] = useState(false);
  const [chatError, setChatError] = useState<{ code: string; message: string; retryable?: boolean } | null>(null);
  const [pendingRequestId, setPendingRequestId] = useState<string | null>(null);

  const handleLogout = useCallback(() => {
    if (session?.accessToken) {
      void aiConnectApi.logout(session.accessToken).catch(() => {});
    }
    localStorage.removeItem(SESSION_KEY);
    setSession(null);
    setBillingStatus(null);
    setConversations([]);
  }, [session?.accessToken]);

  const refreshWorkspace = useCallback(async () => {
    if (!session?.accessToken) return;
    setBillingError(null);
    try {
      const [statusRes, convRes] = await Promise.all([
        aiConnectApi.billingStatus(session.accessToken, handleLogout),
        aiConnectApi.conversations(session.accessToken, handleLogout),
      ]);
      setBillingStatus(statusRes);
      setConversations(convRes);
    } catch (err) {
      if (err instanceof AiConnectApiError) {
        setBillingError({ code: err.code, message: err.message });
      } else {
        setBillingError({ code: 'ERROR', message: 'Failed to load billing status' });
      }
    }
  }, [session?.accessToken, handleLogout]);

  useEffect(() => {
    if (session?.accessToken) {
      void refreshWorkspace();
    }
  }, [session?.accessToken, refreshWorkspace]);

  const handleAuthSubmit = async (e: FormEvent) => {
    e.preventDefault();
    setAuthBusy(true);
    setAuthError(null);
    try {
      const res =
        authTab === 'login'
          ? await aiConnectApi.login({ email: email.trim(), password })
          : await aiConnectApi.register({
              name: name.trim(),
              email: email.trim(),
              password,
              externalCustomerId: externalCustomerId.trim() || undefined,
            });
      localStorage.setItem(SESSION_KEY, JSON.stringify(res));
      setSession(res);
      setActiveConvId(crypto.randomUUID());
    } catch (err) {
      setAuthError(err instanceof Error ? `[${(err as AiConnectApiError).code ?? 'ERR'}] ${err.message}` : 'Authentication failed');
    } finally {
      setAuthBusy(false);
    }
  };

  const sendPrompt = async (explicitRequestId?: string) => {
    if (!session?.accessToken || !prompt.trim()) return;
    const reqId = explicitRequestId ?? crypto.randomUUID();
    setSending(true);
    setChatError(null);
    try {
      const result = await aiConnectApi.chat(
        session.accessToken,
        {
          prompt: prompt.trim(),
          mode,
          conversationId: activeConvId,
          requestId: reqId,
          simulateFailure,
        },
        handleLogout
      );
      setPrompt('');
      setSimulateFailure(false);
      setPendingRequestId(null);
      setActiveConvId(result.conversationId);
      await refreshWorkspace();
    } catch (err) {
      const apiErr = err instanceof AiConnectApiError ? err : new AiConnectApiError(500, 'ERROR', 'Request failed');
      const retryable = apiErr.code === 'BILLING_COMMIT_UNCERTAIN' || apiErr.status >= 500 || apiErr.status === 0;
      if (retryable) {
        setPendingRequestId(reqId);
      } else {
        setPendingRequestId(null);
      }
      setChatError({ code: apiErr.code, message: apiErr.message, retryable });
      await refreshWorkspace();
    } finally {
      setSending(false);
    }
  };

  if (!session) {
    return (
      <div className="min-h-screen bg-slate-950 flex items-center justify-center p-4">
        <div className="max-w-md w-full bg-slate-900 border border-slate-800 rounded-2xl p-8 space-y-6 shadow-xl">
          <div className="space-y-1">
            <div className="inline-flex items-center gap-2 px-2.5 py-1 rounded-full bg-violet-500/10 border border-violet-500/30 text-violet-300 text-xs font-medium">
              Independent Demo App · Powered by @billing-engine/sdk
            </div>
            <h1 className="text-2xl font-bold text-white pt-1">AIConnect Workspace</h1>
            <p className="text-sm text-slate-400">
              Sign in or register an account synced with the Usage-Based Billing &amp; Entitlement Engine.
            </p>
          </div>

          <div className="flex rounded-lg bg-slate-800 p-1 text-xs font-medium">
            <button
              type="button"
              onClick={() => {
                setAuthTab('login');
                setAuthError(null);
              }}
              className={`flex-1 py-1.5 rounded-md transition-colors ${
                authTab === 'login' ? 'bg-violet-600 text-white' : 'text-slate-400 hover:text-white'
              }`}
            >
              Sign In
            </button>
            <button
              type="button"
              onClick={() => {
                setAuthTab('register');
                setAuthError(null);
              }}
              className={`flex-1 py-1.5 rounded-md transition-colors ${
                authTab === 'register' ? 'bg-violet-600 text-white' : 'text-slate-400 hover:text-white'
              }`}
            >
              Register
            </button>
          </div>

          {authError && (
            <div className="rounded-lg bg-rose-950/70 border border-rose-700 px-3.5 py-2.5 text-xs text-rose-200">
              {authError}
            </div>
          )}

          <form onSubmit={handleAuthSubmit} className="space-y-4">
            {authTab === 'register' && (
              <>
                <div>
                  <label className="block text-xs font-medium text-slate-300 mb-1">Full Name</label>
                  <input
                    type="text"
                    required
                    value={name}
                    onChange={(e) => setName(e.target.value)}
                    placeholder="Alice Sharma"
                    className="w-full px-3 py-2 rounded-lg bg-slate-950 border border-slate-700 text-sm text-white focus:outline-none focus:ring-2 focus:ring-violet-500"
                  />
                </div>
                <div>
                  <label className="block text-xs font-medium text-slate-300 mb-1">
                    External Customer ID (optional — links existing Billing Engine customer)
                  </label>
                  <input
                    type="text"
                    value={externalCustomerId}
                    onChange={(e) => setExternalCustomerId(e.target.value)}
                    placeholder="leave blank to auto-generate"
                    className="w-full px-3 py-2 rounded-lg bg-slate-950 border border-slate-700 font-mono text-xs text-white focus:outline-none focus:ring-2 focus:ring-violet-500"
                  />
                </div>
              </>
            )}

            <div>
              <label className="block text-xs font-medium text-slate-300 mb-1">Email</label>
              <input
                type="email"
                required
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                placeholder="alice@example.com"
                className="w-full px-3 py-2 rounded-lg bg-slate-950 border border-slate-700 text-sm text-white focus:outline-none focus:ring-2 focus:ring-violet-500"
              />
            </div>

            <div>
              <label className="block text-xs font-medium text-slate-300 mb-1">Password (8+ chars)</label>
              <input
                type="password"
                required
                minLength={8}
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                className="w-full px-3 py-2 rounded-lg bg-slate-950 border border-slate-700 text-sm text-white focus:outline-none focus:ring-2 focus:ring-violet-500"
              />
            </div>

            <button
              type="submit"
              disabled={authBusy}
              className="w-full py-2.5 rounded-lg bg-violet-600 hover:bg-violet-700 text-white text-sm font-medium disabled:opacity-50"
            >
              {authBusy ? 'Authenticating...' : authTab === 'login' ? 'Sign In' : 'Create AIConnect Account'}
            </button>
          </form>
        </div>
      </div>
    );
  }

  const activeConv = conversations.find((c) => c.id === activeConvId) ?? null;
  const ent = billingStatus?.entitlements;
  const wallet = billingStatus?.wallet;

  return (
    <div className="min-h-screen bg-slate-950 text-slate-100 flex flex-col lg:flex-row">
      {/* Left: Conversations Sidebar */}
      <aside className="w-full lg:w-64 bg-slate-900 border-b lg:border-b-0 lg:border-r border-slate-800 flex flex-col shrink-0">
        <div className="p-4 border-b border-slate-800 flex items-center justify-between">
          <div>
            <div className="text-sm font-bold text-white">AIConnect</div>
            <div className="text-[11px] font-mono text-violet-400 truncate max-w-[150px]">
              {session.user.externalCustomerId}
            </div>
          </div>
          <button
            type="button"
            onClick={() => {
              setActiveConvId(crypto.randomUUID());
              setChatError(null);
            }}
            className="px-2.5 py-1.5 rounded-lg bg-violet-600 hover:bg-violet-700 text-xs font-medium text-white"
          >
            + New Chat
          </button>
        </div>

        <div className="flex-1 overflow-y-auto p-3 space-y-1 max-h-48 lg:max-h-none">
          {conversations.length === 0 ? (
            <p className="text-xs text-slate-500 px-2 py-3">No conversations yet. Send a message below.</p>
          ) : (
            conversations.map((conv) => (
              <button
                key={conv.id}
                type="button"
                onClick={() => {
                  setActiveConvId(conv.id);
                  setChatError(null);
                }}
                className={`w-full text-left px-3 py-2 rounded-lg text-xs truncate transition-colors ${
                  conv.id === activeConvId
                    ? 'bg-slate-800 text-white font-medium'
                    : 'text-slate-400 hover:bg-slate-800/50 hover:text-slate-200'
                }`}
              >
                {conv.title}
              </button>
            ))
          )}
        </div>

        <div className="p-4 border-t border-slate-800 flex items-center justify-between text-xs">
          <div className="min-w-0">
            <div className="font-medium text-slate-200 truncate">{session.user.name}</div>
            <div className="text-[11px] text-slate-500 truncate">{session.user.email}</div>
          </div>
          <button
            type="button"
            onClick={handleLogout}
            className="text-slate-400 hover:text-white underline shrink-0 ml-2"
          >
            Sign out
          </button>
        </div>
      </aside>

      {/* Center: Chat Stream */}
      <main className="flex-1 flex flex-col min-w-0">
        <header className="px-4 sm:px-6 py-3 bg-slate-900/60 border-b border-slate-800 flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2">
            <span className="text-xs font-medium text-slate-400">Model Feature:</span>
            <button
              type="button"
              onClick={() => setMode('basic')}
              className={`px-3 py-1 rounded-lg text-xs font-medium border ${
                mode === 'basic'
                  ? 'bg-violet-600 border-violet-500 text-white'
                  : 'bg-slate-900 border-slate-700 text-slate-300'
              }`}
            >
              Basic AI (<span className="font-mono">basic_ai</span>)
            </button>
            <button
              type="button"
              onClick={() => setMode('advanced')}
              className={`px-3 py-1 rounded-lg text-xs font-medium border ${
                mode === 'advanced'
                  ? 'bg-violet-600 border-violet-500 text-white'
                  : 'bg-slate-900 border-slate-700 text-slate-300'
              }`}
            >
              Advanced AI (<span className="font-mono">advanced_ai</span>)
            </button>
          </div>

          <label className="flex items-center gap-2 text-xs text-amber-300">
            <input
              type="checkbox"
              checked={simulateFailure}
              onChange={(e) => setSimulateFailure(e.target.checked)}
            />
            Simulate AI failure (test reservation release)
          </label>
        </header>

        <div className="flex-1 overflow-y-auto p-4 sm:p-6 space-y-4">
          {!activeConv || activeConv.messages.length === 0 ? (
            <div className="max-w-xl mx-auto mt-10 bg-slate-900/70 border border-slate-800 rounded-2xl p-6 text-center space-y-2">
              <h2 className="text-base font-semibold text-white">Ready to test metered AI requests</h2>
              <p className="text-xs text-slate-400">
                Every prompt checks entitlements, reserves quota or prepaid credits via{' '}
                <code className="font-mono text-violet-300">@billing-engine/sdk</code>, simulates AI execution, and commits or releases usage atomically.
              </p>
            </div>
          ) : (
            activeConv.messages.map((msg) => (
              <div
                key={msg.id}
                className={`max-w-3xl rounded-2xl px-4 py-3 text-sm ${
                  msg.role === 'user'
                    ? 'ml-auto bg-violet-600 text-white'
                    : 'mr-auto bg-slate-900 border border-slate-800 text-slate-100'
                }`}
              >
                <div className="whitespace-pre-wrap">{msg.content}</div>
                {msg.billingReceipt && (
                  <div className="mt-2 pt-2 border-t border-slate-800 text-[11px] font-mono text-slate-400 flex flex-wrap gap-x-3 gap-y-1">
                    <span>evt:{msg.billingReceipt.eventId?.slice(0, 8) ?? '—'}</span>
                    <span>res:{msg.billingReceipt.reservationId.slice(0, 8)}</span>
                    <span>qty:{msg.billingReceipt.consumedQuantity}</span>
                    {msg.billingReceipt.remainingQuota != null && (
                      <span className="text-emerald-400">quota_left:{msg.billingReceipt.remainingQuota}</span>
                    )}
                    {msg.billingReceipt.walletBalance != null && (
                      <span className="text-teal-300">wallet:₹{msg.billingReceipt.walletBalance.toFixed(2)}</span>
                    )}
                    {msg.billingReceipt.duplicate && <span className="text-amber-300">[IDEMPOTENT_REPLAY]</span>}
                  </div>
                )}
              </div>
            ))
          )}

          {chatError && (
            <div className="max-w-3xl rounded-xl border border-rose-700 bg-rose-950/70 p-4 text-sm text-rose-100 space-y-2">
              <div className="flex items-center gap-2">
                <span className="font-mono text-xs font-bold px-2 py-0.5 rounded bg-rose-900 text-rose-200">
                  {chatError.code}
                </span>
                <span className="font-semibold">Request Rejected / Interrupted</span>
              </div>
              <p className="text-xs text-rose-200">{chatError.message}</p>
              {chatError.retryable && pendingRequestId && (
                <button
                  type="button"
                  disabled={sending}
                  onClick={() => void sendPrompt(pendingRequestId)}
                  className="px-3 py-1.5 rounded-lg bg-amber-500 text-slate-950 text-xs font-semibold hover:bg-amber-400"
                >
                  Retry Safely (Same requestId)
                </button>
              )}
            </div>
          )}
        </div>

        <form
          onSubmit={(e) => {
            e.preventDefault();
            void sendPrompt();
          }}
          className="p-4 border-t border-slate-800 bg-slate-900/50 flex gap-2"
        >
          <input
            type="text"
            value={prompt}
            onChange={(e) => setPrompt(e.target.value)}
            placeholder={`Ask AIConnect (${mode === 'advanced' ? 'Advanced AI' : 'Basic AI'})...`}
            className="flex-1 px-4 py-2.5 rounded-xl bg-slate-950 border border-slate-700 text-sm text-white focus:outline-none focus:ring-2 focus:ring-violet-500"
          />
          <button
            type="submit"
            disabled={sending || !prompt.trim()}
            className="px-5 py-2.5 rounded-xl bg-violet-600 hover:bg-violet-700 text-white text-sm font-medium disabled:opacity-50"
          >
            {sending ? 'Metering...' : 'Send'}
          </button>
        </form>
      </main>

      {/* Right: Live Billing Engine Telemetry Sidebar */}
      <aside className="w-full lg:w-80 bg-slate-900 border-t lg:border-t-0 lg:border-l border-slate-800 p-5 space-y-5 shrink-0">
        <div className="flex items-center justify-between">
          <h2 className="text-xs font-semibold uppercase tracking-wider text-slate-400">
            Live Billing Telemetry
          </h2>
          <button
            type="button"
            onClick={() => void refreshWorkspace()}
            className="text-xs text-violet-400 hover:underline"
          >
            Refresh
          </button>
        </div>

        {billingError && (
          <div className="rounded-lg bg-rose-950/70 border border-rose-700 p-3 text-xs text-rose-200">
            <span className="font-mono font-bold">[{billingError.code}]</span> {billingError.message}
          </div>
        )}

        <div className="bg-slate-950 border border-slate-800 rounded-xl p-4 space-y-2 text-xs">
          <div className="text-slate-400 uppercase font-semibold text-[10px]">Subscription Plan</div>
          {ent?.hasActiveSubscription ? (
            <>
              <div className="flex items-center justify-between">
                <span className="text-sm font-semibold text-white">{ent.planName}</span>
                <span className="px-2 py-0.5 rounded-full text-[10px] font-mono bg-emerald-500/10 text-emerald-300 border border-emerald-500/30">
                  {ent.billingMode}
                </span>
              </div>
              <div className="font-mono text-slate-500">{ent.planCode}</div>
            </>
          ) : (
            <div className="text-amber-300">No active subscription assigned yet.</div>
          )}
        </div>

        <div className="bg-slate-950 border border-slate-800 rounded-xl p-4 space-y-2 text-xs">
          <div className="text-slate-400 uppercase font-semibold text-[10px]">Prepaid Credit Wallet</div>
          <div className="text-xl font-bold font-mono text-teal-300">
            {wallet ? `${wallet.currency} ${wallet.availableBalance.toFixed(2)}` : '—'}
          </div>
          {wallet && (
            <div className="text-slate-500">
              Balance: {wallet.balance.toFixed(2)} · Reserved: {wallet.reservedBalance.toFixed(2)}
            </div>
          )}
        </div>

        <div className="bg-slate-950 border border-slate-800 rounded-xl p-4 space-y-3 text-xs">
          <div className="text-slate-400 uppercase font-semibold text-[10px]">Quota Status</div>
          {ent?.quotas?.length ? (
            ent.quotas.map((q) => {
              const total = q.usedQuantity + q.reservedQuantity;
              const pct = q.hardLimit && q.hardLimit > 0 ? Math.min(100, (total / q.hardLimit) * 100) : 0;
              return (
                <div key={q.metricCode} className="space-y-1">
                  <div className="flex justify-between font-mono">
                    <span className="text-slate-200">{q.metricCode}</span>
                    <span className={q.remainingQuota === 0 ? 'text-rose-400 font-bold' : 'text-slate-400'}>
                      {q.hardLimit != null ? `${q.usedQuantity} / ${q.hardLimit}` : `${q.usedQuantity} used`}
                    </span>
                  </div>
                  {q.hardLimit != null && (
                    <div className="w-full h-1.5 bg-slate-800 rounded-full overflow-hidden">
                      <div
                        className={`h-full ${pct >= 100 ? 'bg-rose-500' : pct >= 75 ? 'bg-amber-500' : 'bg-emerald-500'}`}
                        style={{ width: `${pct}%` }}
                      />
                    </div>
                  )}
                </div>
              );
            })
          ) : (
            <p className="text-slate-500">No metered quotas on current plan.</p>
          )}
        </div>

        <div className="bg-slate-950 border border-slate-800 rounded-xl p-4 space-y-2 text-xs">
          <div className="text-slate-400 uppercase font-semibold text-[10px]">Feature Entitlements</div>
          {ent && Object.keys(ent.features).length > 0 ? (
            <div className="space-y-1.5">
              {Object.entries(ent.features).map(([f, enabled]) => (
                <div key={f} className="flex justify-between items-center font-mono">
                  <span className="text-slate-300">{f}</span>
                  <span
                    className={`px-2 py-0.5 rounded text-[10px] ${
                      enabled ? 'bg-emerald-500/15 text-emerald-300' : 'bg-rose-500/15 text-rose-300'
                    }`}
                  >
                    {enabled ? 'ALLOWED' : 'RESTRICTED'}
                  </span>
                </div>
              ))}
            </div>
          ) : (
            <p className="text-slate-500">No features configured.</p>
          )}
        </div>

        {billingStatus?.billingPortalUrl && (
          <a
            href={billingStatus.billingPortalUrl}
            target="_blank"
            rel="noreferrer"
            className="block text-center py-2 px-3 rounded-lg border border-slate-700 text-xs font-medium text-slate-200 hover:bg-slate-800"
          >
            Open Billing Customer Portal &rarr;
          </a>
        )}
      </aside>
    </div>
  );
}
