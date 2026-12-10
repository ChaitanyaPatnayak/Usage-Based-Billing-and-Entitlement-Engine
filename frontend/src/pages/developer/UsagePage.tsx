import { useCallback, useEffect, useState } from 'react';
import { Bar, BarChart, CartesianGrid, Legend, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { useDeveloperAuth } from '../../auth/developerAuth';
import { NoAppSelected } from '../../components/developer/NoAppSelected';
import { ConfirmDialog } from '../../components/ui/ConfirmDialog';
import { DataTable } from '../../components/ui/DataTable';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorBanner } from '../../components/ui/ErrorBanner';
import { LoadingState } from '../../components/ui/LoadingState';
import { StatusBadge } from '../../components/ui/StatusBadge';
import { SuccessBanner } from '../../components/ui/SuccessBanner';
import { formatDateTime, formatQuantity } from '../../lib/format';
import type { CustomerResponse, PagedResponse, UsageAggregateResponse, UsageEventResponse } from '../../types/api';

export function UsagePage() {
  const { api, selectedAppId, selectedApp } = useDeveloperAuth();
  const [customers, setCustomers] = useState<CustomerResponse[]>([]);
  const [filterCustomerId, setFilterCustomerId] = useState<string>('');
  const [aggregates, setAggregates] = useState<UsageAggregateResponse[]>([]);
  const [eventsPage, setEventsPage] = useState<PagedResponse<UsageEventResponse> | null>(null);
  const [page, setPage] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [success, setSuccess] = useState<string | null>(null);

  const [finalizeTarget, setFinalizeTarget] = useState<UsageAggregateResponse | null>(null);
  const [finalizing, setFinalizing] = useState(false);

  const loadUsage = useCallback(async () => {
    if (!api || !selectedAppId) return;
    setLoading(true);
    setError(null);
    try {
      const custFilter = filterCustomerId || undefined;
      const [custList, aggList, evPage] = await Promise.all([
        api.listCustomers(selectedAppId),
        api.listUsageAggregates(selectedAppId, custFilter),
        api.listUsageEvents(selectedAppId, page, 20, custFilter),
      ]);
      setCustomers(custList);
      setAggregates(aggList);
      setEventsPage(evPage);
    } catch (err) {
      setError(err);
    } finally {
      setLoading(false);
    }
  }, [api, selectedAppId, filterCustomerId, page]);

  useEffect(() => {
    void loadUsage();
  }, [loadUsage]);

  const handleFinalizePeriod = async () => {
    if (!api || !selectedAppId || !finalizeTarget) return;
    setFinalizing(true);
    setError(null);
    setSuccess(null);
    try {
      const res = await api.finalizePeriod(selectedAppId, {
        externalCustomerId: finalizeTarget.externalCustomerId,
        periodStart: finalizeTarget.periodStart,
      }) as { status: string; periodStart: string };
      setSuccess(
        `Billing period starting ${formatDateTime(res.periodStart)} finalized (${res.status}) for ${finalizeTarget.externalCustomerId}.`
      );
      setFinalizeTarget(null);
      await loadUsage();
    } catch (err) {
      setError(err);
    } finally {
      setFinalizing(false);
    }
  };

  if (!selectedAppId) return <NoAppSelected />;

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Usage Metering &amp; Billing Periods</h1>
          <p className="text-sm text-slate-500">
            Inspect aggregated consumption, active reservations, raw events, and period finalization for{' '}
            <span className="font-medium text-slate-700">{selectedApp?.name}</span>.
          </p>
        </div>

        <select
          aria-label="Filter by customer"
          value={filterCustomerId}
          onChange={(e) => {
            setFilterCustomerId(e.target.value);
            setPage(0);
          }}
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

      <ErrorBanner error={error} onRetry={() => void loadUsage()} />
      <SuccessBanner message={success} onDismiss={() => setSuccess(null)} />

      {loading && !eventsPage ? (
        <LoadingState rows={5} label="Loading usage aggregates & events..." />
      ) : (
        <>
          {aggregates.length > 0 && (
            <div className="bg-white border border-slate-200 rounded-xl p-5 space-y-3">
              <h2 className="text-base font-semibold text-slate-900">Consumed vs Reserved Usage by Aggregate</h2>
              <div className="h-64 w-full">
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart
                    data={aggregates.slice(0, 12).map((a) => ({
                      label: `${a.externalCustomerId}:${a.metricCode}`,
                      consumed: a.totalQuantity,
                      reserved: a.reservedQuantity,
                    }))}
                  >
                    <CartesianGrid strokeDasharray="3 3" stroke="#e2e8f0" />
                    <XAxis dataKey="label" tick={{ fontSize: 11, fill: '#64748b' }} />
                    <YAxis tick={{ fontSize: 12, fill: '#64748b' }} />
                    <Tooltip />
                    <Legend />
                    <Bar dataKey="consumed" name="Consumed" fill="#4f46e5" radius={[4, 4, 0, 0]} />
                    <Bar dataKey="reserved" name="In-Flight Reserved" fill="#f59e0b" radius={[4, 4, 0, 0]} />
                  </BarChart>
                </ResponsiveContainer>
              </div>
            </div>
          )}

          <div className="space-y-3">
            <h2 className="text-base font-semibold text-slate-900">Usage Aggregates</h2>
            {aggregates.length === 0 ? (
              <EmptyState
                title="No usage aggregates yet"
                description="Consumed usage events and reservation holds appear here grouped by customer, metric, and billing period."
              />
            ) : (
              <DataTable
                rows={aggregates}
                rowKey={(a) => a.id}
                columns={[
                  {
                    key: 'cust',
                    header: 'Customer',
                    render: (a) => <span className="font-mono text-xs">{a.externalCustomerId}</span>,
                  },
                  {
                    key: 'metric',
                    header: 'Metric',
                    render: (a) => (
                      <span>
                        <span className="font-mono font-medium">{a.metricCode}</span>{' '}
                        <span className="text-xs text-slate-500">({a.unitLabel})</span>
                      </span>
                    ),
                  },
                  {
                    key: 'period',
                    header: 'Billing Period',
                    render: (a) => (
                      <span className="text-xs text-slate-600">
                        {formatDateTime(a.periodStart)} &rarr; {formatDateTime(a.periodEnd)}
                      </span>
                    ),
                  },
                  {
                    key: 'qty',
                    header: 'Consumed',
                    align: 'right',
                    render: (a) => <span className="font-mono font-semibold">{formatQuantity(a.totalQuantity)}</span>,
                  },
                  {
                    key: 'res',
                    header: 'Reserved',
                    align: 'right',
                    render: (a) => <span className="font-mono text-amber-700">{formatQuantity(a.reservedQuantity)}</span>,
                  },
                  { key: 'events', header: 'Events', align: 'right', render: (a) => a.eventCount },
                  {
                    key: 'finalize',
                    header: 'Period Action',
                    align: 'right',
                    render: (a) => (
                      <button
                        type="button"
                        onClick={() => setFinalizeTarget(a)}
                        className="text-xs font-medium text-indigo-600 hover:underline"
                      >
                        Finalize Period
                      </button>
                    ),
                  },
                ]}
              />
            )}
          </div>

          <div className="space-y-3">
            <h2 className="text-base font-semibold text-slate-900">Raw Usage Event Stream</h2>
            {!eventsPage || eventsPage.content.length === 0 ? (
              <EmptyState
                title="No ingested usage events"
                description="Events sent via /api/v1/sdk/usage/events or authorize-and-consume will stream here."
              />
            ) : (
              <DataTable
                rows={eventsPage.content}
                rowKey={(ev) => ev.eventId}
                pagination={{
                  page: eventsPage.page,
                  totalPages: eventsPage.totalPages,
                  totalElements: eventsPage.totalElements,
                  onPageChange: (next) => setPage(next),
                }}
                columns={[
                  {
                    key: 'cust',
                    header: 'Customer',
                    render: (ev) => <span className="font-mono text-xs">{ev.externalCustomerId}</span>,
                  },
                  {
                    key: 'metric',
                    header: 'Metric',
                    render: (ev) => <span className="font-mono font-medium">{ev.metricCode}</span>,
                  },
                  {
                    key: 'qty',
                    header: 'Quantity',
                    align: 'right',
                    render: (ev) => <span className="font-mono">{formatQuantity(ev.quantity)}</span>,
                  },
                  {
                    key: 'attr',
                    header: 'Attribution',
                    render: (ev) => <StatusBadge status={ev.attributionStatus} />,
                  },
                  {
                    key: 'occurred',
                    header: 'Occurred At',
                    render: (ev) => <span className="text-xs text-slate-500">{formatDateTime(ev.occurredAt)}</span>,
                  },
                  {
                    key: 'received',
                    header: 'Received At',
                    render: (ev) => <span className="text-xs text-slate-500">{formatDateTime(ev.receivedAt)}</span>,
                  },
                ]}
              />
            )}
          </div>
        </>
      )}

      <ConfirmDialog
        open={Boolean(finalizeTarget)}
        title="Finalize Customer Billing Period"
        message={`Finalize the billing period starting ${formatDateTime(finalizeTarget?.periodStart)} for "${finalizeTarget?.externalCustomerId}"? Subsequent delayed events will follow the application's late-event policy.`}
        confirmLabel="Finalize Period"
        busy={finalizing}
        onConfirm={() => void handleFinalizePeriod()}
        onCancel={() => setFinalizeTarget(null)}
      />
    </div>
  );
}
