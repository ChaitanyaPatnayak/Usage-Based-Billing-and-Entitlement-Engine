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
import type { ApiKeySummaryResponse, CreatedApiKeyResponse } from '../../types/api';

export function ApiKeysPage() {
  const { api, selectedAppId, selectedApp } = useDeveloperAuth();
  const [keys, setKeys] = useState<ApiKeySummaryResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [success, setSuccess] = useState<string | null>(null);

  const [keyName, setKeyName] = useState('');
  const [scopes, setScopes] = useState('sdk:all');
  const [creating, setCreating] = useState(false);
  const [revealedKey, setRevealedKey] = useState<CreatedApiKeyResponse | null>(null);

  const [revokeTarget, setRevokeTarget] = useState<ApiKeySummaryResponse | null>(null);
  const [revoking, setRevoking] = useState(false);

  const loadKeys = useCallback(async () => {
    if (!api || !selectedAppId) return;
    setLoading(true);
    setError(null);
    try {
      const res = await api.listApiKeys(selectedAppId);
      setKeys(res);
    } catch (err) {
      setError(err);
    } finally {
      setLoading(false);
    }
  }, [api, selectedAppId]);

  useEffect(() => {
    setRevealedKey(null);
    void loadKeys();
  }, [loadKeys]);

  const handleCreate = async (e: FormEvent) => {
    e.preventDefault();
    if (!api || !selectedAppId) return;
    setCreating(true);
    setError(null);
    setSuccess(null);
    try {
      const created = await api.createApiKey(selectedAppId, {
        name: keyName.trim(),
        scopes: scopes.trim() || undefined,
      });
      setRevealedKey(created);
      setKeyName('');
      await loadKeys();
    } catch (err) {
      setError(err);
    } finally {
      setCreating(false);
    }
  };

  const handleRevoke = async () => {
    if (!api || !selectedAppId || !revokeTarget) return;
    setRevoking(true);
    setError(null);
    try {
      await api.revokeApiKey(selectedAppId, revokeTarget.id);
      setSuccess(`Revoked API key "${revokeTarget.name}" (${revokeTarget.keyPrefix}...).`);
      setRevokeTarget(null);
      await loadKeys();
    } catch (err) {
      setError(err);
    } finally {
      setRevoking(false);
    }
  };

  const copyRawKey = async () => {
    if (!revealedKey?.rawKey) return;
    try {
      await navigator.clipboard.writeText(revealedKey.rawKey);
      setSuccess('Copied raw API key to clipboard. Store it in server environment variables only.');
    } catch {
      setSuccess('Copy failed — please select and copy the key manually.');
    }
  };

  if (!selectedAppId) return <NoAppSelected />;

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-bold text-slate-900">API Credentials</h1>
        <p className="text-sm text-slate-500">
          Issue and revoke server-side <code className="font-mono text-xs">X-API-Key</code> credentials for{' '}
          <span className="font-medium text-slate-700">{selectedApp?.name}</span>.
        </p>
      </div>

      <ErrorBanner error={error} onRetry={() => void loadKeys()} />
      <SuccessBanner message={success} onDismiss={() => setSuccess(null)} />

      {revealedKey && (
        <div className="bg-amber-50 border border-amber-300 rounded-xl p-5 space-y-3">
          <div className="flex items-start justify-between gap-4">
            <div>
              <h3 className="text-sm font-semibold text-amber-950">
                Save your API key now — it will never be displayed again
              </h3>
              <p className="text-xs text-amber-800 mt-0.5">
                Use this exclusively inside server-side SDK configuration (e.g. <code className="font-mono">AICONNECT_API_KEY</code>), never in browser code.
              </p>
            </div>
            <button
              type="button"
              onClick={() => setRevealedKey(null)}
              className="text-xs text-amber-800 hover:underline shrink-0"
            >
              Hide
            </button>
          </div>
          <div className="flex flex-col sm:flex-row sm:items-center gap-2">
            <code className="flex-1 bg-white border border-amber-300 rounded-lg px-3 py-2 font-mono text-xs text-slate-900 break-all">
              {revealedKey.rawKey}
            </code>
            <button
              type="button"
              onClick={() => void copyRawKey()}
              className="px-3.5 py-2 rounded-lg bg-amber-900 text-white text-xs font-medium hover:bg-amber-950 shrink-0"
            >
              Copy Key
            </button>
          </div>
        </div>
      )}

      <form onSubmit={handleCreate} className="bg-white border border-slate-200 rounded-xl p-6 space-y-4">
        <h2 className="text-base font-semibold text-slate-900">Generate API Key</h2>
        <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">Key Name</label>
            <input
              type="text"
              required
              value={keyName}
              onChange={(e) => setKeyName(e.target.value)}
              placeholder="aiconnect-server-prod"
              className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500"
            />
          </div>
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">Scopes</label>
            <input
              type="text"
              value={scopes}
              onChange={(e) => setScopes(e.target.value)}
              placeholder="sdk:all"
              className="w-full px-3 py-2 rounded-lg border border-slate-300 font-mono text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500"
            />
          </div>
        </div>
        <button
          type="submit"
          disabled={creating}
          className="px-4 py-2 rounded-lg bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-700 disabled:opacity-50"
        >
          {creating ? 'Generating...' : 'Generate API Key'}
        </button>
      </form>

      {loading ? (
        <LoadingState rows={4} label="Loading API keys..." />
      ) : keys.length === 0 ? (
        <EmptyState
          title="No API keys generated"
          description="Generate an API key above to authenticate external server-side applications with the SDK."
        />
      ) : (
        <DataTable
          rows={keys}
          rowKey={(k) => k.id}
          columns={[
            { key: 'name', header: 'Name', render: (k) => <span className="font-medium text-slate-900">{k.name}</span> },
            {
              key: 'prefix',
              header: 'Key Prefix',
              render: (k) => <span className="font-mono text-xs text-slate-600">{k.keyPrefix}...</span>,
            },
            {
              key: 'scopes',
              header: 'Scopes',
              render: (k) => <span className="font-mono text-xs">{k.scopes || '—'}</span>,
            },
            {
              key: 'status',
              header: 'Status',
              render: (k) => <StatusBadge status={k.revokedAt ? 'REVOKED' : 'ACTIVE'} />,
            },
            {
              key: 'lastUsed',
              header: 'Last Used',
              render: (k) => <span className="text-xs text-slate-500">{formatDateTime(k.lastUsedAt)}</span>,
            },
            {
              key: 'created',
              header: 'Created',
              render: (k) => <span className="text-xs text-slate-500">{formatDateTime(k.createdAt)}</span>,
            },
            {
              key: 'actions',
              header: 'Actions',
              align: 'right',
              render: (k) =>
                k.revokedAt ? (
                  <span className="text-xs text-slate-400">Revoked</span>
                ) : (
                  <button
                    type="button"
                    onClick={() => setRevokeTarget(k)}
                    className="text-xs font-medium text-rose-600 hover:underline"
                  >
                    Revoke
                  </button>
                ),
            },
          ]}
        />
      )}

      <ConfirmDialog
        open={Boolean(revokeTarget)}
        title="Revoke API Key"
        message={`Are you sure you want to revoke "${revokeTarget?.name}" (${revokeTarget?.keyPrefix}...)? Any server application using this key will immediately fail authentication.`}
        confirmLabel="Revoke Key"
        destructive
        busy={revoking}
        onConfirm={() => void handleRevoke()}
        onCancel={() => setRevokeTarget(null)}
      />
    </div>
  );
}
