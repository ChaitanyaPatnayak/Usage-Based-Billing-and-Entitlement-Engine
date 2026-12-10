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
import { formatCurrency, formatDateTime, formatQuantity } from '../../lib/format';
import type { CustomerResponse, EstimatedChargeResponse, InvoiceResponse } from '../../types/api';

export function InvoicesPage() {
  const { api, selectedAppId, selectedApp } = useDeveloperAuth();
  const [customers, setCustomers] = useState<CustomerResponse[]>([]);
  const [invoices, setInvoices] = useState<InvoiceResponse[]>([]);
  const [filterCustomerId, setFilterCustomerId] = useState('');
  const [selectedInvoice, setSelectedInvoice] = useState<InvoiceResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [success, setSuccess] = useState<string | null>(null);

  // Generation / Estimate controls
  const [genCustomerId, setGenCustomerId] = useState('');
  const [finalizeImmediately, setFinalizeImmediately] = useState(false);
  const [estimatePreview, setEstimatePreview] = useState<EstimatedChargeResponse | null>(null);
  const [genBusy, setGenBusy] = useState(false);

  const [confirmAction, setConfirmAction] = useState<{
    type: 'FINALIZE' | 'VOID';
    invoice: InvoiceResponse;
  } | null>(null);
  const [actionBusy, setActionBusy] = useState(false);

  const loadData = useCallback(async () => {
    if (!api || !selectedAppId) return;
    setLoading(true);
    setError(null);
    try {
      const [custList, invList] = await Promise.all([
        api.listCustomers(selectedAppId),
        api.listInvoices(selectedAppId, filterCustomerId || undefined),
      ]);
      setCustomers(custList);
      setInvoices(invList);
      if (custList.length > 0 && !genCustomerId) {
        setGenCustomerId(custList[0].id);
      }
      if (selectedInvoice) {
        const refreshed = invList.find((i) => i.id === selectedInvoice.id) ?? null;
        setSelectedInvoice(refreshed);
      }
    } catch (err) {
      setError(err);
    } finally {
      setLoading(false);
    }
  }, [api, selectedAppId, filterCustomerId, genCustomerId, selectedInvoice]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const handlePreviewEstimate = async () => {
    if (!api || !selectedAppId || !genCustomerId) return;
    setError(null);
    try {
      setEstimatePreview(await api.getEstimatedCharges(selectedAppId, genCustomerId));
    } catch (err) {
      setError(err);
    }
  };

  const handleGenerate = async (e: FormEvent) => {
    e.preventDefault();
    if (!api || !selectedAppId || !genCustomerId) return;
    setGenBusy(true);
    setError(null);
    setSuccess(null);
    try {
      const inv = await api.generateInvoice(selectedAppId, genCustomerId, { finalizeImmediately });
      setSuccess(
        inv.duplicate
          ? `Returned existing invoice ${inv.invoiceNumber} (${inv.status}) for this period idempotently.`
          : `Generated invoice ${inv.invoiceNumber} (${inv.status}).`
      );
      setSelectedInvoice(inv);
      await loadData();
    } catch (err) {
      setError(err);
    } finally {
      setGenBusy(false);
    }
  };

  const executeInvoiceAction = async () => {
    if (!api || !selectedAppId || !confirmAction) return;
    setActionBusy(true);
    setError(null);
    setSuccess(null);
    try {
      const updated =
        confirmAction.type === 'FINALIZE'
          ? await api.finalizeInvoice(selectedAppId, confirmAction.invoice.id)
          : await api.voidInvoice(selectedAppId, confirmAction.invoice.id);
      setSuccess(
        confirmAction.type === 'FINALIZE'
          ? `Finalized invoice ${updated.invoiceNumber}. Historical pricing snapshot locked.`
          : `Voided invoice ${updated.invoiceNumber}.`
      );
      setSelectedInvoice(updated);
      setConfirmAction(null);
      await loadData();
    } catch (err) {
      setError(err);
    } finally {
      setActionBusy(false);
    }
  };

  if (!selectedAppId) return <NoAppSelected />;

  const customerMap = new Map(customers.map((c) => [c.id, c]));

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Invoices &amp; Billing Records</h1>
          <p className="text-sm text-slate-500">
            Preview estimated charges, generate invoices, lock immutable pricing snapshots, and inspect line items for{' '}
            <span className="font-medium text-slate-700">{selectedApp?.name}</span>.
          </p>
        </div>

        <select
          aria-label="Filter invoices by customer"
          value={filterCustomerId}
          onChange={(e) => setFilterCustomerId(e.target.value)}
          className="text-sm border border-slate-300 rounded-lg bg-white px-3 py-1.5"
        >
          <option value="">All Customers</option>
          {customers.map((c) => (
            <option key={c.id} value={c.id}>
              {c.name} ({c.externalCustomerId})
            </option>
          ))}
        </select>
      </div>

      <ErrorBanner error={error} onRetry={() => void loadData()} />
      <SuccessBanner message={success} onDismiss={() => setSuccess(null)} />

      <form onSubmit={handleGenerate} className="bg-white border border-slate-200 rounded-xl p-6 space-y-4">
        <h2 className="text-base font-semibold text-slate-900">Generate Billing-Period Invoice</h2>
        {customers.length === 0 ? (
          <p className="text-xs text-amber-700">Create a customer with an active subscription first.</p>
        ) : (
          <div className="flex flex-col md:flex-row md:items-end gap-4">
            <div className="flex-1">
              <label className="block text-xs font-medium text-slate-700 mb-1">Customer</label>
              <select
                value={genCustomerId}
                onChange={(e) => {
                  setGenCustomerId(e.target.value);
                  setEstimatePreview(null);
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
            <label className="flex items-center gap-2 text-xs text-slate-700 pb-2.5">
              <input
                type="checkbox"
                checked={finalizeImmediately}
                onChange={(e) => setFinalizeImmediately(e.target.checked)}
              />
              Finalize immediately
            </label>
            <div className="flex gap-2">
              <button
                type="button"
                onClick={() => void handlePreviewEstimate()}
                className="px-3.5 py-2 rounded-lg border border-slate-300 text-slate-700 text-sm font-medium hover:bg-slate-50"
              >
                Preview Estimate
              </button>
              <button
                type="submit"
                disabled={genBusy}
                className="px-4 py-2 rounded-lg bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-700 disabled:opacity-50"
              >
                {genBusy ? 'Generating...' : 'Generate Invoice'}
              </button>
            </div>
          </div>
        )}

        {estimatePreview && (
          <div className="border-t border-slate-100 pt-4 space-y-2">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <span className="text-xs font-semibold uppercase text-slate-500">
                Read-Only Estimate ({estimatePreview.planName ?? 'No Active Subscription'})
              </span>
              <span className="text-sm font-bold text-slate-900">
                Estimated Due: {formatCurrency(estimatePreview.estimatedTotalDue, estimatePreview.currency)}
              </span>
            </div>
            {estimatePreview.hasActiveSubscription && (
              <div className="space-y-1 text-xs text-slate-600">
                {estimatePreview.lineItems.map((li, i) => (
                  <div key={i} className="flex justify-between gap-2">
                    <span>
                      {li.description} ({formatQuantity(li.consumedQuantity)} units)
                    </span>
                    <span className="font-mono">{formatCurrency(li.amount, estimatePreview.currency)}</span>
                  </div>
                ))}
              </div>
            )}
          </div>
        )}
      </form>

      {loading ? (
        <LoadingState rows={4} label="Loading invoices..." />
      ) : invoices.length === 0 ? (
        <EmptyState
          title="No invoices generated"
          description="Generate an invoice above for any customer with an active subscription."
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
              key: 'cust',
              header: 'Customer',
              render: (inv) => (
                <span className="text-xs font-mono">
                  {customerMap.get(inv.customerId)?.externalCustomerId ?? inv.customerId}
                </span>
              ),
            },
            { key: 'mode', header: 'Mode', render: (inv) => <StatusBadge status={inv.billingMode} /> },
            { key: 'status', header: 'Status', render: (inv) => <StatusBadge status={inv.status} /> },
            { key: 'payStatus', header: 'Payment', render: (inv) => <StatusBadge status={inv.paymentStatus} /> },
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
              render: (inv) => (
                <div className="flex items-center justify-end gap-2" onClick={(e) => e.stopPropagation()}>
                  <button
                    type="button"
                    onClick={() => setSelectedInvoice(inv)}
                    className="text-xs font-medium text-indigo-600 hover:underline"
                  >
                    Line Items
                  </button>
                  {inv.status === 'DRAFT' && (
                    <button
                      type="button"
                      onClick={() => setConfirmAction({ type: 'FINALIZE', invoice: inv })}
                      className="text-xs font-medium text-emerald-700 hover:underline"
                    >
                      Finalize
                    </button>
                  )}
                  {inv.paymentStatus !== 'PAID' && inv.status !== 'VOID' && (
                    <button
                      type="button"
                      onClick={() => setConfirmAction({ type: 'VOID', invoice: inv })}
                      className="text-xs font-medium text-rose-600 hover:underline"
                    >
                      Void
                    </button>
                  )}
                </div>
              ),
            },
          ]}
        />
      )}

      {selectedInvoice && (
        <div className="bg-white border border-indigo-200 rounded-xl p-6 space-y-4">
          <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-2 border-b border-slate-100 pb-3">
            <div>
              <div className="flex items-center gap-2">
                <h3 className="text-base font-bold text-slate-900 font-mono">{selectedInvoice.invoiceNumber}</h3>
                <StatusBadge status={selectedInvoice.status} />
                <StatusBadge status={selectedInvoice.paymentStatus} />
              </div>
              <p className="text-xs text-slate-500 mt-0.5">
                Period: {formatDateTime(selectedInvoice.periodStart)} &rarr; {formatDateTime(selectedInvoice.periodEnd)}
                {selectedInvoice.finalizedAt && ` · Finalized: ${formatDateTime(selectedInvoice.finalizedAt)}`}
              </p>
            </div>
            <button
              type="button"
              onClick={() => setSelectedInvoice(null)}
              className="text-xs text-slate-500 hover:text-slate-800 self-start"
            >
              Close Details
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
                header: 'Snapshot Rate',
                align: 'right',
                render: (li) => <span className="font-mono">{formatCurrency(li.unitPriceSnapshot, selectedInvoice.currency)}</span>,
              },
              {
                key: 'amount',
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
              Prepaid Wallet Settled:{' '}
              <span className="font-mono">-{formatCurrency(selectedInvoice.prepaidApplied, selectedInvoice.currency)}</span>
            </div>
            <div className="text-base font-bold text-slate-900">
              Total Due: <span className="font-mono">{formatCurrency(selectedInvoice.totalDue, selectedInvoice.currency)}</span>
            </div>
          </div>
        </div>
      )}

      <ConfirmDialog
        open={Boolean(confirmAction)}
        title={confirmAction?.type === 'FINALIZE' ? 'Finalize Invoice' : 'Void Invoice'}
        message={
          confirmAction?.type === 'FINALIZE'
            ? `Finalize invoice ${confirmAction.invoice.invoiceNumber}? Once finalized, line items and historical pricing snapshots are permanently locked.`
            : `Void invoice ${confirmAction?.invoice.invoiceNumber}?`
        }
        confirmLabel={confirmAction?.type === 'FINALIZE' ? 'Finalize Invoice' : 'Void Invoice'}
        destructive={confirmAction?.type === 'VOID'}
        busy={actionBusy}
        onConfirm={() => void executeInvoiceAction()}
        onCancel={() => setConfirmAction(null)}
      />
    </div>
  );
}
