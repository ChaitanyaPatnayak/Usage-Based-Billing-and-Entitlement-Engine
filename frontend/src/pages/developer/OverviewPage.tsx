import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Area,
  AreaChart,
  Bar,
  BarChart,
  CartesianGrid,
  Legend,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { useDeveloperAuth } from '../../auth/developerAuth';
import { NoAppSelected } from '../../components/developer/NoAppSelected';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorBanner } from '../../components/ui/ErrorBanner';
import { InvoiceIcon, MetricIcon, UsersIcon, WalletIcon } from '../../components/ui/Icons';
import { LoadingState } from '../../components/ui/LoadingState';
import { MetricCard } from '../../components/ui/MetricCard';
import { formatCurrency, formatDateTime, formatQuantity } from '../../lib/format';
import type { AnalyticsOverviewResponse } from '../../types/api';

const SERIES_COLORS = ['#4f46e5', '#0ea5e9', '#10b981', '#f59e0b', '#ec4899'];

export function OverviewPage() {
  const { api, selectedAppId, selectedApp } = useDeveloperAuth();
  const [days, setDays] = useState(14);
  const [data, setData] = useState<AnalyticsOverviewResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);

  const loadOverview = useCallback(async () => {
    if (!api || !selectedAppId) return;
    setLoading(true);
    setError(null);
    try {
      const res = await api.getAnalyticsOverview(selectedAppId, days);
      setData(res);
    } catch (err) {
      setError(err);
    } finally {
      setLoading(false);
    }
  }, [api, selectedAppId, days]);

  useEffect(() => {
    void loadOverview();
  }, [loadOverview]);

  const { chartData, metricCodes } = useMemo(() => {
    if (!data?.dailyUsage?.length) {
      return { chartData: [], metricCodes: [] as string[] };
    }
    const codesSet = new Set<string>();
    const byDay = new Map<string, Record<string, string | number>>();
    for (const point of data.dailyUsage) {
      codesSet.add(point.metricCode);
      const existing = byDay.get(point.day) ?? { day: point.day };
      existing[point.metricCode] = point.totalQuantity;
      byDay.set(point.day, existing);
    }
    return {
      chartData: Array.from(byDay.values()),
      metricCodes: Array.from(codesSet),
    };
  }, [data]);

  if (!selectedAppId) return <NoAppSelected />;

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Overview &amp; Analytics</h1>
          <p className="text-sm text-slate-500">
            Live consumption, invoicing, and payment telemetry for{' '}
            <span className="font-medium text-slate-700">{selectedApp?.name}</span>
          </p>
        </div>

        <div className="flex items-center gap-2">
          {data && (
            <span className="text-xs px-2.5 py-1 rounded-full bg-slate-100 text-slate-700 border border-slate-200">
              Gateway: {data.simulatorMode ? 'Simulator Test Mode' : 'Razorpay Live/Sandbox'}
            </span>
          )}
          <select
            aria-label="Timeframe"
            value={days}
            onChange={(e) => setDays(Number(e.target.value))}
            className="text-sm border border-slate-300 rounded-lg bg-white px-3 py-1.5 focus:outline-none focus:ring-2 focus:ring-indigo-500"
          >
            <option value={7}>Last 7 days</option>
            <option value={14}>Last 14 days</option>
            <option value={30}>Last 30 days</option>
          </select>
        </div>
      </div>

      <ErrorBanner error={error} onRetry={() => void loadOverview()} />

      {loading && !data ? (
        <LoadingState rows={5} label="Loading analytics overview..." />
      ) : data ? (
        <>
          <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
            <MetricCard
              label="Customers"
              value={String(data.totalCustomers)}
              subtext={`${data.activeCustomers} active`}
              accent="indigo"
              icon={<UsersIcon className="w-4 h-4" />}
            />
            <MetricCard
              label="Active Subscriptions"
              value={String(data.activeSubscriptions)}
              subtext={`${data.prepaidSubscriptions} Prepaid · ${data.postpaidSubscriptions} Postpaid`}
              accent="slate"
              icon={<MetricIcon className="w-4 h-4" />}
            />
            <MetricCard
              label="Collected Revenue"
              value={formatCurrency(data.totalCollectedAmount, data.currency)}
              subtext={`Outstanding: ${formatCurrency(data.totalOutstandingAmount, data.currency)}`}
              accent="emerald"
              icon={<InvoiceIcon className="w-4 h-4" />}
            />
            <MetricCard
              label="Total Usage"
              value={formatQuantity(data.totalUsageQuantity)}
              subtext={`Across ${data.totalUsageEvents} recorded events`}
              accent="amber"
              icon={<WalletIcon className="w-4 h-4" />}
            />
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
            <div className="bg-white border border-slate-200 rounded-xl p-4 space-y-1">
              <div className="text-xs font-medium text-slate-500 uppercase">Invoice Pipeline</div>
              <div className="text-sm text-slate-800">
                <span className="font-semibold">{data.finalizedInvoices}</span> finalized ({data.paidInvoices} paid ·{' '}
                {data.unpaidInvoices} unpaid) · <span className="font-semibold">{data.draftInvoices}</span> drafts
              </div>
              <div className="text-xs text-slate-500">
                Total Billed: {formatCurrency(data.totalBilledAmount, data.currency)}
              </div>
            </div>
            <div className="bg-white border border-slate-200 rounded-xl p-4 space-y-1">
              <div className="text-xs font-medium text-slate-500 uppercase">Payment Collections</div>
              <div className="text-sm text-slate-800">
                <span className="font-semibold">{data.succeededPayments}</span> succeeded ·{' '}
                <span className="font-semibold">{data.pendingPayments}</span> pending ·{' '}
                <span className="font-semibold">{data.refundedPayments}</span> refunded
              </div>
              <div className="text-xs text-slate-500">
                Settled Volume: {formatCurrency(data.totalPaymentVolume, data.currency)}
              </div>
            </div>
            <div className="bg-white border border-slate-200 rounded-xl p-4 space-y-1">
              <div className="text-xs font-medium text-slate-500 uppercase">Snapshot Generated</div>
              <div className="text-sm font-medium text-slate-800">{formatDateTime(data.generatedAt)}</div>
              <div className="text-xs text-slate-500">Application Currency: {data.currency}</div>
            </div>
          </div>

          <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
            <div className="bg-white border border-slate-200 rounded-xl p-5 space-y-4">
              <div>
                <h2 className="text-base font-semibold text-slate-900">Daily Usage Trend</h2>
                <p className="text-xs text-slate-500">Aggregated quantity by UTC date and billable metric</p>
              </div>
              {chartData.length === 0 ? (
                <EmptyState
                  title="No usage events yet"
                  description="Ingest usage events from an SDK integration or AIConnect to populate daily consumption charts."
                />
              ) : (
                <div className="h-72 w-full">
                  <ResponsiveContainer width="100%" height="100%">
                    <AreaChart data={chartData} margin={{ top: 10, right: 16, left: 0, bottom: 0 }}>
                      <CartesianGrid strokeDasharray="3 3" stroke="#e2e8f0" />
                      <XAxis dataKey="day" tick={{ fontSize: 12, fill: '#64748b' }} />
                      <YAxis tick={{ fontSize: 12, fill: '#64748b' }} />
                      <Tooltip />
                      <Legend />
                      {metricCodes.map((code, idx) => (
                        <Area
                          key={code}
                          type="monotone"
                          dataKey={code}
                          stroke={SERIES_COLORS[idx % SERIES_COLORS.length]}
                          fill={SERIES_COLORS[idx % SERIES_COLORS.length]}
                          fillOpacity={0.15}
                          strokeWidth={2}
                        />
                      ))}
                    </AreaChart>
                  </ResponsiveContainer>
                </div>
              )}
            </div>

            <div className="bg-white border border-slate-200 rounded-xl p-5 space-y-4">
              <div>
                <h2 className="text-base font-semibold text-slate-900">Usage by Billable Metric</h2>
                <p className="text-xs text-slate-500">Cumulative quantity recorded per configured metric</p>
              </div>
              {data.metricBreakdown.length === 0 ? (
                <EmptyState
                  title="No metric activity recorded"
                  description="Once usage events arrive for configured metrics, totals will be plotted here."
                />
              ) : (
                <div className="h-72 w-full">
                  <ResponsiveContainer width="100%" height="100%">
                    <BarChart data={data.metricBreakdown} margin={{ top: 10, right: 16, left: 0, bottom: 0 }}>
                      <CartesianGrid strokeDasharray="3 3" stroke="#e2e8f0" />
                      <XAxis dataKey="metricCode" tick={{ fontSize: 12, fill: '#64748b' }} />
                      <YAxis tick={{ fontSize: 12, fill: '#64748b' }} />
                      <Tooltip />
                      <Bar dataKey="totalQuantity" name="Quantity" fill="#4f46e5" radius={[6, 6, 0, 0]} />
                    </BarChart>
                  </ResponsiveContainer>
                </div>
              )}
            </div>
          </div>
        </>
      ) : null}
    </div>
  );
}
