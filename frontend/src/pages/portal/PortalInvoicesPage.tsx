import { useCallback, useEffect, useRef, useState } from 'react';
import { useCustomerAuth } from '../../auth/customerAuth';
import { CheckoutModal } from '../../components/portal/CheckoutModal';
import { DataTable } from '../../components/ui/DataTable';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorBanner } from '../../components/ui/ErrorBanner';
import { LoadingState } from '../../components/ui/LoadingState';
import { StatusBadge } from '../../components/ui/StatusBadge';
import { SuccessBanner } from '../../components/ui/SuccessBanner';
import { formatCurrency, formatDateTime, formatQuantity, shortId } from '../../lib/format';
import type { InvoiceResponse, PaymentResponse } from '../../types/api';

export function PortalInvoicesPage() {
  const { api } = useCustomerAuth();
  const [invoices, setInvoices] = useState<InvoiceResponse[]>([]);
  const [payments, setPayments] = useState<PaymentResponse[]>([]);
  const [simulatorMode, setSimulatorMode] = useState(false);
  const [selectedInvoice, setSelectedInvoice] = useState<InvoiceResponse | null>(null);
  const [activeCheckout, setActiveCheckout] = useState<PaymentResponse | null>(null);
  const [payingInvoiceId, setPayingInvoiceId] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const invoiceIdempKeysRef = useRef<Map<string, string>>(new Map());

  const loadData = useCallback(async () => {
    if (!api) return;
    setLoading(true);
    setError(null);
    try {
      const [invList, payList, modeRes] = await Promise.all([
        api.invoices(),
        api.payments(),
        api.gatewayMode(),
      ]);
      setInvoices(invList);
      setPayments(payList);
      setSimulatorMode(modeRes.simulatorMode);
      setSelectedInvoice((prev) => (prev ? invList.find((i) => i.id === prev.id) ?? null : null));
    } catch (err) {
      setError(err);
    } finally {
      setLoading(false);
    }
  }, [api]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const handlePayInvoice = async (inv: InvoiceResponse) => {
    if (!api) return;
    setError(null);
    setSuccess(null);

    const existingActive = payments.find(
      (p) =>
        p.invoiceId === inv.id &&
        (p.status === 'PENDING' || p.status === 'ATTEMPTED' || p.status === 'INITIATING')
    );
    if (existingActive && (existingActive.status === 'PENDING' || existingActive.status === 'ATTEMPTED')) {
      setActiveCheckout(existingActive);
      return;
    }

    setPayingInvoiceId(inv.id);
    try {
      let idempotencyKey = invoiceIdempKeysRef.current.get(inv.id);
      if (!idempotencyKey) {
        idempotencyKey = `cust-inv-${inv.id}-${crypto.randomUUID().slice(0, 8)}`;
        invoiceIdempKeysRef.current.set(inv.id, idempotencyKey);
      }
      const order = await api.createCheckout({
        purpose: 'INVOICE_SETTLEMENT',
        invoiceId: inv.id,
        idempotencyKey,
      });
      setActiveCheckout(order);
      await loadData();
    } catch (err) {
      setError(err);
    } finally {
      setPayingInvoiceId(null);
    }
  };

  const handleCheckoutUpdated = async (updated: PaymentResponse) => {
    setActiveCheckout(updated);
    if (updated.invoiceId && (updated.status === 'CANCELLED' || updated.status === 'EXPIRED' || updated.status === 'SUCCEEDED')) {
      invoiceIdempKeysRef.current.delete(updated.invoiceId);
    }
    if (updated.status === 'SUCCEEDED') {
      setSuccess(`Invoice settled successfully (${updated.successfulProviderPaymentId}).`);
    }
    await loadData();
  };

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-bold text-slate-900">Invoices &amp; Payment Status</h1>
        <p className="text-sm text-slate-500">
          Review itemized finalized invoices, check payment states, and settle unpaid invoices securely.
        </p>
      </div>

      <ErrorBanner error={error} onRetry={() => void loadData()} />
      <SuccessBanner message={success} onDismiss={() => setSuccess(null)} />

      {loading && invoices.length === 0 ? (
        <LoadingState rows={5} label="Loading invoices and payment history..." />
      ) : (
        <>
          <div className="space-y-3">
            <h2 className="text-base font-semibold text-slate-900">Your Invoices</h2>
            {invoices.length === 0 ? (
              <EmptyState
                title="No invoices generated yet"
                description="Once your billing cycle closes and an invoice is generated, it will appear here."
              />
            ) : (
              <DataTable
                rows={invoices}
                rowKey={(inv) => inv.id}
                onRowClick={(inv) => setSelectedInvoice(inv)}
                columns={[
                  {
                    key: 'number',
                    header: 'Invoice #',
                    render: (inv) => <span className="font-mono font-semibold text-slate-900">{inv.invoiceNumber}</span>,
                  },
                  {
                    key: 'period',
                    header: 'Billing Period',
                    render: (inv) => (
                      <span className="text-xs text-slate-600">
                        {formatDateTime(inv.periodStart)} &rarr; {formatDateTime(inv.periodEnd)}
                      </span>
                    ),
                  },
                  { key: 'mode', header: 'Mode', render: (inv) => <StatusBadge status={inv.billingMode} /> },
                  { key: 'status', header: 'Invoice Status', render: (inv) => <StatusBadge status={inv.status} /> },
                  { key: 'payStatus', header: 'Payment Status', render: (inv) => <StatusBadge status={inv.paymentStatus} /> },
                  {
                    key: 'due',
                    header: 'Total Due',
                    align: 'right',
                    render: (inv) => <span className="font-mono font-semibold">{formatCurrency(inv.totalDue, inv.currency)}</span>,
                  },
                  {
                    key: 'actions',
                    header: 'Actions',
                    align: 'right',
                    render: (inv) => {
                      const canPay =
                        inv.status === 'FINALIZED' &&
                        (inv.paymentStatus === 'UNPAID' || inv.paymentStatus === 'PENDING') &&
                        inv.totalDue > 0;
                      const activeOrder = payments.find(
                        (p) => p.invoiceId === inv.id && (p.status === 'PENDING' || p.status === 'ATTEMPTED')
                      );
                      return (
                        <div className="flex items-center justify-end gap-2.5" onClick={(e) => e.stopPropagation()}>
                          <button
                            type="button"
                            onClick={() => setSelectedInvoice(inv)}
                            className="text-xs font-medium text-slate-600 hover:underline"
                          >
                            Breakdown
                          </button>
                          {canPay && (
                            <button
                              type="button"
                              disabled={payingInvoiceId === inv.id}
                              onClick={() => void handlePayInvoice(inv)}
                              className="px-2.5 py-1 rounded-md bg-emerald-600 text-white text-xs font-medium hover:bg-emerald-700 disabled:opacity-50"
                            >
                              {payingInvoiceId === inv.id
                                ? 'Starting...'
                                : activeOrder
                                ? 'Resume Checkout'
                                : 'Pay Invoice'}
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

          {selectedInvoice && (
            <div className="bg-white border border-emerald-200 rounded-xl p-6 space-y-4">
              <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-2 border-b border-slate-100 pb-3">
                <div>
                  <div className="flex items-center gap-2">
                    <h3 className="text-base font-bold font-mono text-slate-900">{selectedInvoice.invoiceNumber}</h3>
                    <StatusBadge status={selectedInvoice.status} />
                    <StatusBadge status={selectedInvoice.paymentStatus} />
                  </div>
                  <p className="text-xs text-slate-500 mt-0.5">
                    {selectedInvoice.finalizedAt
                      ? `Finalized: ${formatDateTime(selectedInvoice.finalizedAt)}`
                      : 'Draft (not yet finalized for payment)'}
                    {selectedInvoice.paidAt ? ` · Paid: ${formatDateTime(selectedInvoice.paidAt)}` : ''}
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setSelectedInvoice(null)}
                  className="text-xs text-slate-500 hover:text-slate-800 self-start"
                >
                  Close Breakdown
                </button>
              </div>

              <DataTable
                rows={selectedInvoice.lineItems}
                rowKey={(li) => li.id}
                columns={[
                  { key: 'type', header: 'Type', render: (li) => <span className="font-mono text-xs">{li.lineType}</span> },
                  { key: 'desc', header: 'Description', render: (li) => li.description },
                  { key: 'metric', header: 'Metric', render: (li) => <span className="font-mono text-xs">{li.metricCode || '—'}</span> },
                  { key: 'qty', header: 'Qty', align: 'right', render: (li) => <span className="font-mono">{formatQuantity(li.quantity)}</span> },
                  {
                    key: 'rate',
                    header: 'Unit Rate Snapshot',
                    align: 'right',
                    render: (li) => <span className="font-mono">{formatCurrency(li.unitPriceSnapshot, selectedInvoice.currency)}</span>,
                  },
                  {
                    key: 'amt',
                    header: 'Amount',
                    align: 'right',
                    render: (li) => <span className="font-mono font-semibold">{formatCurrency(li.amount, selectedInvoice.currency)}</span>,
                  },
                ]}
              />

              <div className="flex flex-col items-end gap-1 text-sm pt-2">
                <div className="text-slate-600">
                  Subtotal: <span className="font-mono">{formatCurrency(selectedInvoice.subtotal, selectedInvoice.currency)}</span>
                </div>
                <div className="text-slate-600">
                  Prepaid Credits Applied:{' '}
                  <span className="font-mono">-{formatCurrency(selectedInvoice.prepaidApplied, selectedInvoice.currency)}</span>
                </div>
                <div className="text-base font-bold text-slate-900">
                  Total Due: <span className="font-mono">{formatCurrency(selectedInvoice.totalDue, selectedInvoice.currency)}</span>
                </div>
              </div>
            </div>
          )}

          {/* Customer Payment History */}
          <div className="space-y-3">
            <h2 className="text-base font-semibold text-slate-900">Payment Transactions</h2>
            {payments.length === 0 ? (
              <EmptyState
                title="No payments initiated"
                description="All invoice settlement and credit top-up attempts will be tracked here."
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
                        <div className="font-mono text-xs">{p.providerOrderId ?? shortId(p.id)}</div>
                        {p.lastFailureReason && (
                          <div className="text-[11px] text-rose-600">{p.lastFailureReason}</div>
                        )}
                      </div>
                    ),
                  },
                  { key: 'purpose', header: 'Purpose', render: (p) => <span className="font-mono text-xs">{p.purpose}</span> },
                  {
                    key: 'amt',
                    header: 'Amount',
                    align: 'right',
                    render: (p) => <span className="font-mono font-semibold">{formatCurrency(p.amount, p.currency)}</span>,
                  },
                  { key: 'status', header: 'Status', render: (p) => <StatusBadge status={p.status} /> },
                  { key: 'attempts', header: 'Attempts', render: (p) => p.attempts.length },
                  {
                    key: 'created',
                    header: 'Created',
                    render: (p) => <span className="text-xs text-slate-500">{formatDateTime(p.createdAt)}</span>,
                  },
                  {
                    key: 'action',
                    header: 'Checkout',
                    align: 'right',
                    render: (p) => (
                      <button
                        type="button"
                        onClick={() => setActiveCheckout(p)}
                        className="text-xs font-medium text-emerald-700 hover:underline"
                      >
                        {p.status === 'PENDING' || p.status === 'ATTEMPTED' ? 'Continue / Retry' : 'View'}
                      </button>
                    ),
                  },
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
