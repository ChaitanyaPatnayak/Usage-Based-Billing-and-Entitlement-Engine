import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { useCustomerAuth } from '../../auth/customerAuth';
import { CheckoutModal } from '../../components/portal/CheckoutModal';
import { DataTable } from '../../components/ui/DataTable';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorBanner } from '../../components/ui/ErrorBanner';
import { LoadingState } from '../../components/ui/LoadingState';
import { MetricCard } from '../../components/ui/MetricCard';
import { StatusBadge } from '../../components/ui/StatusBadge';
import { SuccessBanner } from '../../components/ui/SuccessBanner';
import { WalletIcon } from '../../components/ui/Icons';
import { formatCurrency, formatDateTime, shortId } from '../../lib/format';
import type {
  CustomerSubscriptionOverview,
  PaymentResponse,
  WalletSummaryResponse,
} from '../../types/api';

export function PortalWalletPage() {
  const { api } = useCustomerAuth();
  const [wallet, setWallet] = useState<WalletSummaryResponse | null>(null);
  const [subOverview, setSubOverview] = useState<CustomerSubscriptionOverview | null>(null);
  const [payments, setPayments] = useState<PaymentResponse[]>([]);
  const [simulatorMode, setSimulatorMode] = useState(false);
  const [page, setPage] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [success, setSuccess] = useState<string | null>(null);

  const [amount, setAmount] = useState('100.00');
  const [draftIdempotencyKey, setDraftIdempotencyKey] = useState(() => `topup-${crypto.randomUUID()}`);
  const [creating, setCreating] = useState(false);
  const [activeCheckout, setActiveCheckout] = useState<PaymentResponse | null>(null);

  const loadData = useCallback(async () => {
    if (!api) return;
    setLoading(true);
    setError(null);
    try {
      const [walRes, subRes, modeRes, payRes] = await Promise.all([
        api.wallet(page, 20),
        api.subscription(),
        api.gatewayMode(),
        api.payments(),
      ]);
      setWallet(walRes);
      setSubOverview(subRes);
      setSimulatorMode(modeRes.simulatorMode);
      setPayments(payRes.filter((p) => p.purpose === 'CREDIT_TOPUP'));
    } catch (err) {
      setError(err);
    } finally {
      setLoading(false);
    }
  }, [api, page]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const handleTopupCheckout = async (e: FormEvent) => {
    e.preventDefault();
    if (!api) return;
    setError(null);
    setSuccess(null);

    const parsed = Number(amount);
    if (!Number.isFinite(parsed) || parsed < 1) {
      setError(new Error('Top-up amount must be at least 1.00 INR.'));
      return;
    }

    setCreating(true);
    try {
      const order = await api.createCheckout({
        purpose: 'CREDIT_TOPUP',
        amount: parsed,
        idempotencyKey: draftIdempotencyKey,
      });
      setActiveCheckout(order);
      await loadData();
    } catch (err) {
      setError(err);
    } finally {
      setCreating(false);
    }
  };

  const handleCheckoutUpdated = async (updated: PaymentResponse) => {
    setActiveCheckout(updated);
    if (updated.status === 'SUCCEEDED') {
      setSuccess(`Added ${formatCurrency(updated.amount, updated.currency)} to your prepaid wallet.`);
      setDraftIdempotencyKey(`topup-${crypto.randomUUID()}`);
    } else if (updated.status === 'CANCELLED' || updated.status === 'EXPIRED') {
      setDraftIdempotencyKey(`topup-${crypto.randomUUID()}`);
    }
    await loadData();
  };

  const activeSub = subOverview?.activeSubscription?.subscription ?? null;
  const currency = wallet?.currency ?? 'INR';
  const totalPages = wallet ? Math.max(1, Math.ceil(wallet.totalTransactions / wallet.size)) : 1;

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-bold text-slate-900">Prepaid Credit Wallet</h1>
        <p className="text-sm text-slate-500">
          View your prepaid balance, reserved holds, purchase credits, and audit the immutable ledger.
        </p>
      </div>

      <ErrorBanner error={error} onRetry={() => void loadData()} />
      <SuccessBanner message={success} onDismiss={() => setSuccess(null)} />

      {loading && !wallet ? (
        <LoadingState rows={5} label="Loading wallet balance and ledger..." />
      ) : (
        <>
          {activeSub && (
            <div
              className={`rounded-xl border px-4 py-3 text-xs sm:text-sm flex flex-wrap items-center justify-between gap-2 ${
                activeSub.billingMode === 'PREPAID'
                  ? 'bg-teal-50 border-teal-200 text-teal-900'
                  : 'bg-indigo-50 border-indigo-200 text-indigo-900'
              }`}
            >
              <div>
                <span className="font-semibold">
                  {activeSub.billingMode === 'PREPAID' ? 'Prepaid Billing Active:' : 'Postpaid Billing Active:'}
                </span>{' '}
                {activeSub.billingMode === 'PREPAID'
                  ? `Your plan "${activeSub.planName}" deducts metered usage directly from your available prepaid credits in real time.`
                  : `Your plan "${activeSub.planName}" bills metered usage on end-of-period postpaid invoices rather than deducting from your credit wallet.`}
              </div>
              <StatusBadge status={activeSub.billingMode} />
            </div>
          )}

          <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
            <MetricCard
              label="Total Balance"
              value={formatCurrency(wallet?.balance ?? 0, currency)}
              subtext="Current settled ledger balance"
              accent="slate"
              icon={<WalletIcon className="w-4 h-4" />}
            />
            <MetricCard
              label="Reserved Hold"
              value={formatCurrency(wallet?.reservedBalance ?? 0, currency)}
              subtext="In-flight authorized reservations"
              accent="amber"
            />
            <MetricCard
              label="Available Balance"
              value={formatCurrency(wallet?.availableBalance ?? 0, currency)}
              subtext="Spendable balance for prepaid requests"
              accent="emerald"
            />
          </div>

          {/* Buy Prepaid Credits Form */}
          <form onSubmit={handleTopupCheckout} className="bg-white border border-slate-200 rounded-xl p-6 space-y-4">
            <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-2">
              <div>
                <h2 className="text-base font-semibold text-slate-900">Purchase Prepaid Credits</h2>
                <p className="text-xs text-slate-500">
                  Minimum 1.00 {currency}, up to 2 decimal places. Mode: {simulatorMode ? 'Simulator' : 'Razorpay'}.
                </p>
              </div>
              <div className="flex gap-1.5">
                {['50.00', '100.00', '500.00'].map((preset) => (
                  <button
                    key={preset}
                    type="button"
                    onClick={() => {
                      setAmount(preset);
                      setDraftIdempotencyKey(`topup-${crypto.randomUUID()}`);
                    }}
                    className={`px-2.5 py-1 rounded-lg border text-xs font-mono ${
                      amount === preset
                        ? 'bg-emerald-50 border-emerald-400 text-emerald-800 font-semibold'
                        : 'border-slate-200 text-slate-600 hover:bg-slate-50'
                    }`}
                  >
                    ₹{preset}
                  </button>
                ))}
              </div>
            </div>

            <div className="flex flex-col sm:flex-row sm:items-end gap-3">
              <div className="flex-1 max-w-xs">
                <label className="block text-xs font-medium text-slate-700 mb-1">
                  Top-Up Amount ({currency})
                </label>
                <input
                  type="number"
                  step="0.01"
                  min="1.00"
                  required
                  value={amount}
                  onChange={(e) => {
                    setAmount(e.target.value);
                    setDraftIdempotencyKey(`topup-${crypto.randomUUID()}`);
                  }}
                  className="w-full px-3.5 py-2 rounded-lg border border-slate-300 font-mono text-sm focus:outline-none focus:ring-2 focus:ring-emerald-500"
                />
              </div>
              <button
                type="submit"
                disabled={creating}
                className="px-4 py-2 rounded-lg bg-emerald-600 text-white text-sm font-medium hover:bg-emerald-700 disabled:opacity-50"
              >
                {creating ? 'Creating Order...' : 'Proceed to Checkout'}
              </button>
            </div>
          </form>

          {/* Pending / Recent Top-Up Orders */}
          {payments.length > 0 && (
            <div className="space-y-3">
              <h2 className="text-base font-semibold text-slate-900">Credit Top-Up Payments</h2>
              <DataTable
                rows={payments.slice(0, 10)}
                rowKey={(p) => p.id}
                columns={[
                  {
                    key: 'order',
                    header: 'Order ID',
                    render: (p) => <span className="font-mono text-xs">{p.providerOrderId ?? shortId(p.id)}</span>,
                  },
                  {
                    key: 'amt',
                    header: 'Amount',
                    align: 'right',
                    render: (p) => <span className="font-mono font-semibold">{formatCurrency(p.amount, p.currency)}</span>,
                  },
                  { key: 'status', header: 'Status', render: (p) => <StatusBadge status={p.status} /> },
                  {
                    key: 'created',
                    header: 'Created',
                    render: (p) => <span className="text-xs text-slate-500">{formatDateTime(p.createdAt)}</span>,
                  },
                  {
                    key: 'action',
                    header: 'Checkout',
                    align: 'right',
                    render: (p) =>
                      p.status === 'PENDING' || p.status === 'ATTEMPTED' ? (
                        <button
                          type="button"
                          onClick={() => setActiveCheckout(p)}
                          className="text-xs font-semibold text-emerald-700 hover:underline"
                        >
                          {p.status === 'ATTEMPTED' ? 'Retry Payment' : 'Open Checkout'}
                        </button>
                      ) : (
                        <button
                          type="button"
                          onClick={() => setActiveCheckout(p)}
                          className="text-xs text-slate-500 hover:underline"
                        >
                          Details
                        </button>
                      ),
                  },
                ]}
              />
            </div>
          )}

          {/* Wallet Ledger */}
          <div className="space-y-3">
            <h2 className="text-base font-semibold text-slate-900">Credit Transaction History</h2>
            {!wallet || wallet.recentTransactions.length === 0 ? (
              <EmptyState
                title="No wallet transactions yet"
                description="Credit grants, prepaid credit purchases, usage deductions, and refunds will appear here in chronological order."
              />
            ) : (
              <DataTable
                rows={wallet.recentTransactions}
                rowKey={(tx) => tx.id}
                pagination={{
                  page: wallet.page,
                  totalPages,
                  totalElements: wallet.totalTransactions,
                  onPageChange: (next) => setPage(next),
                }}
                columns={[
                  {
                    key: 'time',
                    header: 'Timestamp',
                    render: (tx) => <span className="text-xs text-slate-500">{formatDateTime(tx.createdAt)}</span>,
                  },
                  { key: 'type', header: 'Type', render: (tx) => <span className="font-mono text-xs">{tx.txType}</span> },
                  { key: 'dir', header: 'Direction', render: (tx) => <StatusBadge status={tx.direction} /> },
                  {
                    key: 'amt',
                    header: 'Amount',
                    align: 'right',
                    render: (tx) => (
                      <span
                        className={`font-mono font-semibold ${
                          tx.direction === 'CREDIT' ? 'text-emerald-700' : 'text-amber-800'
                        }`}
                      >
                        {tx.direction === 'CREDIT' ? '+' : '-'}
                        {formatCurrency(tx.amount, currency)}
                      </span>
                    ),
                  },
                  {
                    key: 'bal',
                    header: 'Balance After',
                    align: 'right',
                    render: (tx) => <span className="font-mono">{formatCurrency(tx.balanceAfter, currency)}</span>,
                  },
                  { key: 'desc', header: 'Description', render: (tx) => tx.description || '—' },
                ]}
              />
            )}
          </div>
        </>
      )}

      <CheckoutModal
        payment={activeCheckout}
        simulatorMode={simulatorMode}
        onUpdated={handleCheckoutUpdated}
        onClose={() => setActiveCheckout(null)}
      />
    </div>
  );
}
