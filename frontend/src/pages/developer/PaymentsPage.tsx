import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { useDeveloperAuth } from '../../auth/developerAuth';
import { NoAppSelected } from '../../components/developer/NoAppSelected';
import { ConfirmDialog } from '../../components/ui/ConfirmDialog';
import { DataTable } from '../../components/ui/DataTable';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorBanner } from '../../components/ui/ErrorBanner';
import { LoadingState } from '../../components/ui/LoadingState';
import { StatusBadge } from '../../components/ui/StatusBadge';
import { SuccessBanner } from '../../components/ui/SuccessBanner';
import { formatCurrency, formatDateTime, shortId } from '../../lib/format';
import type { CustomerResponse, InvoiceResponse, PaymentResponse, RefundResponse } from '../../types/api';

export function PaymentsPage() {
  const { api, selectedAppId, selectedApp } = useDeveloperAuth();
  const [payments, setPayments] = useState<PaymentResponse[]>([]);
  const [refunds, setRefunds] = useState<RefundResponse[]>([]);
  const [customers, setCustomers] = useState<CustomerResponse[]>([]);
  const [invoices, setInvoices] = useState<InvoiceResponse[]>([]);
  const [simulatorMode, setSimulatorMode] = useState(false);

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [success, setSuccess] = useState<string | null>(null);

  // Checkout creation form
  const [customerId, setCustomerId] = useState('');
  const [purpose, setPurpose] = useState<'CREDIT_TOPUP' | 'INVOICE_SETTLEMENT'>('CREDIT_TOPUP');
  const [amount, setAmount] = useState('100.00');
  const [invoiceId, setInvoiceId] = useState('');
  const [creating, setCreating] = useState(false);

  const [busyPaymentId, setBusyPaymentId] = useState<string | null>(null);
  const [refundTarget, setRefundTarget] = useState<PaymentResponse | null>(null);
  const [refundReason, setRefundReason] = useState('Duplicate or developer-approved refund');
  const [refunding, setRefunding] = useState(false);

  const loadAll = useCallback(async () => {
    if (!api || !selectedAppId) return;
    setLoading(true);
    setError(null);
    try {
      const [payList, refList, custList, invList, overview] = await Promise.all([
        api.listPayments(selectedAppId),
        api.listRefunds(selectedAppId),
        api.listCustomers(selectedAppId),
        api.listInvoices(selectedAppId),
        api.getAnalyticsOverview(selectedAppId, 7),
      ]);
      setPayments(payList);
      setRefunds(refList);
      setCustomers(custList);
      setInvoices(invList);
      setSimulatorMode(overview.simulatorMode);
      if (custList.length > 0 && !customerId) setCustomerId(custList[0].id);
    } catch (err) {
      setError(err);
    } finally {
      setLoading(false);
    }
  }, [api, selectedAppId, customerId]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const eligibleInvoices = invoices.filter(
    (inv) =>
      inv.status === 'FINALIZED' &&
      (inv.paymentStatus === 'UNPAID' || inv.paymentStatus === 'PENDING') &&
      (!customerId || inv.customerId === customerId)
  );

  const handleCheckout = async (e: FormEvent) => {
    e.preventDefault();
    if (!api || !selectedAppId || !customerId) return;
    setCreating(true);
    setError(null);
    setSuccess(null);
    try {
      const res = await api.createCheckout(selectedAppId, customerId, {
        purpose,
        amount: purpose === 'CREDIT_TOPUP' ? Number(amount) : undefined,
        invoiceId: purpose === 'INVOICE_SETTLEMENT' ? invoiceId : undefined,
        idempotencyKey: `dev-chk-${crypto.randomUUID()}`,
      });
      setSuccess(`Created payment order ${res.providerOrderId ?? res.id} (${res.status}).`);
      await loadAll();
    } catch (err) {
      setError(err);
    } finally {
      setCreating(false);
    }
  };

  const runPaymentAction = async (paymentId: string, action: 'SIM_OK' | 'SIM_FAIL' | 'RECONCILE' | 'CANCEL') => {
    if (!api || !selectedAppId) return;
    setBusyPaymentId(paymentId);
    setError(null);
    setSuccess(null);
    try {
      let updated: PaymentResponse;
      if (action === 'SIM_OK') {
        updated = await api.simulatePayment(selectedAppId, paymentId, 'SUCCESS');
        setSuccess(`Simulated captured payment for order ${updated.providerOrderId} -> ${updated.status}.`);
      } else if (action === 'SIM_FAIL') {
        updated = await api.simulatePayment(selectedAppId, paymentId, 'FAILED');
        setSuccess(`Simulated failed attempt recorded on order ${updated.providerOrderId} (${updated.status}). Customer can retry.`);
      } else if (action === 'RECONCILE') {
        updated = await api.reconcilePayment(selectedAppId, paymentId);
        setSuccess(`Reconciled payment ${shortId(updated.id)} -> ${updated.status}.`);
      } else {
        updated = await api.cancelPayment(selectedAppId, paymentId);
        setSuccess(`Cancelled checkout ${shortId(updated.id)} (${updated.status}).`);
      }
      await loadAll();
    } catch (err) {
      setError(err);
    } finally {
      setBusyPaymentId(null);
    }
  };

  const handleRefund = async () => {
    if (!api || !selectedAppId || !refundTarget) return;
    setRefunding(true);
    setError(null);
    setSuccess(null);
    try {
      const res = await api.initiateRefund(selectedAppId, refundTarget.id, {
        idempotencyKey: `refund-${refundTarget.id}`,
        reason: refundReason.trim() || undefined,
      });
      setSuccess(`Refund ${res.providerRefundId ?? res.id} -> ${res.status}.`);
      setRefundTarget(null);
      await loadAll();
    } catch (err) {
      setError(err);
    } finally {
      setRefunding(false);
    }
  };

  const handleRetryRefund = async (refundId: string) => {
    if (!api || !selectedAppId) return;
    setError(null);
    try {
      const res = await api.retryRefund(selectedAppId, refundId);
      setSuccess(`Retried refund -> ${res.status}.`);
      await loadAll();
    } catch (err) {
      setError(err);
    }
  };

  if (!selectedAppId) return <NoAppSelected />;

  const customerMap = new Map(customers.map((c) => [c.id, c]));

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-2">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Payments &amp; Refunds</h1>
          <p className="text-sm text-slate-500">
            Track checkout orders, multi-attempt failures/retries, simulator verification, and idempotent gateway refunds for{' '}
            <span className="font-medium text-slate-700">{selectedApp?.name}</span>.
          </p>
        </div>
        <span className="text-xs px-3 py-1 rounded-full border border-slate-200 bg-white text-slate-700 self-start">
          Mode: {simulatorMode ? 'Simulator Test Mode' : 'Razorpay Live/Sandbox'}
        </span>
      </div>

      <ErrorBanner error={error} onRetry={() => void loadAll()} />
      <SuccessBanner message={success} onDismiss={() => setSuccess(null)} />

      <form onSubmit={handleCheckout} className="bg-white border border-slate-200 rounded-xl p-6 space-y-4">
        <h2 className="text-base font-semibold text-slate-900">Create Developer-Initiated Checkout Order</h2>
        {customers.length === 0 ? (
          <p className="text-xs text-amber-700">Register a customer first to create payment checkouts.</p>
        ) : (
          <div className="grid grid-cols-1 md:grid-cols-3 gap-4 items-end">
            <div>
              <label className="block text-xs font-medium text-slate-700 mb-1">Customer</label>
              <select
                value={customerId}
                onChange={(e) => {
                  setCustomerId(e.target.value);
                  setInvoiceId('');
                }}
                className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm"
              >
                {customers.map((c) => (
                  <option key={c.id} value={c.id}>
                    {c.name} ({c.externalCustomerId})
                  </option>
                ))}
              </select>
            </div>
            <div>
              <label className="block text-xs font-medium text-slate-700 mb-1">Purpose</label>
              <select
                value={purpose}
                onChange={(e) => setPurpose(e.target.value as 'CREDIT_TOPUP' | 'INVOICE_SETTLEMENT')}
                className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm"
              >
                <option value="CREDIT_TOPUP">CREDIT_TOPUP</option>
                <option value="INVOICE_SETTLEMENT">INVOICE_SETTLEMENT</option>
              </select>
            </div>
            {purpose === 'CREDIT_TOPUP' ? (
              <div>
                <label className="block text-xs font-medium text-slate-700 mb-1">Amount ({selectedApp?.currency})</label>
                <input
                  type="number"
                  step="0.01"
                  min="1.00"
                  required
                  value={amount}
                  onChange={(e) => setAmount(e.target.value)}
                  className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm"
                />
              </div>
            ) : (
              <div>
                <label className="block text-xs font-medium text-slate-700 mb-1">Unpaid Finalized Invoice</label>
                <select
                  required
                  value={invoiceId}
                  onChange={(e) => setInvoiceId(e.target.value)}
                  className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm"
                >
                  <option value="">Select invoice...</option>
                  {eligibleInvoices.map((inv) => (
                    <option key={inv.id} value={inv.id}>
                      {inv.invoiceNumber} — {formatCurrency(inv.totalDue, inv.currency)}
                    </option>
                  ))}
                </select>
              </div>
            )}
          </div>
        )}
        <button
          type="submit"
          disabled={creating || customers.length === 0 || (purpose === 'INVOICE_SETTLEMENT' && !invoiceId)}
          className="px-4 py-2 rounded-lg bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-700 disabled:opacity-50"
        >
          {creating ? 'Creating Order...' : 'Create Checkout Order'}
        </button>
      </form>

      {loading ? (
        <LoadingState rows={4} label="Loading payments & refunds..." />
      ) : (
        <>
          <div className="space-y-3">
            <h2 className="text-base font-semibold text-slate-900">Payment Orders</h2>
            {payments.length === 0 ? (
              <EmptyState
                title="No payments recorded"
                description="Checkout orders initiated from Customer Portal or above will appear here with attempt traces."
              />
            ) : (
              <DataTable
                rows={payments}
                rowKey={(p) => p.id}
                columns={[
                  {
                    key: 'order',
                    header: 'Provider Order',
                    render: (p) => (
                      <div>
                        <div className="font-mono text-xs text-slate-900">{p.providerOrderId ?? shortId(p.id)}</div>
                        <div className="text-[11px] text-slate-500">
                          {customerMap.get(p.customerId)?.externalCustomerId ?? p.customerId}
                        </div>
                      </div>
                    ),
                  },
                  {
                    key: 'purpose',
                    header: 'Purpose',
                    render: (p) => <span className="font-mono text-xs">{p.purpose}</span>,
                  },
                  {
                    key: 'amount',
                    header: 'Amount',
                    align: 'right',
                    render: (p) => <span className="font-mono font-semibold">{formatCurrency(p.amount, p.currency)}</span>,
                  },
                  {
                    key: 'status',
                    header: 'Status',
                    render: (p) => (
                      <div className="space-y-0.5">
                        <StatusBadge status={p.status} />
                        {p.attempts.length > 0 && (
                          <div className="text-[11px] text-slate-500">{p.attempts.length} attempt(s)</div>
                        )}
                      </div>
                    ),
                  },
                  {
                    key: 'created',
                    header: 'Created',
                    render: (p) => <span className="text-xs text-slate-500">{formatDateTime(p.createdAt)}</span>,
                  },
                  {
                    key: 'actions',
                    header: 'Actions',
                    align: 'right',
                    render: (p) => {
                      const active = p.status === 'PENDING' || p.status === 'ATTEMPTED';
                      const busy = busyPaymentId === p.id;
                      return (
                        <div className="flex items-center justify-end gap-2">
                          {p.status === 'INITIATING' && (
                            <button
                              type="button"
                              disabled={busy}
                              onClick={() => void runPaymentAction(p.id, 'RECONCILE')}
                              className="text-xs font-medium text-indigo-600 hover:underline"
                            >
                              Reconcile
                            </button>
                          )}
                          {active && simulatorMode && (
                            <>
                              <button
                                type="button"
                                disabled={busy}
                                onClick={() => void runPaymentAction(p.id, 'SIM_OK')}
                                className="text-xs font-medium text-emerald-700 hover:underline"
                              >
                                Sim Capture
                              </button>
                              <button
                                type="button"
                                disabled={busy}
                                onClick={() => void runPaymentAction(p.id, 'SIM_FAIL')}
                                className="text-xs font-medium text-amber-700 hover:underline"
                              >
                                Sim Fail
                              </button>
                            </>
                          )}
                          {active && (
                            <button
                              type="button"
                              disabled={busy}
                              onClick={() => void runPaymentAction(p.id, 'CANCEL')}
                              className="text-xs font-medium text-slate-600 hover:underline"
                            >
                              Cancel
                            </button>
                          )}
                          {p.status === 'SUCCEEDED' && p.refunds.length === 0 && (
                            <button
                              type="button"
                              onClick={() => setRefundTarget(p)}
                              className="text-xs font-medium text-rose-600 hover:underline"
                            >
                              Refund
                            </button>
                          )}
                        </div>
                      );
                    },
                  },
                ]}
              />
            )}
          </div>

          <div className="space-y-3">
            <h2 className="text-base font-semibold text-slate-900">Tracked Refunds Ledger</h2>
            {refunds.length === 0 ? (
              <EmptyState
                title="No refunds recorded"
                description="Manual refunds and automatic double-payment collision refunds appear here with gateway refund IDs."
              />
            ) : (
              <DataTable
                rows={refunds}
                rowKey={(r) => r.id}
                columns={[
                  {
                    key: 'rfnd',
                    header: 'Provider Refund ID',
                    render: (r) => <span className="font-mono text-xs">{r.providerRefundId ?? 'Pending'}</span>,
                  },
                  {
                    key: 'pay',
                    header: 'Provider Payment',
                    render: (r) => <span className="font-mono text-xs">{r.providerPaymentId}</span>,
                  },
                  {
                    key: 'amt',
                    header: 'Amount',
                    align: 'right',
                    render: (r) => <span className="font-mono font-semibold">{formatCurrency(r.amount, r.currency)}</span>,
                  },
                  { key: 'status', header: 'Status', render: (r) => <StatusBadge status={r.status} /> },
                  { key: 'reason', header: 'Reason', render: (r) => r.reason || '—' },
                  {
                    key: 'created',
                    header: 'Created',
                    render: (r) => <span className="text-xs text-slate-500">{formatDateTime(r.createdAt)}</span>,
                  },
                  {
                    key: 'retry',
                    header: 'Action',
                    align: 'right',
                    render: (r) =>
                      r.status !== 'PROCESSED' ? (
                        <button
                          type="button"
                          onClick={() => void handleRetryRefund(r.id)}
                          className="text-xs font-medium text-indigo-600 hover:underline"
                        >
                          Retry Refund
                        </button>
                      ) : (
                        <span className="text-xs text-slate-400">Settled</span>
                      ),
                  },
                ]}
              />
            )}
          </div>
        </>
      )}

      <ConfirmDialog
        open={Boolean(refundTarget)}
        title="Initiate Gateway Refund"
        message={`Refund ${formatCurrency(refundTarget?.amount ?? 0, refundTarget?.currency ?? 'INR')} for payment ${refundTarget?.successfulProviderPaymentId ?? ''}? Reason: "${refundReason}"`}
        confirmLabel="Initiate Refund"
        destructive
        busy={refunding}
        onConfirm={() => void handleRefund()}
        onCancel={() => setRefundTarget(null)}
      />
    </div>
  );
}
