import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { useDeveloperAuth } from '../../auth/developerAuth';
import { NoAppSelected } from '../../components/developer/NoAppSelected';
import { DataTable } from '../../components/ui/DataTable';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorBanner } from '../../components/ui/ErrorBanner';
import { LoadingState } from '../../components/ui/LoadingState';
import { StatusBadge } from '../../components/ui/StatusBadge';
import { SuccessBanner } from '../../components/ui/SuccessBanner';
import { formatCurrency, formatDateTime, formatQuantity } from '../../lib/format';
import type {
  CustomerResponse,
  EstimatedChargeResponse,
  InvoiceResponse,
  PlanResponse,
  SubscriptionDetailResponse,
  UsageAggregateResponse,
  WalletSummaryResponse,
} from '../../types/api';

export function CustomersPage() {
  const { api, selectedAppId, selectedApp } = useDeveloperAuth();
  const [customers, setCustomers] = useState<CustomerResponse[]>([]);
  const [plans, setPlans] = useState<PlanResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [success, setSuccess] = useState<string | null>(null);

  // Create customer form
  const [extId, setExtId] = useState('');
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [portalPassword, setPortalPassword] = useState('');
  const [creating, setCreating] = useState(false);

  // Selected Customer 360 inspector
  const [selectedCustomer, setSelectedCustomer] = useState<CustomerResponse | null>(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState<unknown>(null);
  const [subs, setSubs] = useState<SubscriptionDetailResponse[]>([]);
  const [wallet, setWallet] = useState<WalletSummaryResponse | null>(null);
  const [estimate, setEstimate] = useState<EstimatedChargeResponse | null>(null);
  const [usage, setUsage] = useState<UsageAggregateResponse[]>([]);
  const [invoices, setInvoices] = useState<InvoiceResponse[]>([]);

  // Quick credit grant form
  const [creditAmount, setCreditAmount] = useState('100.00');
  const [creditTxType, setCreditTxType] = useState<'CREDIT_GRANT' | 'ADJUSTMENT'>('CREDIT_GRANT');
  const [creditDirection, setCreditDirection] = useState<'CREDIT' | 'DEBIT'>('CREDIT');
  const [creditDesc, setCreditDesc] = useState('Promotional wallet grant');
  const [creditBusy, setCreditBusy] = useState(false);

  // Quick plan assign form
  const [assignPlanId, setAssignPlanId] = useState('');
  const [assignBusy, setAssignBusy] = useState(false);

  const loadList = useCallback(async () => {
    if (!api || !selectedAppId) return;
    setLoading(true);
    setError(null);
    try {
      const [custList, planList] = await Promise.all([
        api.listCustomers(selectedAppId),
        api.listPlans(selectedAppId),
      ]);
      setCustomers(custList);
      setPlans(planList);
      if (planList.length > 0 && !assignPlanId) {
        setAssignPlanId(planList[0].id);
      }
    } catch (err) {
      setError(err);
    } finally {
      setLoading(false);
    }
  }, [api, selectedAppId, assignPlanId]);

  useEffect(() => {
    setSelectedCustomer(null);
    void loadList();
  }, [loadList]);

  const loadCustomerDetail = useCallback(
    async (customer: CustomerResponse) => {
      if (!api || !selectedAppId) return;
      setSelectedCustomer(customer);
      setDetailLoading(true);
      setDetailError(null);
      try {
        const [subList, w, est, agg, inv] = await Promise.all([
          api.listCustomerSubscriptions(selectedAppId, customer.id),
          api.getWallet(selectedAppId, customer.id),
          api.getEstimatedCharges(selectedAppId, customer.id),
          api.listUsageAggregates(selectedAppId, customer.id),
          api.listInvoices(selectedAppId, customer.id),
        ]);
        setSubs(subList);
        setWallet(w);
        setEstimate(est);
        setUsage(agg);
        setInvoices(inv);
      } catch (err) {
        setDetailError(err);
      } finally {
        setDetailLoading(false);
      }
    },
    [api, selectedAppId]
  );

  const handleCreate = async (e: FormEvent) => {
    e.preventDefault();
    if (!api || !selectedAppId) return;
    setCreating(true);
    setError(null);
    setSuccess(null);
    try {
      const created = await api.createCustomer(selectedAppId, {
        externalCustomerId: extId.trim(),
        name: name.trim(),
        email: email.trim() || undefined,
        portalPassword: portalPassword.trim() || undefined,
      });
      setExtId('');
      setName('');
      setEmail('');
      setPortalPassword('');
      setSuccess(`Registered customer "${created.name}" (${created.externalCustomerId}).`);
      await loadList();
      void loadCustomerDetail(created);
    } catch (err) {
      setError(err);
    } finally {
      setCreating(false);
    }
  };

  const handleGrantCredit = async (e: FormEvent) => {
    e.preventDefault();
    if (!api || !selectedAppId || !selectedCustomer) return;
    setCreditBusy(true);
    setDetailError(null);
    setSuccess(null);
    try {
      await api.creditWallet(selectedAppId, selectedCustomer.id, {
        amount: Number(creditAmount),
        txType: creditTxType,
        direction: creditTxType === 'ADJUSTMENT' ? creditDirection : undefined,
        idempotencyKey: `dev-wallet-${crypto.randomUUID()}`,
        description: creditDesc.trim() || undefined,
      });
      setSuccess(`Updated wallet ledger for ${selectedCustomer.externalCustomerId}.`);
      await loadCustomerDetail(selectedCustomer);
    } catch (err) {
      setDetailError(err);
    } finally {
      setCreditBusy(false);
    }
  };

  const handleAssignPlan = async (e: FormEvent) => {
    e.preventDefault();
    if (!api || !selectedAppId || !selectedCustomer || !assignPlanId) return;
    setAssignBusy(true);
    setDetailError(null);
    setSuccess(null);
    try {
      await api.assignPlan(selectedAppId, selectedCustomer.id, {
        planId: assignPlanId,
        resetPeriodOnChange: false,
      });
      setSuccess(`Assigned plan to ${selectedCustomer.externalCustomerId}.`);
      await loadCustomerDetail(selectedCustomer);
    } catch (err) {
      setDetailError(err);
    } finally {
      setAssignBusy(false);
    }
  };

  if (!selectedAppId) return <NoAppSelected />;

  const currency = selectedApp?.currency ?? 'INR';

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-bold text-slate-900">Customers</h1>
        <p className="text-sm text-slate-500">
          Manage customer accounts, inspect live subscription &amp; usage state, and allocate prepaid credits for{' '}
          <span className="font-medium text-slate-700">{selectedApp?.name}</span>.
        </p>
      </div>

      <ErrorBanner error={error} onRetry={() => void loadList()} />
      <SuccessBanner message={success} onDismiss={() => setSuccess(null)} />

      <form onSubmit={handleCreate} className="bg-white border border-slate-200 rounded-xl p-6 space-y-4">
        <h2 className="text-base font-semibold text-slate-900">Register Customer</h2>
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">External Customer ID</label>
            <input
              type="text"
              required
              value={extId}
              onChange={(e) => setExtId(e.target.value)}
              placeholder="cust_alice_01"
              className="w-full px-3 py-2 rounded-lg border border-slate-300 font-mono text-sm"
            />
          </div>
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">Full Name</label>
            <input
              type="text"
              required
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder="Alice Sharma"
              className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm"
            />
          </div>
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">Email (optional)</label>
            <input
              type="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="alice@example.com"
              className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm"
            />
          </div>
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">Portal Password (8+ chars, optional)</label>
            <input
              type="password"
              minLength={8}
              value={portalPassword}
              onChange={(e) => setPortalPassword(e.target.value)}
              placeholder="Enables customer login"
              className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm"
            />
          </div>
        </div>
        <button
          type="submit"
          disabled={creating}
          className="px-4 py-2 rounded-lg bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-700 disabled:opacity-50"
        >
          {creating ? 'Registering...' : 'Create Customer'}
        </button>
      </form>

      {loading ? (
        <LoadingState rows={4} label="Loading customers..." />
      ) : customers.length === 0 ? (
        <EmptyState
          title="No customers registered yet"
          description="Register customers manually above or allow integrated applications (like AIConnect) to upsert customers via the SDK."
        />
      ) : (
        <DataTable
          rows={customers}
          rowKey={(c) => c.id}
          onRowClick={(c) => void loadCustomerDetail(c)}
          columns={[
            { key: 'name', header: 'Name', render: (c) => <span className="font-medium text-slate-900">{c.name}</span> },
            {
              key: 'ext',
              header: 'External ID',
              render: (c) => <span className="font-mono text-xs text-slate-700">{c.externalCustomerId}</span>,
            },
            { key: 'email', header: 'Email', render: (c) => c.email || '—' },
            { key: 'status', header: 'Status', render: (c) => <StatusBadge status={c.status} /> },
            {
              key: 'created',
              header: 'Created',
              render: (c) => <span className="text-xs text-slate-500">{formatDateTime(c.createdAt)}</span>,
            },
            {
              key: 'inspect',
              header: 'Details',
              align: 'right',
              render: (c) => (
                <button
                  type="button"
                  onClick={(e) => {
                    e.stopPropagation();
                    void loadCustomerDetail(c);
                  }}
                  className="text-xs font-medium text-indigo-600 hover:underline"
                >
                  Inspect 360
                </button>
              ),
            },
          ]}
        />
      )}

      {/* Customer 360 Inspector */}
      {selectedCustomer && (
        <div className="bg-white border border-indigo-200 rounded-xl p-6 space-y-6 shadow-xs">
          <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-2 border-b border-slate-100 pb-4">
            <div>
              <h2 className="text-lg font-bold text-slate-900">
                Customer 360: {selectedCustomer.name}
              </h2>
              <p className="text-xs font-mono text-slate-500">
                {selectedCustomer.externalCustomerId} · {selectedCustomer.email ?? 'no email'} · {selectedCustomer.id}
              </p>
            </div>
            <button
              type="button"
              onClick={() => setSelectedCustomer(null)}
              className="text-xs font-medium text-slate-500 hover:text-slate-800 self-start"
            >
              Close Inspector
            </button>
          </div>

          <ErrorBanner error={detailError} />

          {detailLoading ? (
            <LoadingState rows={4} label="Loading Customer 360 view..." />
          ) : (
            <div className="space-y-6">
              <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
                {/* Active Subscription */}
                <div className="border border-slate-200 rounded-xl p-4 space-y-3">
                  <div className="text-xs font-semibold uppercase text-slate-500">Active Subscription</div>
                  {subs.find((s) => s.subscription.status === 'ACTIVE') ? (
                    (() => {
                      const active = subs.find((s) => s.subscription.status === 'ACTIVE')!.subscription;
                      return (
                        <div className="space-y-1 text-sm">
                          <div className="flex items-center gap-2">
                            <span className="font-semibold text-slate-900">{active.planName}</span>
                            <StatusBadge status={active.billingMode} />
                          </div>
                          <div className="text-xs text-slate-500 font-mono">
                            {active.planCode} (v{active.planVersionNumber})
                          </div>
                          <div className="text-xs text-slate-500">
                            Period: {formatDateTime(active.currentPeriodStart)} &rarr;{' '}
                            {formatDateTime(active.currentPeriodEnd)}
                          </div>
                        </div>
                      );
                    })()
                  ) : (
                    <p className="text-xs text-slate-500">No active subscription assigned.</p>
                  )}

                  {plans.length > 0 && (
                    <form onSubmit={handleAssignPlan} className="pt-2 border-t border-slate-100 flex gap-2">
                      <select
                        value={assignPlanId}
                        onChange={(e) => setAssignPlanId(e.target.value)}
                        className="flex-1 min-w-0 px-2.5 py-1.5 rounded-lg border border-slate-300 text-xs"
                      >
                        {plans.map((p) => (
                          <option key={p.id} value={p.id}>
                            {p.name} ({p.billingMode})
                          </option>
                        ))}
                      </select>
                      <button
                        type="submit"
                        disabled={assignBusy}
                        className="px-3 py-1.5 rounded-lg bg-indigo-600 text-white text-xs font-medium hover:bg-indigo-700 shrink-0"
                      >
                        {assignBusy ? '...' : 'Assign'}
                      </button>
                    </form>
                  )}
                </div>

                {/* Estimated Current Period Bill */}
                <div className="border border-slate-200 rounded-xl p-4 space-y-2">
                  <div className="text-xs font-semibold uppercase text-slate-500">Current Period Estimate</div>
                  {estimate?.hasActiveSubscription ? (
                    <>
                      <div className="text-2xl font-bold text-slate-900">
                        {formatCurrency(estimate.estimatedTotalDue, estimate.currency)}
                      </div>
                      <div className="text-xs text-slate-500">
                        Subtotal: {formatCurrency(estimate.subtotal, estimate.currency)} · Prepaid Settled:{' '}
                        {formatCurrency(estimate.prepaidApplied, estimate.currency)}
                      </div>
                      <div className="space-y-1 pt-2 border-t border-slate-100 text-xs">
                        {estimate.lineItems.map((li, i) => (
                          <div key={i} className="flex justify-between gap-2 text-slate-600">
                            <span className="truncate">{li.description}</span>
                            <span className="font-mono">{formatCurrency(li.amount, estimate.currency)}</span>
                          </div>
                        ))}
                      </div>
                    </>
                  ) : (
                    <p className="text-xs text-slate-500">Assign an active plan to compute estimates.</p>
                  )}
                </div>

                {/* Prepaid Wallet Balance + Credit Grant */}
                <div className="border border-slate-200 rounded-xl p-4 space-y-3">
                  <div className="text-xs font-semibold uppercase text-slate-500">Prepaid Credit Wallet</div>
                  <div className="text-2xl font-bold text-slate-900">
                    {formatCurrency(wallet?.balance ?? 0, wallet?.currency ?? currency)}
                  </div>
                  <div className="text-xs text-slate-500">
                    Available: {formatCurrency(wallet?.availableBalance ?? 0, currency)} · Reserved:{' '}
                    {formatCurrency(wallet?.reservedBalance ?? 0, currency)}
                  </div>
                  <form onSubmit={handleGrantCredit} className="pt-2 border-t border-slate-100 space-y-2">
                    <div className="flex gap-2">
                      <select
                        value={creditTxType}
                        onChange={(e) => setCreditTxType(e.target.value as 'CREDIT_GRANT' | 'ADJUSTMENT')}
                        className="px-2 py-1 rounded border border-slate-300 text-xs"
                      >
                        <option value="CREDIT_GRANT">Grant Credits</option>
                        <option value="ADJUSTMENT">Adjustment</option>
                      </select>
                      {creditTxType === 'ADJUSTMENT' && (
                        <select
                          value={creditDirection}
                          onChange={(e) => setCreditDirection(e.target.value as 'CREDIT' | 'DEBIT')}
                          className="px-2 py-1 rounded border border-slate-300 text-xs"
                        >
                          <option value="CREDIT">CREDIT (+)</option>
                          <option value="DEBIT">DEBIT (-)</option>
                        </select>
                      )}
                      <input
                        type="number"
                        step="0.01"
                        min="0.01"
                        required
                        value={creditAmount}
                        onChange={(e) => setCreditAmount(e.target.value)}
                        className="w-24 px-2 py-1 rounded border border-slate-300 text-xs"
                      />
                    </div>
                    <div className="flex gap-2">
                      <input
                        type="text"
                        value={creditDesc}
                        onChange={(e) => setCreditDesc(e.target.value)}
                        placeholder="Reason"
                        className="flex-1 min-w-0 px-2 py-1 rounded border border-slate-300 text-xs"
                      />
                      <button
                        type="submit"
                        disabled={creditBusy}
                        className="px-3 py-1 rounded bg-emerald-600 text-white text-xs font-medium hover:bg-emerald-700"
                      >
                        {creditBusy ? '...' : 'Apply'}
                      </button>
                    </div>
                  </form>
                </div>
              </div>

              {/* Customer Usage & Wallet Ledger */}
              <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
                <div className="border border-slate-200 rounded-xl p-4 space-y-2">
                  <h3 className="text-xs font-semibold uppercase text-slate-500">Consumed Usage Aggregates</h3>
                  {usage.length === 0 ? (
                    <p className="text-xs text-slate-500">No usage recorded yet.</p>
                  ) : (
                    <div className="space-y-1.5 text-xs">
                      {usage.map((u) => (
                        <div key={u.id} className="flex justify-between gap-2 py-1 border-b border-slate-100 last:border-0">
                          <span className="font-mono text-slate-700">
                            {u.metricCode} ({u.eventCount} events)
                          </span>
                          <span className="font-medium text-slate-900">
                            {formatQuantity(u.totalQuantity)} {u.unitLabel}{' '}
                            {u.reservedQuantity > 0 && `(res: ${formatQuantity(u.reservedQuantity)})`}
                          </span>
                        </div>
                      ))}
                    </div>
                  )}
                </div>

                <div className="border border-slate-200 rounded-xl p-4 space-y-2">
                  <h3 className="text-xs font-semibold uppercase text-slate-500">Recent Wallet Ledger &amp; Invoices</h3>
                  {(wallet?.recentTransactions.length ?? 0) === 0 && invoices.length === 0 ? (
                    <p className="text-xs text-slate-500">No wallet ledger entries or invoices yet.</p>
                  ) : (
                    <div className="space-y-1.5 text-xs">
                      {wallet?.recentTransactions.slice(0, 5).map((tx) => (
                        <div key={tx.id} className="flex justify-between gap-2 py-1 border-b border-slate-100">
                          <span className="truncate">
                            <StatusBadge status={tx.direction} label={tx.txType} /> {tx.description}
                          </span>
                          <span className="font-mono shrink-0">
                            {tx.direction === 'CREDIT' ? '+' : '-'}
                            {formatCurrency(tx.amount, currency)} (Bal: {formatCurrency(tx.balanceAfter, currency)})
                          </span>
                        </div>
                      ))}
                      {invoices.slice(0, 3).map((inv) => (
                        <div key={inv.id} className="flex justify-between gap-2 py-1 border-b border-slate-100 last:border-0">
                          <span className="font-mono text-slate-700">{inv.invoiceNumber}</span>
                          <span className="flex items-center gap-1.5">
                            <StatusBadge status={inv.status} />
                            <StatusBadge status={inv.paymentStatus} />
                            <span className="font-mono">{formatCurrency(inv.totalDue, inv.currency)}</span>
                          </span>
                        </div>
                      ))}
                    </div>
                  )}
                </div>
              </div>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
