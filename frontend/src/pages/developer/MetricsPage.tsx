import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { useDeveloperAuth } from '../../auth/developerAuth';
import { NoAppSelected } from '../../components/developer/NoAppSelected';
import { DataTable } from '../../components/ui/DataTable';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorBanner } from '../../components/ui/ErrorBanner';
import { LoadingState } from '../../components/ui/LoadingState';
import { SuccessBanner } from '../../components/ui/SuccessBanner';
import { formatDateTime } from '../../lib/format';
import type { BillableMetricResponse } from '../../types/api';

export function MetricsPage() {
  const { api, selectedAppId, selectedApp } = useDeveloperAuth();
  const [metrics, setMetrics] = useState<BillableMetricResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [success, setSuccess] = useState<string | null>(null);

  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [aggregationType, setAggregationType] = useState<'SUM' | 'COUNT' | 'MAX'>('SUM');
  const [unitLabel, setUnitLabel] = useState('requests');
  const [submitting, setSubmitting] = useState(false);

  const loadMetrics = useCallback(async () => {
    if (!api || !selectedAppId) return;
    setLoading(true);
    setError(null);
    try {
      setMetrics(await api.listMetrics(selectedAppId));
    } catch (err) {
      setError(err);
    } finally {
      setLoading(false);
    }
  }, [api, selectedAppId]);

  useEffect(() => {
    void loadMetrics();
  }, [loadMetrics]);

  const handleCreate = async (e: FormEvent) => {
    e.preventDefault();
    if (!api || !selectedAppId) return;
    setSubmitting(true);
    setError(null);
    setSuccess(null);
    try {
      const created = await api.createMetric(selectedAppId, {
        code: code.trim().toLowerCase(),
        name: name.trim(),
        aggregationType,
        unitLabel: unitLabel.trim(),
      });
      setCode('');
      setName('');
      setSuccess(`Defined billable metric "${created.code}" (${created.aggregationType}).`);
      await loadMetrics();
    } catch (err) {
      setError(err);
    } finally {
      setSubmitting(false);
    }
  };

  if (!selectedAppId) return <NoAppSelected />;

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-bold text-slate-900">Billable Metrics</h1>
        <p className="text-sm text-slate-500">
          Define metered usage dimensions for <span className="font-medium text-slate-700">{selectedApp?.name}</span>.
        </p>
      </div>

      <ErrorBanner error={error} onRetry={() => void loadMetrics()} />
      <SuccessBanner message={success} onDismiss={() => setSuccess(null)} />

      <form onSubmit={handleCreate} className="bg-white border border-slate-200 rounded-xl p-6 space-y-4">
        <h2 className="text-base font-semibold text-slate-900">Define Billable Metric</h2>
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">Metric Code</label>
            <input
              type="text"
              required
              pattern="^[a-z0-9_]+$"
              value={code}
              onChange={(e) => setCode(e.target.value)}
              placeholder="api_requests"
              className="w-full px-3 py-2 rounded-lg border border-slate-300 font-mono text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500"
            />
          </div>
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">Display Name</label>
            <input
              type="text"
              required
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder="API Requests"
              className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500"
            />
          </div>
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">Aggregation</label>
            <select
              value={aggregationType}
              onChange={(e) => setAggregationType(e.target.value as 'SUM' | 'COUNT' | 'MAX')}
              className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500"
            >
              <option value="SUM">SUM</option>
              <option value="COUNT">COUNT</option>
              <option value="MAX">MAX</option>
            </select>
          </div>
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">Unit Label</label>
            <input
              type="text"
              required
              value={unitLabel}
              onChange={(e) => setUnitLabel(e.target.value)}
              placeholder="requests"
              className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500"
            />
          </div>
        </div>
        <button
          type="submit"
          disabled={submitting}
          className="px-4 py-2 rounded-lg bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-700 disabled:opacity-50"
        >
          {submitting ? 'Creating...' : 'Create Metric'}
        </button>
      </form>

      {loading ? (
        <LoadingState rows={4} label="Loading metrics..." />
      ) : metrics.length === 0 ? (
        <EmptyState
          title="No billable metrics defined"
          description="Create at least one metric (such as api_requests or ai_tokens) before attaching pricing rules to plans."
        />
      ) : (
        <DataTable
          rows={metrics}
          rowKey={(m) => m.id}
          columns={[
            { key: 'code', header: 'Code', render: (m) => <span className="font-mono font-medium">{m.code}</span> },
            { key: 'name', header: 'Name', render: (m) => m.name },
            { key: 'agg', header: 'Aggregation', render: (m) => <span className="font-mono text-xs">{m.aggregationType}</span> },
            { key: 'unit', header: 'Unit Label', render: (m) => m.unitLabel },
            {
              key: 'created',
              header: 'Created',
              render: (m) => <span className="text-xs text-slate-500">{formatDateTime(m.createdAt)}</span>,
            },
          ]}
        />
      )}
    </div>
  );
}
