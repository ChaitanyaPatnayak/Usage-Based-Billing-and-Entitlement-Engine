import { useCallback, useEffect, useState } from 'react';
import { useDeveloperAuth } from '../../auth/developerAuth';
import { NoAppSelected } from '../../components/developer/NoAppSelected';
import { DataTable } from '../../components/ui/DataTable';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorBanner } from '../../components/ui/ErrorBanner';
import { LoadingState } from '../../components/ui/LoadingState';
import { StatusBadge } from '../../components/ui/StatusBadge';
import { formatDateTime, shortId } from '../../lib/format';
import type { AuditLogDto, PagedResponse } from '../../types/api';

export function AuditLogsPage() {
  const { api, selectedAppId, selectedApp } = useDeveloperAuth();
  const [logsPage, setLogsPage] = useState<PagedResponse<AuditLogDto> | null>(null);
  const [page, setPage] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);

  const loadLogs = useCallback(async () => {
    if (!api || !selectedAppId) return;
    setLoading(true);
    setError(null);
    try {
      setLogsPage(await api.listAuditLogs(selectedAppId, page, 25));
    } catch (err) {
      setError(err);
    } finally {
      setLoading(false);
    }
  }, [api, selectedAppId, page]);

  useEffect(() => {
    void loadLogs();
  }, [loadLogs]);

  if (!selectedAppId) return <NoAppSelected />;

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-bold text-slate-900">Audit Logs</h1>
        <p className="text-sm text-slate-500">
          Immutable security, pricing, wallet, invoice, payment, and refund audit events for{' '}
          <span className="font-medium text-slate-700">{selectedApp?.name}</span>.
        </p>
      </div>

      <ErrorBanner error={error} onRetry={() => void loadLogs()} />

      {loading && !logsPage ? (
        <LoadingState rows={6} label="Loading audit trail..." />
      ) : !logsPage || logsPage.content.length === 0 ? (
        <EmptyState
          title="No audit events yet"
          description="Actions across applications, API keys, customers, wallets, invoices, and payments will be recorded here."
        />
      ) : (
        <DataTable
          rows={logsPage.content}
          rowKey={(log) => log.id}
          pagination={{
            page: logsPage.page,
            totalPages: logsPage.totalPages,
            totalElements: logsPage.totalElements,
            onPageChange: (next) => setPage(next),
          }}
          columns={[
            {
              key: 'time',
              header: 'Timestamp',
              render: (log) => <span className="text-xs text-slate-500">{formatDateTime(log.createdAt)}</span>,
            },
            {
              key: 'action',
              header: 'Action',
              render: (log) => <span className="font-mono text-xs font-semibold text-slate-900">{log.action}</span>,
            },
            {
              key: 'actor',
              header: 'Actor',
              render: (log) => (
                <div className="flex items-center gap-1.5">
                  <StatusBadge status={log.actorType} />
                  <span className="font-mono text-xs text-slate-500">{shortId(log.actorId)}</span>
                </div>
              ),
            },
            {
              key: 'resource',
              header: 'Resource',
              render: (log) => (
                <span className="font-mono text-xs text-slate-700">
                  {log.resourceType}:{shortId(log.resourceId)}
                </span>
              ),
            },
            {
              key: 'details',
              header: 'Details',
              render: (log) => (
                <span className="font-mono text-[11px] text-slate-600 max-w-md inline-block truncate">
                  {log.details ? JSON.stringify(log.details) : '—'}
                </span>
              ),
            },
          ]}
        />
      )}
    </div>
  );
}
