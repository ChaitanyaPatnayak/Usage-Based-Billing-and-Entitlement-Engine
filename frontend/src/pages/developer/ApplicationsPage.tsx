import { useState, type FormEvent } from 'react';
import { useDeveloperAuth } from '../../auth/developerAuth';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorBanner } from '../../components/ui/ErrorBanner';
import { LoadingState } from '../../components/ui/LoadingState';
import { StatusBadge } from '../../components/ui/StatusBadge';
import { SuccessBanner } from '../../components/ui/SuccessBanner';
import { formatDateTime } from '../../lib/format';
import type { ApplicationResponse } from '../../types/api';

export function ApplicationsPage() {
  const { api, apps, appsLoading, selectedAppId, setSelectedAppId, refreshApps } = useDeveloperAuth();

  const [name, setName] = useState('');
  const [slug, setSlug] = useState('');
  const [currency, setCurrency] = useState('INR');
  const [lateEventPolicy, setLateEventPolicy] = useState<'ROLL_TO_CURRENT_PERIOD' | 'REJECT_AFTER_FINALIZATION'>(
    'ROLL_TO_CURRENT_PERIOD'
  );
  const [lateEventMaxDays, setLateEventMaxDays] = useState(30);

  const [editing, setEditing] = useState<ApplicationResponse | null>(null);
  const [editName, setEditName] = useState('');
  const [editPolicy, setEditPolicy] = useState<'ROLL_TO_CURRENT_PERIOD' | 'REJECT_AFTER_FINALIZATION'>(
    'ROLL_TO_CURRENT_PERIOD'
  );
  const [editMaxDays, setEditMaxDays] = useState(30);

  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [success, setSuccess] = useState<string | null>(null);

  const handleCreate = async (e: FormEvent) => {
    e.preventDefault();
    if (!api) return;
    setBusy(true);
    setError(null);
    setSuccess(null);
    try {
      const created = await api.createApp({
        name: name.trim(),
        slug: slug.trim().toLowerCase(),
        currency: currency.trim().toUpperCase(),
        lateEventPolicy,
        lateEventMaxDays,
      });
      setName('');
      setSlug('');
      await refreshApps();
      setSelectedAppId(created.id);
      setSuccess(`Created application "${created.name}" (${created.slug}) and switched active context.`);
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  const openEdit = (app: ApplicationResponse) => {
    setEditing(app);
    setEditName(app.name);
    setEditPolicy(app.lateEventPolicy);
    setEditMaxDays(app.lateEventMaxDays);
    setError(null);
  };

  const handleUpdate = async (e: FormEvent) => {
    e.preventDefault();
    if (!api || !editing) return;
    setBusy(true);
    setError(null);
    setSuccess(null);
    try {
      const updated = await api.updateApp(editing.id, {
        name: editName.trim(),
        lateEventPolicy: editPolicy,
        lateEventMaxDays: editMaxDays,
      });
      setEditing(null);
      await refreshApps();
      setSuccess(`Updated settings for "${updated.name}".`);
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-bold text-slate-900">Applications</h1>
        <p className="text-sm text-slate-500">
          Register software applications and configure tenant isolation and late-event billing policies.
        </p>
      </div>

      <ErrorBanner error={error} />
      <SuccessBanner message={success} onDismiss={() => setSuccess(null)} />

      <form onSubmit={handleCreate} className="bg-white border border-slate-200 rounded-xl p-6 space-y-4">
        <h2 className="text-base font-semibold text-slate-900">Register New Application</h2>
        <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">Application Name</label>
            <input
              type="text"
              required
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder="AIConnect"
              className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500"
            />
          </div>
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">Slug (lowercase, hyphens)</label>
            <input
              type="text"
              required
              pattern="^[a-z0-9-]+$"
              value={slug}
              onChange={(e) => setSlug(e.target.value)}
              placeholder="aiconnect"
              className="w-full px-3 py-2 rounded-lg border border-slate-300 font-mono text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500"
            />
          </div>
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">Currency</label>
            <input
              type="text"
              required
              maxLength={3}
              value={currency}
              onChange={(e) => setCurrency(e.target.value.toUpperCase())}
              className="w-full px-3 py-2 rounded-lg border border-slate-300 font-mono text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500"
            />
          </div>
          <div className="md:col-span-2">
            <label className="block text-xs font-medium text-slate-700 mb-1">Late-Event Policy</label>
            <select
              value={lateEventPolicy}
              onChange={(e) =>
                setLateEventPolicy(e.target.value as 'ROLL_TO_CURRENT_PERIOD' | 'REJECT_AFTER_FINALIZATION')
              }
              className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500"
            >
              <option value="ROLL_TO_CURRENT_PERIOD">ROLL_TO_CURRENT_PERIOD (Attribute to active open period)</option>
              <option value="REJECT_AFTER_FINALIZATION">REJECT_AFTER_FINALIZATION (Reject events for finalized periods)</option>
            </select>
          </div>
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">Late Event Max Days (0–365)</label>
            <input
              type="number"
              min={0}
              max={365}
              value={lateEventMaxDays}
              onChange={(e) => setLateEventMaxDays(Number(e.target.value))}
              className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500"
            />
          </div>
        </div>
        <button
          type="submit"
          disabled={busy}
          className="px-4 py-2 rounded-lg bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-700 disabled:opacity-50"
        >
          {busy ? 'Creating...' : 'Create Application'}
        </button>
      </form>

      {editing && (
        <form onSubmit={handleUpdate} className="bg-indigo-50/70 border border-indigo-200 rounded-xl p-6 space-y-4">
          <div className="flex items-center justify-between">
            <h3 className="text-sm font-semibold text-indigo-950">
              Edit Configuration: <span className="font-mono">{editing.slug}</span>
            </h3>
            <button type="button" onClick={() => setEditing(null)} className="text-xs text-slate-600 hover:underline">
              Cancel
            </button>
          </div>
          <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
            <div>
              <label className="block text-xs font-medium text-slate-700 mb-1">Name</label>
              <input
                type="text"
                required
                value={editName}
                onChange={(e) => setEditName(e.target.value)}
                className="w-full px-3 py-2 rounded-lg border border-slate-300 bg-white text-sm"
              />
            </div>
            <div>
              <label className="block text-xs font-medium text-slate-700 mb-1">Late-Event Policy</label>
              <select
                value={editPolicy}
                onChange={(e) =>
                  setEditPolicy(e.target.value as 'ROLL_TO_CURRENT_PERIOD' | 'REJECT_AFTER_FINALIZATION')
                }
                className="w-full px-3 py-2 rounded-lg border border-slate-300 bg-white text-sm"
              >
                <option value="ROLL_TO_CURRENT_PERIOD">ROLL_TO_CURRENT_PERIOD</option>
                <option value="REJECT_AFTER_FINALIZATION">REJECT_AFTER_FINALIZATION</option>
              </select>
            </div>
            <div>
              <label className="block text-xs font-medium text-slate-700 mb-1">Max Late Days</label>
              <input
                type="number"
                min={0}
                max={365}
                value={editMaxDays}
                onChange={(e) => setEditMaxDays(Number(e.target.value))}
                className="w-full px-3 py-2 rounded-lg border border-slate-300 bg-white text-sm"
              />
            </div>
          </div>
          <button
            type="submit"
            disabled={busy}
            className="px-4 py-2 rounded-lg bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-700 disabled:opacity-50"
          >
            Save Settings
          </button>
        </form>
      )}

      {appsLoading ? (
        <LoadingState rows={3} label="Loading applications..." />
      ) : apps.length === 0 ? (
        <EmptyState
          title="No applications registered"
          description="Register your first application above to obtain API credentials and configure billing."
        />
      ) : (
        <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
          {apps.map((app) => {
            const isActive = app.id === selectedAppId;
            return (
              <div
                key={app.id}
                className={`bg-white border rounded-xl p-5 space-y-3 ${
                  isActive ? 'border-indigo-500 ring-1 ring-indigo-500' : 'border-slate-200'
                }`}
              >
                <div className="flex items-start justify-between gap-2">
                  <div>
                    <div className="flex items-center gap-2">
                      <h3 className="text-base font-semibold text-slate-900">{app.name}</h3>
                      {isActive && <StatusBadge status="ACTIVE" label="Selected" />}
                    </div>
                    <p className="text-xs font-mono text-slate-500 mt-0.5">{app.slug}</p>
                  </div>
                  <StatusBadge status={app.status} />
                </div>

                <div className="text-xs text-slate-600 space-y-1">
                  <div>
                    Currency: <span className="font-mono font-medium">{app.currency}</span> · Late Policy:{' '}
                    <span className="font-mono">{app.lateEventPolicy}</span> ({app.lateEventMaxDays}d)
                  </div>
                  <div>Created: {formatDateTime(app.createdAt)}</div>
                </div>

                <div className="flex items-center gap-2 pt-1">
                  {!isActive && (
                    <button
                      type="button"
                      onClick={() => setSelectedAppId(app.id)}
                      className="px-3 py-1.5 rounded-lg bg-indigo-50 text-indigo-700 text-xs font-medium hover:bg-indigo-100"
                    >
                      Switch Active
                    </button>
                  )}
                  <button
                    type="button"
                    onClick={() => openEdit(app)}
                    className="px-3 py-1.5 rounded-lg border border-slate-300 text-slate-700 text-xs font-medium hover:bg-slate-50"
                  >
                    Configure
                  </button>
                </div>
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
}
