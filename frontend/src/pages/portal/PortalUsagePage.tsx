import { useCallback, useEffect, useState } from 'react';
import { Bar, BarChart, CartesianGrid, Legend, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { useCustomerAuth } from '../../auth/customerAuth';
import { DataTable } from '../../components/ui/DataTable';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorBanner } from '../../components/ui/ErrorBanner';
import { LoadingState } from '../../components/ui/LoadingState';
import { StatusBadge } from '../../components/ui/StatusBadge';
import { formatDateTime, formatQuantity } from '../../lib/format';
import type {
  EntitlementCheckResponse,
  PagedResponse,
  UsageAggregateResponse,
  UsageEventResponse,
} from '../../types/api';

export function PortalUsagePage() {
  const { api } = useCustomerAuth();
  const [entitlements, setEntitlements] = useState<EntitlementCheckResponse | null>(null);
  const [aggregates, setAggregates] = useState<UsageAggregateResponse[]>([]);
  const [eventsPage, setEventsPage] = useState<PagedResponse<UsageEventResponse> | null>(null);
  const [page, setPage] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);

  const loadData = useCallback(async () => {
    if (!api) return;
    setLoading(true);
    setError(null);
    try {
      const [ent, aggs, evs] = await Promise.all([
        api.entitlements(),
        api.usage(),
        api.usageEvents(page, 20),
      ]);
      setEntitlements(ent);
      setAggregates(aggs);
      setEventsPage(evs);
    } catch (err) {
      setError(err);
    } finally {
      setLoading(false);
    }
  }, [api, page]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-bold text-slate-900">Usage &amp; Quotas</h1>
        <p className="text-sm text-slate-500">
          Consumed versus reserved usage, hard quota limits, feature gates, and metered event history.
        </p>
      </div>

      <ErrorBanner error={error} onRetry={() => void loadData()} />

      {loading && !eventsPage ? (
        <LoadingState rows={5} label="Loading your usage records..." />
      ) : (
        <>
          {entitlements && entitlements.quotas.length > 0 && (
            <div className="bg-white border border-slate-200 rounded-xl p-6 space-y-4">
              <h2 className="text-base font-semibold text-slate-900">Current Period Quota Limits</h2>
              <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                {entitlements.quotas.map((q) => {
                  const totalUsed = q.usedQuantity + q.reservedQuantity;
                  const pct = q.hardLimit && q.hardLimit > 0 ? Math.min(100, (totalUsed / q.hardLimit) * 100) : 0;
                  const barColor = pct >= 95 ? 'bg-rose-500' : pct >= 75 ? 'bg-amber-500' : 'bg-emerald-500';
                  return (
                    <div key={q.metricCode} className="border border-slate-200 rounded-xl p-4 space-y-2">
                      <div className="flex items-center justify-between">
                        <span className="font-mono text-sm font-semibold text-slate-900">{q.metricCode}</span>
                        {q.hardLimit != null ? (
                          <StatusBadge
                            status={q.remainingQuota === 0 ? 'FAILED' : 'ACTIVE'}
                            label={q.remainingQuota === 0 ? 'EXHAUSTED' : `${formatQuantity(q.remainingQuota)} LEFT`}
                          />
                        ) : (
                          <StatusBadge status="ACTIVE" label="UNLIMITED" />
                        )}
                      </div>
                      <div className="text-xs text-slate-600 flex justify-between">
                        <span>Consumed: {formatQuantity(q.usedQuantity)}</span>
                        <span>Reserved: {formatQuantity(q.reservedQuantity)}</span>
                        <span>Included: {formatQuantity(q.includedQuantity)}</span>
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
            </div>
          )}

          {aggregates.length > 0 && (
            <div className="bg-white border border-slate-200 rounded-xl p-6 space-y-3">
              <h2 className="text-base font-semibold text-slate-900">Consumed vs Reserved by Metric &amp; Period</h2>
              <div className="h-64 w-full">
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart
                    data={aggregates.slice(0, 10).map((a) => ({
                      label: a.metricCode,
                      consumed: a.totalQuantity,
                      reserved: a.reservedQuantity,
                    }))}
                  >
                    <CartesianGrid strokeDasharray="3 3" stroke="#e2e8f0" />
                    <XAxis dataKey="label" tick={{ fontSize: 12, fill: '#64748b' }} />
                    <YAxis tick={{ fontSize: 12, fill: '#64748b' }} />
                    <Tooltip />
                    <Legend />
                    <Bar dataKey="consumed" name="Consumed" fill="#059669" radius={[4, 4, 0, 0]} />
                    <Bar dataKey="reserved" name="Reserved Hold" fill="#f59e0b" radius={[4, 4, 0, 0]} />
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
                description="Your metered resource consumption across billing cycles will appear here."
              />
            ) : (
              <DataTable
                rows={aggregates}
                rowKey={(a) => a.id}
                columns={[
                  {
                    key: 'metric',
                    header: 'Metric',
                    render: (a) => (
                      <div>
                        <span className="font-mono font-medium text-slate-900">{a.metricCode}</span>
                        <div className="text-xs text-slate-500">
                          {a.metricName} ({a.unitLabel})
                        </div>
                      </div>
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
                    key: 'consumed',
                    header: 'Consumed',
                    align: 'right',
                    render: (a) => <span className="font-mono font-semibold">{formatQuantity(a.totalQuantity)}</span>,
                  },
                  {
                    key: 'reserved',
                    header: 'Reserved',
                    align: 'right',
                    render: (a) => <span className="font-mono text-amber-700">{formatQuantity(a.reservedQuantity)}</span>,
                  },
                  { key: 'events', header: 'Events', align: 'right', render: (a) => a.eventCount },
                ]}
              />
            )}
          </div>

          <div className="space-y-3">
            <h2 className="text-base font-semibold text-slate-900">Usage Event History</h2>
            {!eventsPage || eventsPage.content.length === 0 ? (
              <EmptyState
                title="No usage events recorded"
                description="Events recorded from connected applications will appear here with timestamps."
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
                  { key: 'metric', header: 'Metric', render: (ev) => <span className="font-mono font-medium">{ev.metricCode}</span> },
                  { key: 'qty', header: 'Quantity', align: 'right', render: (ev) => <span className="font-mono">{formatQuantity(ev.quantity)}</span> },
                  { key: 'status', header: 'Attribution', render: (ev) => <StatusBadge status={ev.attributionStatus} /> },
                  {
                    key: 'occurred',
                    header: 'Occurred At',
                    render: (ev) => <span className="text-xs text-slate-500">{formatDateTime(ev.occurredAt)}</span>,
                  },
                  {
                    key: 'received',
                    header: 'Recorded At',
                    render: (ev) => <span className="text-xs text-slate-500">{formatDateTime(ev.receivedAt)}</span>,
                  },
                ]}
              />
            )}
          </div>
        </>
      )}
    </div>
  );
}
