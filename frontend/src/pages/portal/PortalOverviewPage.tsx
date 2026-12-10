import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { useCustomerAuth } from '../../auth/customerAuth';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorBanner } from '../../components/ui/ErrorBanner';
import { InvoiceIcon, MetricIcon, OverviewIcon, WalletIcon } from '../../components/ui/Icons';
import { LoadingState } from '../../components/ui/LoadingState';
import { MetricCard } from '../../components/ui/MetricCard';
import { StatusBadge } from '../../components/ui/StatusBadge';
import { formatCurrency, formatDateTime, formatQuantity } from '../../lib/format';
import type {
  CustomerSubscriptionOverview,
  EntitlementCheckResponse,
  EstimatedChargeResponse,
  InvoiceResponse,
  WalletSummaryResponse,
} from '../../types/api';

export function PortalOverviewPage() {
  const { api } = useCustomerAuth();
  const [subOverview, setSubOverview] = useState<CustomerSubscriptionOverview | null>(null);
  const [entitlements, setEntitlements] = useState<EntitlementCheckResponse | null>(null);
  const [estimate, setEstimate] = useState<EstimatedChargeResponse | null>(null);
  const [wallet, setWallet] = useState<WalletSummaryResponse | null>(null);
  const [invoices, setInvoices] = useState<InvoiceResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);

  const loadAll = useCallback(async () => {
    if (!api) return;
    setLoading(true);
    setError(null);
    try {
      const [subRes, entRes, estRes, walRes, invRes] = await Promise.all([
        api.subscription(),
        api.entitlements(),
        api.estimatedCharges(),
        api.wallet(0, 5),
        api.invoices(),
      ]);
      setSubOverview(subRes);
      setEntitlements(entRes);
      setEstimate(estRes);
      setWallet(walRes);
      setInvoices(invRes);
    } catch (err) {
      setError(err);
    } finally {
      setLoading(false);
    }
  }, [api]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const activeSub = subOverview?.activeSubscription?.subscription ?? null;
  const unpaidInvoices = invoices.filter(
    (inv) => inv.status === 'FINALIZED' && (inv.paymentStatus === 'UNPAID' || inv.paymentStatus === 'PENDING')
  );
  const currency = estimate?.currency ?? wallet?.currency ?? 'INR';

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-bold text-slate-900">Plan &amp; Billing Overview</h1>
        <p className="text-sm text-slate-500">
          Your active subscription, enabled features, remaining quotas, and estimated charges for the current period.
        </p>
      </div>

      <ErrorBanner error={error} onRetry={() => void loadAll()} />

      {loading && !subOverview ? (
        <LoadingState rows={5} label="Loading your billing overview..." />
      ) : (
        <>
          {unpaidInvoices.length > 0 && (
            <div className="bg-amber-50 border border-amber-200 rounded-xl px-4 py-3 flex flex-col sm:flex-row sm:items-center sm:justify-between gap-2 text-sm text-amber-900">
              <span>
                You have <span className="font-semibold">{unpaidInvoices.length}</span> unpaid finalized invoice(s) awaiting payment.
              </span>
              <Link to="/portal/invoices" className="text-xs font-semibold text-amber-950 underline">
                Review &amp; Pay Invoices &rarr;
              </Link>
            </div>
          )}

          <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
            <MetricCard
              label="Current Plan"
              value={activeSub ? activeSub.planName : 'No Active Plan'}
              subtext={
                activeSub
                  ? `${activeSub.billingMode} · ${activeSub.billingInterval} (v${activeSub.planVersionNumber})`
                  : 'Contact application administrator'
              }
              accent="emerald"
              icon={<OverviewIcon className="w-4 h-4" />}
            />
            <MetricCard
              label="Estimated Period Due"
              value={formatCurrency(estimate?.estimatedTotalDue ?? 0, currency)}
              subtext={
                estimate?.hasActiveSubscription
                  ? `Subtotal ${formatCurrency(estimate.subtotal, currency)} · Prepaid -${formatCurrency(
                      estimate.prepaidApplied,
                      currency
                    )}`
                  : 'No active cycle'
              }
              accent="indigo"
              icon={<InvoiceIcon className="w-4 h-4" />}
            />
            <MetricCard
              label="Prepaid Available"
              value={formatCurrency(wallet?.availableBalance ?? 0, currency)}
              subtext={`Balance: ${formatCurrency(wallet?.balance ?? 0, currency)} · Hold: ${formatCurrency(
                wallet?.reservedBalance ?? 0,
                currency
              )}`}
              accent="emerald"
              icon={<WalletIcon className="w-4 h-4" />}
            />
            <MetricCard
              label="Feature Access"
              value={
                entitlements
                  ? `${Object.values(entitlements.features).filter(Boolean).length} / ${
                      Object.keys(entitlements.features).length
                    } Enabled`
                  : '—'
              }
              subtext={
                activeSub
                  ? `Ends ${formatDateTime(activeSub.currentPeriodEnd)}`
                  : 'No active subscription'
              }
              accent="slate"
              icon={<MetricIcon className="w-4 h-4" />}
            />
          </div>

          <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
            {/* Subscription & Features */}
            <div className="bg-white border border-slate-200 rounded-xl p-6 space-y-5">
              <div className="flex items-start justify-between gap-2">
                <div>
                  <h2 className="text-base font-semibold text-slate-900">Active Subscription &amp; Features</h2>
                  <p className="text-xs text-slate-500">Live entitlement permissions enforced across API requests</p>
                </div>
                {activeSub && <StatusBadge status={activeSub.status} />}
              </div>

              {!activeSub ? (
                <EmptyState
                  title="No active subscription"
                  description="You currently do not have an active plan assigned on this application."
                />
              ) : (
                <>
                  <div className="bg-slate-50 border border-slate-200 rounded-lg p-4 space-y-1 text-xs text-slate-600">
                    <div className="flex items-center justify-between">
                      <span className="font-semibold text-slate-900 text-sm">{activeSub.planName}</span>
                      <StatusBadge status={activeSub.billingMode} />
                    </div>
                    <div className="font-mono">
                      Plan Code: {activeSub.planCode} · Version {activeSub.planVersionNumber}
                    </div>
                    <div>
                      Billing Period: {formatDateTime(activeSub.currentPeriodStart)} &rarr;{' '}
                      {formatDateTime(activeSub.currentPeriodEnd)}
                    </div>
                  </div>

                  <div className="space-y-2">
                    <h3 className="text-xs font-semibold uppercase tracking-wider text-slate-500">
                      Available Features
                    </h3>
                    {Object.keys(entitlements?.features ?? {}).length === 0 ? (
                      <p className="text-xs text-slate-500">No explicit feature flags configured on this plan.</p>
                    ) : (
                      <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
                        {Object.entries(entitlements?.features ?? {}).map(([feat, enabled]) => (
                          <div
                            key={feat}
                            className="flex items-center justify-between px-3 py-2 rounded-lg border border-slate-200 text-xs"
                          >
                            <span className="font-mono text-slate-800">{feat}</span>
                            <StatusBadge status={enabled ? 'ALLOWED' : 'RESTRICTED'} />
                          </div>
                        ))}
                      </div>
                    )}
                  </div>
                </>
              )}
            </div>

            {/* Quotas & Estimated Charges */}
            <div className="bg-white border border-slate-200 rounded-xl p-6 space-y-5">
              <div>
                <h2 className="text-base font-semibold text-slate-900">Quota Utilization &amp; Estimated Charges</h2>
                <p className="text-xs text-slate-500">Read-only estimate for your active billing cycle</p>
              </div>

              {entitlements && entitlements.quotas.length > 0 && (
                <div className="space-y-3">
                  {entitlements.quotas.map((q) => {
                    const totalInUse = q.usedQuantity + q.reservedQuantity;
                    const pct = q.hardLimit && q.hardLimit > 0 ? Math.min(100, (totalInUse / q.hardLimit) * 100) : 0;
                    const barColor = pct >= 95 ? 'bg-rose-500' : pct >= 75 ? 'bg-amber-500' : 'bg-emerald-500';
                    return (
                      <div key={q.metricCode} className="space-y-1.5 text-xs">
                        <div className="flex justify-between">
                          <span className="font-mono font-semibold text-slate-800">{q.metricCode}</span>
                          <span className="text-slate-600">
                            {formatQuantity(q.usedQuantity)} used
                            {q.reservedQuantity > 0 ? ` (+${formatQuantity(q.reservedQuantity)} reserved)` : ''}
                            {q.hardLimit != null
                              ? ` / ${formatQuantity(q.hardLimit)} limit (${formatQuantity(q.remainingQuota)} left)`
                              : ` · Unlimited (${formatQuantity(q.includedQuantity)} included)`}
                          </span>
                        </div>
                        {q.hardLimit != null && (
                          <div className="w-full h-2 bg-slate-100 rounded-full overflow-hidden">
                            <div className={`h-full ${barColor}`} style={{ width: `${pct}%` }} />
                          </div>
                        )}
                      </div>
                    );
                  })}
                </div>
              )}

              {estimate?.hasActiveSubscription ? (
                <div className="border-t border-slate-100 pt-4 space-y-2">
                  <div className="text-xs font-semibold uppercase tracking-wider text-slate-500">
                    Estimated Period Breakdown
                  </div>
                  <div className="space-y-1.5 text-xs">
                    {estimate.lineItems.map((li, idx) => (
                      <div key={idx} className="flex justify-between gap-2 text-slate-700">
                        <span>
                          {li.description} ({formatQuantity(li.consumedQuantity)} units)
                        </span>
                        <span className="font-mono font-medium">{formatCurrency(li.amount, estimate.currency)}</span>
                      </div>
                    ))}
                  </div>
                  <div className="border-t border-slate-100 pt-2 flex justify-between text-sm font-bold text-slate-900">
                    <span>Estimated Net Due</span>
                    <span className="font-mono">{formatCurrency(estimate.estimatedTotalDue, estimate.currency)}</span>
                  </div>
                </div>
              ) : (
                <p className="text-xs text-slate-500">No active billing cycle estimate available.</p>
              )}
            </div>
          </div>
        </>
      )}
    </div>
  );
}
