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
import { formatDateTime } from '../../lib/format';
import type { CustomerResponse, PlanResponse, SubscriptionDetailResponse } from '../../types/api';

export function SubscriptionsPage() {
  const { api, selectedAppId, selectedApp } = useDeveloperAuth();
  const [subscriptions, setSubscriptions] = useState<SubscriptionDetailResponse[]>([]);
  const [customers, setCustomers] = useState<CustomerResponse[]>([]);
  const [plans, setPlans] = useState<PlanResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [success, setSuccess] = useState<string | null>(null);

  const [customerId, setCustomerId] = useState('');
  const [planId, setPlanId] = useState('');
  const [resetPeriod, setResetPeriod] = useState(false);
  const [submitting, setSubmitting] = useState(false);

  const [confirmAction, setConfirmAction] = useState<{
    type: 'RENEW' | 'CANCEL';
    subId: string;
    label: string;
  } | null>(null);
  const [actionBusy, setActionBusy] = useState(false);

  const loadAll = useCallback(async () => {
    if (!api || !selectedAppId) return;
    setLoading(true);
    setError(null);
    try {
      const [subList, custList, planList] = await Promise.all([
        api.listAppSubscriptions(selectedAppId),
        api.listCustomers(selectedAppId),
        api.listPlans(selectedAppId),
      ]);
      setSubscriptions(subList);
      setCustomers(custList);
      setPlans(planList);
      if (custList.length > 0 && !customerId) setCustomerId(custList[0].id);
      if (planList.length > 0 && !planId) setPlanId(planList[0].id);
    } catch (err) {
      setError(err);
    } finally {
      setLoading(false);
    }
  }, [api, selectedAppId, customerId, planId]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const handleAssign = async (e: FormEvent) => {
    e.preventDefault();
    if (!api || !selectedAppId || !customerId || !planId) return;
    setSubmitting(true);
    setError(null);
    setSuccess(null);
    try {
      await api.assignPlan(selectedAppId, customerId, {
        planId,
        resetPeriodOnChange: resetPeriod,
      });
      setSuccess('Subscription plan assigned/updated successfully.');
      await loadAll();
    } catch (err) {
      setError(err);
    } finally {
      setSubmitting(false);
    }
  };

  const executeConfirm = async () => {
    if (!api || !selectedAppId || !confirmAction) return;
    setActionBusy(true);
    setError(null);
    setSuccess(null);
    try {
      if (confirmAction.type === 'RENEW') {
        await api.renewSubscription(selectedAppId, confirmAction.subId);
        setSuccess(`Renewed subscription ${confirmAction.label} to next billing period.`);
      } else {
        await api.cancelSubscription(selectedAppId, confirmAction.subId);
        setSuccess(`Cancelled subscription ${confirmAction.label}.`);
      }
      setConfirmAction(null);
      await loadAll();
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
      <div>
        <h1 className="text-2xl font-bold text-slate-900">Subscriptions</h1>
        <p className="text-sm text-slate-500">
          Assign plans, switch tiers, renew billing cycles, and cancel subscriptions for{' '}
          <span className="font-medium text-slate-700">{selectedApp?.name}</span>.
        </p>
      </div>

      <ErrorBanner error={error} onRetry={() => void loadAll()} />
      <SuccessBanner message={success} onDismiss={() => setSuccess(null)} />

      <form onSubmit={handleAssign} className="bg-white border border-slate-200 rounded-xl p-6 space-y-4">
        <h2 className="text-base font-semibold text-slate-900">Assign or Switch Customer Plan</h2>
        {customers.length === 0 || plans.length === 0 ? (
          <p className="text-xs text-amber-700">
            Create at least one Customer and one Pricing Plan before assigning a subscription.
          </p>
        ) : (
          <div className="grid grid-cols-1 md:grid-cols-3 gap-4 items-end">
            <div>
              <label className="block text-xs font-medium text-slate-700 mb-1">Customer</label>
              <select
                value={customerId}
                onChange={(e) => setCustomerId(e.target.value)}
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
              <label className="block text-xs font-medium text-slate-700 mb-1">Pricing Plan</label>
              <select
                value={planId}
                onChange={(e) => setPlanId(e.target.value)}
                className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm"
              >
                {plans.map((p) => (
                  <option key={p.id} value={p.id}>
                    {p.name} ({p.code} · {p.billingMode})
                  </option>
                ))}
              </select>
            </div>
            <label className="flex items-center gap-2 text-xs text-slate-700 pb-2">
              <input
                type="checkbox"
                checked={resetPeriod}
                onChange={(e) => setResetPeriod(e.target.checked)}
              />
              Reset billing period window on change
            </label>
          </div>
        )}
        <button
          type="submit"
          disabled={submitting || customers.length === 0 || plans.length === 0}
          className="px-4 py-2 rounded-lg bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-700 disabled:opacity-50"
        >
          {submitting ? 'Applying...' : 'Assign / Switch Plan'}
        </button>
      </form>

      {loading ? (
        <LoadingState rows={4} label="Loading subscriptions..." />
      ) : subscriptions.length === 0 ? (
        <EmptyState
          title="No subscriptions yet"
          description="Assign a pricing plan to any customer above to activate entitlements, quotas, and billing periods."
        />
      ) : (
        <DataTable
          rows={subscriptions}
          rowKey={(item) => item.subscription.id}
          columns={[
            {
              key: 'customer',
              header: 'Customer',
              render: (item) => {
                const c = customerMap.get(item.subscription.customerId);
                return (
                  <div>
                    <div className="font-medium text-slate-900">{c?.name ?? item.subscription.customerId}</div>
                    <div className="font-mono text-xs text-slate-500">{c?.externalCustomerId}</div>
                  </div>
                );
              },
            },
            {
              key: 'plan',
              header: 'Plan',
              render: (item) => (
                <div className="space-y-0.5">
                  <div className="font-medium text-slate-900">
                    {item.subscription.planName}{' '}
                    <span className="font-mono text-xs text-slate-500">v{item.subscription.planVersionNumber}</span>
                  </div>
                  <div className="flex gap-1">
                    <StatusBadge status={item.subscription.billingMode} />
                    <span className="text-xs text-slate-500">{item.subscription.billingInterval}</span>
                  </div>
                </div>
              ),
            },
            {
              key: 'status',
              header: 'Status',
              render: (item) => <StatusBadge status={item.subscription.status} />,
            },
            {
              key: 'period',
              header: 'Current Period',
              render: (item) => (
                <span className="text-xs text-slate-600">
                  {formatDateTime(item.subscription.currentPeriodStart)} &rarr;{' '}
                  {formatDateTime(item.subscription.currentPeriodEnd)}
                </span>
              ),
            },
            {
              key: 'history',
              header: 'Events',
              render: (item) => <span className="text-xs text-slate-500">{item.history.length} changes</span>,
            },
            {
              key: 'actions',
              header: 'Actions',
              align: 'right',
              render: (item) =>
                item.subscription.status === 'ACTIVE' ? (
                  <div className="flex items-center justify-end gap-2">
                    <button
                      type="button"
                      onClick={() =>
                        setConfirmAction({
                          type: 'RENEW',
                          subId: item.subscription.id,
                          label: item.subscription.planName,
                        })
                      }
                      className="text-xs font-medium text-indigo-600 hover:underline"
                    >
                      Renew
                    </button>
                    <button
                      type="button"
                      onClick={() =>
                        setConfirmAction({
                          type: 'CANCEL',
                          subId: item.subscription.id,
                          label: item.subscription.planName,
                        })
                      }
                      className="text-xs font-medium text-rose-600 hover:underline"
                    >
                      Cancel
                    </button>
                  </div>
                ) : (
                  <span className="text-xs text-slate-400">Ended</span>
                ),
            },
          ]}
        />
      )}

      <ConfirmDialog
        open={Boolean(confirmAction)}
        title={confirmAction?.type === 'RENEW' ? 'Renew Subscription' : 'Cancel Subscription'}
        message={
          confirmAction?.type === 'RENEW'
            ? `Advance "${confirmAction.label}" to the next billing interval and initialize fresh period aggregates?`
            : `Cancel "${confirmAction?.label}"? Customer will lose active entitlements and quota access immediately.`
        }
        confirmLabel={confirmAction?.type === 'RENEW' ? 'Renew Period' : 'Cancel Subscription'}
        destructive={confirmAction?.type === 'CANCEL'}
        busy={actionBusy}
        onConfirm={() => void executeConfirm()}
        onCancel={() => setConfirmAction(null)}
      />
    </div>
  );
}
