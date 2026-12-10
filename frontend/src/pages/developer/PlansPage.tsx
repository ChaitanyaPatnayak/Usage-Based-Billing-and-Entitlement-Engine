import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { useDeveloperAuth } from '../../auth/developerAuth';
import { NoAppSelected } from '../../components/developer/NoAppSelected';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorBanner } from '../../components/ui/ErrorBanner';
import { LoadingState } from '../../components/ui/LoadingState';
import { StatusBadge } from '../../components/ui/StatusBadge';
import { SuccessBanner } from '../../components/ui/SuccessBanner';
import { formatCurrency, formatQuantity } from '../../lib/format';
import type {
  BillableMetricResponse,
  BillingInterval,
  BillingMode,
  PlanResponse,
  PricingModel,
} from '../../types/api';

interface DraftFeature {
  featureCode: string;
  featureName: string;
  enabled: boolean;
}

interface DraftTier {
  upToQuantity: string;
  unitPrice: string;
}

interface DraftMetricPricing {
  metricCode: string;
  pricingModel: PricingModel;
  includedQuantity: string;
  hardLimit: string;
  unitPrice: string;
  tiers: DraftTier[];
}

export function PlansPage() {
  const { api, selectedAppId, selectedApp } = useDeveloperAuth();
  const [plans, setPlans] = useState<PlanResponse[]>([]);
  const [metrics, setMetrics] = useState<BillableMetricResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  const [editingPlan, setEditingPlan] = useState<PlanResponse | null>(null);
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [billingMode, setBillingMode] = useState<BillingMode>('POSTPAID');
  const [billingInterval, setBillingInterval] = useState<BillingInterval>('MONTHLY');
  const [basePrice, setBasePrice] = useState('0.00');
  const [features, setFeatures] = useState<DraftFeature[]>([
    { featureCode: 'basic_ai', featureName: 'Basic AI', enabled: true },
    { featureCode: 'advanced_ai', featureName: 'Advanced AI', enabled: false },
  ]);
  const [metricPricings, setMetricPricings] = useState<DraftMetricPricing[]>([]);

  const loadData = useCallback(async () => {
    if (!api || !selectedAppId) return;
    setLoading(true);
    setError(null);
    try {
      const [pList, mList] = await Promise.all([api.listPlans(selectedAppId), api.listMetrics(selectedAppId)]);
      setPlans(pList);
      setMetrics(mList);
    } catch (err) {
      setError(err);
    } finally {
      setLoading(false);
    }
  }, [api, selectedAppId]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const resetForm = () => {
    setEditingPlan(null);
    setCode('');
    setName('');
    setBillingMode('POSTPAID');
    setBillingInterval('MONTHLY');
    setBasePrice('0.00');
    setFeatures([
      { featureCode: 'basic_ai', featureName: 'Basic AI', enabled: true },
      { featureCode: 'advanced_ai', featureName: 'Advanced AI', enabled: false },
    ]);
    setMetricPricings([]);
  };

  const loadPlanIntoEditor = (plan: PlanResponse) => {
    const v = plan.latestVersion;
    setEditingPlan(plan);
    setCode(plan.code);
    setName(plan.name);
    setBillingMode(plan.billingMode);
    setBillingInterval(plan.billingInterval);
    setBasePrice(v ? String(v.basePrice) : '0.00');
    setFeatures(
      v?.features?.map((f) => ({
        featureCode: f.featureCode,
        featureName: f.featureName,
        enabled: f.enabled,
      })) ?? []
    );
    setMetricPricings(
      v?.metricPricings?.map((mp) => ({
        metricCode: mp.metricCode,
        pricingModel: mp.pricingModel,
        includedQuantity: String(mp.includedQuantity ?? 0),
        hardLimit: mp.hardLimit != null ? String(mp.hardLimit) : '',
        unitPrice: String(mp.unitPrice ?? 0),
        tiers:
          mp.tiers?.map((t) => ({
            upToQuantity: t.upToQuantity != null ? String(t.upToQuantity) : '',
            unitPrice: String(t.unitPrice),
          })) ?? [],
      })) ?? []
    );
    window.scrollTo({ top: 0, behavior: 'smooth' });
  };

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (!api || !selectedAppId) return;
    setSaving(true);
    setError(null);
    setSuccess(null);

    const payloadFeatures = features
      .filter((f) => f.featureCode.trim() && f.featureName.trim())
      .map((f) => ({
        featureCode: f.featureCode.trim().toLowerCase(),
        featureName: f.featureName.trim(),
        enabled: f.enabled,
      }));

    const payloadPricings = metricPricings
      .filter((mp) => mp.metricCode.trim())
      .map((mp) => ({
        metricCode: mp.metricCode.trim(),
        pricingModel: mp.pricingModel,
        includedQuantity: Number(mp.includedQuantity || 0),
        hardLimit: mp.hardLimit.trim() === '' ? null : Number(mp.hardLimit),
        unitPrice: Number(mp.unitPrice || 0),
        tiers:
          mp.pricingModel === 'GRADUATED'
            ? mp.tiers.map((t) => ({
                upToQuantity: t.upToQuantity.trim() === '' ? null : Number(t.upToQuantity),
                unitPrice: Number(t.unitPrice || 0),
              }))
            : [],
      }));

    try {
      if (editingPlan) {
        const updated = await api.updatePlan(selectedAppId, editingPlan.id, {
          basePrice: Number(basePrice),
          features: payloadFeatures,
          metricPricings: payloadPricings,
        });
        setSuccess(
          `Published version v${updated.latestVersion?.versionNumber} for "${updated.name}". Historical finalized invoices remain unchanged.`
        );
      } else {
        const created = await api.createPlan(selectedAppId, {
          code: code.trim().toLowerCase(),
          name: name.trim(),
          billingMode,
          billingInterval,
          basePrice: Number(basePrice),
          features: payloadFeatures,
          metricPricings: payloadPricings,
        });
        setSuccess(`Created pricing plan "${created.name}" (${created.code}) v1.`);
      }
      resetForm();
      await loadData();
    } catch (err) {
      setError(err);
    } finally {
      setSaving(false);
    }
  };

  const addMetricRule = () => {
    const defaultCode = metrics[0]?.code ?? '';
    setMetricPricings((prev) => [
      ...prev,
      {
        metricCode: defaultCode,
        pricingModel: 'PER_UNIT',
        includedQuantity: '0',
        hardLimit: '',
        unitPrice: '2.00',
        tiers: [
          { upToQuantity: '100', unitPrice: '2.00' },
          { upToQuantity: '', unitPrice: '1.50' },
        ],
      },
    ]);
  };

  if (!selectedAppId) return <NoAppSelected />;

  const currency = selectedApp?.currency ?? 'INR';

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-bold text-slate-900">Pricing Plans &amp; Entitlements</h1>
        <p className="text-sm text-slate-500">
          Configure recurring fees, feature gates, hard quotas, overages, and graduated tiers. Updating a plan creates a new immutable version snapshot.
        </p>
      </div>

      <ErrorBanner error={error} onRetry={() => void loadData()} />
      <SuccessBanner message={success} onDismiss={() => setSuccess(null)} />

      <form onSubmit={handleSubmit} className="bg-white border border-slate-200 rounded-xl p-6 space-y-5">
        <div className="flex items-center justify-between">
          <h2 className="text-base font-semibold text-slate-900">
            {editingPlan
              ? `Publish New Version for "${editingPlan.name}" (${editingPlan.code})`
              : 'Create Pricing Plan'}
          </h2>
          {editingPlan && (
            <button type="button" onClick={resetForm} className="text-xs font-medium text-indigo-600 hover:underline">
              Cancel Edit &amp; Create New Plan
            </button>
          )}
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-5 gap-4">
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">Plan Code</label>
            <input
              type="text"
              required
              disabled={Boolean(editingPlan)}
              pattern="^[a-z0-9_-]+$"
              value={code}
              onChange={(e) => setCode(e.target.value)}
              placeholder="pro-monthly"
              className="w-full px-3 py-2 rounded-lg border border-slate-300 font-mono text-sm disabled:bg-slate-100"
            />
          </div>
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">Plan Name</label>
            <input
              type="text"
              required
              disabled={Boolean(editingPlan)}
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder="Pro Plan"
              className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm disabled:bg-slate-100"
            />
          </div>
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">Billing Mode</label>
            <select
              disabled={Boolean(editingPlan)}
              value={billingMode}
              onChange={(e) => setBillingMode(e.target.value as BillingMode)}
              className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm disabled:bg-slate-100"
            >
              <option value="POSTPAID">POSTPAID</option>
              <option value="PREPAID">PREPAID</option>
            </select>
          </div>
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">Interval</label>
            <select
              disabled={Boolean(editingPlan)}
              value={billingInterval}
              onChange={(e) => setBillingInterval(e.target.value as BillingInterval)}
              className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm disabled:bg-slate-100"
            >
              <option value="MONTHLY">MONTHLY</option>
              <option value="YEARLY">YEARLY</option>
            </select>
          </div>
          <div>
            <label className="block text-xs font-medium text-slate-700 mb-1">Base Price ({currency})</label>
            <input
              type="number"
              step="0.01"
              min="0"
              required
              value={basePrice}
              onChange={(e) => setBasePrice(e.target.value)}
              className="w-full px-3 py-2 rounded-lg border border-slate-300 text-sm"
            />
          </div>
        </div>

        {/* Feature Entitlements Builder */}
        <div className="space-y-2 border-t border-slate-100 pt-4">
          <div className="flex items-center justify-between">
            <h3 className="text-xs font-semibold uppercase tracking-wider text-slate-500">Feature Entitlements</h3>
            <button
              type="button"
              onClick={() =>
                setFeatures((prev) => [...prev, { featureCode: '', featureName: '', enabled: true }])
              }
              className="text-xs font-medium text-indigo-600 hover:underline"
            >
              + Add Feature
            </button>
          </div>
          <div className="space-y-2">
            {features.map((f, idx) => (
              <div key={idx} className="grid grid-cols-1 sm:grid-cols-12 gap-2 items-center">
                <input
                  type="text"
                  placeholder="feature_code"
                  value={f.featureCode}
                  onChange={(e) =>
                    setFeatures((prev) =>
                      prev.map((item, i) => (i === idx ? { ...item, featureCode: e.target.value } : item))
                    )
                  }
                  className="sm:col-span-4 px-2.5 py-1.5 rounded-lg border border-slate-300 font-mono text-xs"
                />
                <input
                  type="text"
                  placeholder="Feature Name"
                  value={f.featureName}
                  onChange={(e) =>
                    setFeatures((prev) =>
                      prev.map((item, i) => (i === idx ? { ...item, featureName: e.target.value } : item))
                    )
                  }
                  className="sm:col-span-4 px-2.5 py-1.5 rounded-lg border border-slate-300 text-xs"
                />
                <label className="sm:col-span-2 flex items-center gap-2 text-xs text-slate-700">
                  <input
                    type="checkbox"
                    checked={f.enabled}
                    onChange={(e) =>
                      setFeatures((prev) =>
                        prev.map((item, i) => (i === idx ? { ...item, enabled: e.target.checked } : item))
                      )
                    }
                  />
                  Allowed
                </label>
                <button
                  type="button"
                  onClick={() => setFeatures((prev) => prev.filter((_, i) => i !== idx))}
                  className="sm:col-span-2 text-xs text-rose-600 hover:underline text-left sm:text-right"
                >
                  Remove
                </button>
              </div>
            ))}
          </div>
        </div>

        {/* Metric Pricing Rules Builder */}
        <div className="space-y-3 border-t border-slate-100 pt-4">
          <div className="flex items-center justify-between">
            <h3 className="text-xs font-semibold uppercase tracking-wider text-slate-500">
              Metered Pricing &amp; Quotas
            </h3>
            <button
              type="button"
              disabled={metrics.length === 0}
              onClick={addMetricRule}
              className="text-xs font-medium text-indigo-600 hover:underline disabled:text-slate-400"
            >
              + Add Metric Rule
            </button>
          </div>
          {metrics.length === 0 && (
            <p className="text-xs text-amber-700">Define a Billable Metric first to attach metered pricing rules.</p>
          )}
          <div className="space-y-3">
            {metricPricings.map((mp, idx) => (
              <div key={idx} className="bg-slate-50 border border-slate-200 rounded-lg p-4 space-y-3">
                <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-5 gap-3 items-end">
                  <div>
                    <label className="block text-[11px] font-medium text-slate-600 mb-1">Metric</label>
                    <select
                      value={mp.metricCode}
                      onChange={(e) =>
                        setMetricPricings((prev) =>
                          prev.map((item, i) => (i === idx ? { ...item, metricCode: e.target.value } : item))
                        )
                      }
                      className="w-full px-2.5 py-1.5 rounded border border-slate-300 bg-white font-mono text-xs"
                    >
                      {metrics.map((m) => (
                        <option key={m.id} value={m.code}>
                          {m.code}
                        </option>
                      ))}
                    </select>
                  </div>
                  <div>
                    <label className="block text-[11px] font-medium text-slate-600 mb-1">Pricing Model</label>
                    <select
                      value={mp.pricingModel}
                      onChange={(e) =>
                        setMetricPricings((prev) =>
                          prev.map((item, i) =>
                            i === idx ? { ...item, pricingModel: e.target.value as PricingModel } : item
                          )
                        )
                      }
                      className="w-full px-2.5 py-1.5 rounded border border-slate-300 bg-white text-xs"
                    >
                      <option value="PER_UNIT">PER_UNIT</option>
                      <option value="INCLUDED_WITH_OVERAGE">INCLUDED_WITH_OVERAGE</option>
                      <option value="GRADUATED">GRADUATED</option>
                    </select>
                  </div>
                  {mp.pricingModel === 'INCLUDED_WITH_OVERAGE' && (
                    <div>
                      <label className="block text-[11px] font-medium text-slate-600 mb-1">Included Qty</label>
                      <input
                        type="number"
                        step="0.0001"
                        min="0"
                        value={mp.includedQuantity}
                        onChange={(e) =>
                          setMetricPricings((prev) =>
                            prev.map((item, i) => (i === idx ? { ...item, includedQuantity: e.target.value } : item))
                          )
                        }
                        className="w-full px-2.5 py-1.5 rounded border border-slate-300 bg-white text-xs"
                      />
                    </div>
                  )}
                  {mp.pricingModel !== 'GRADUATED' && (
                    <div>
                      <label className="block text-[11px] font-medium text-slate-600 mb-1">
                        {mp.pricingModel === 'INCLUDED_WITH_OVERAGE' ? 'Overage Rate' : 'Unit Price'}
                      </label>
                      <input
                        type="number"
                        step="0.0001"
                        min="0"
                        value={mp.unitPrice}
                        onChange={(e) =>
                          setMetricPricings((prev) =>
                            prev.map((item, i) => (i === idx ? { ...item, unitPrice: e.target.value } : item))
                          )
                        }
                        className="w-full px-2.5 py-1.5 rounded border border-slate-300 bg-white text-xs"
                      />
                    </div>
                  )}
                  <div>
                    <label className="block text-[11px] font-medium text-slate-600 mb-1">
                      Hard Quota Limit (blank = unlimited)
                    </label>
                    <input
                      type="number"
                      step="0.0001"
                      min="0"
                      value={mp.hardLimit}
                      onChange={(e) =>
                        setMetricPricings((prev) =>
                          prev.map((item, i) => (i === idx ? { ...item, hardLimit: e.target.value } : item))
                        )
                      }
                      className="w-full px-2.5 py-1.5 rounded border border-slate-300 bg-white text-xs"
                    />
                  </div>
                </div>

                {mp.pricingModel === 'GRADUATED' && (
                  <div className="pl-3 border-l-2 border-indigo-200 space-y-2">
                    <div className="flex items-center justify-between">
                      <span className="text-[11px] font-medium text-slate-600">
                        Graduated Tiers (cumulative upper bounds; leave final Up To blank for ∞)
                      </span>
                      <button
                        type="button"
                        onClick={() =>
                          setMetricPricings((prev) =>
                            prev.map((item, i) =>
                              i === idx
                                ? { ...item, tiers: [...item.tiers, { upToQuantity: '', unitPrice: '1.00' }] }
                                : item
                            )
                          )
                        }
                        className="text-xs text-indigo-600 hover:underline"
                      >
                        + Add Tier
                      </button>
                    </div>
                    {mp.tiers.map((tier, tIdx) => (
                      <div key={tIdx} className="flex items-center gap-2">
                        <input
                          type="number"
                          step="0.0001"
                          placeholder="Up to qty (blank = ∞)"
                          value={tier.upToQuantity}
                          onChange={(e) =>
                            setMetricPricings((prev) =>
                              prev.map((item, i) =>
                                i === idx
                                  ? {
                                      ...item,
                                      tiers: item.tiers.map((t, ti) =>
                                        ti === tIdx ? { ...t, upToQuantity: e.target.value } : t
                                      ),
                                    }
                                  : item
                              )
                            )
                          }
                          className="w-40 px-2.5 py-1 rounded border border-slate-300 bg-white text-xs"
                        />
                        <input
                          type="number"
                          step="0.0001"
                          placeholder="Unit price"
                          value={tier.unitPrice}
                          onChange={(e) =>
                            setMetricPricings((prev) =>
                              prev.map((item, i) =>
                                i === idx
                                  ? {
                                      ...item,
                                      tiers: item.tiers.map((t, ti) =>
                                        ti === tIdx ? { ...t, unitPrice: e.target.value } : t
                                      ),
                                    }
                                  : item
                              )
                            )
                          }
                          className="w-32 px-2.5 py-1 rounded border border-slate-300 bg-white text-xs"
                        />
                        {mp.tiers.length > 1 && (
                          <button
                            type="button"
                            onClick={() =>
                              setMetricPricings((prev) =>
                                prev.map((item, i) =>
                                  i === idx ? { ...item, tiers: item.tiers.filter((_, ti) => ti !== tIdx) } : item
                                )
                              )
                            }
                            className="text-xs text-rose-600 hover:underline"
                          >
                            Remove
                          </button>
                        )}
                      </div>
                    ))}
                  </div>
                )}

                <div className="flex justify-end">
                  <button
                    type="button"
                    onClick={() => setMetricPricings((prev) => prev.filter((_, i) => i !== idx))}
                    className="text-xs text-rose-600 hover:underline"
                  >
                    Remove Metric Rule
                  </button>
                </div>
              </div>
            ))}
          </div>
        </div>

        <button
          type="submit"
          disabled={saving}
          className="px-4 py-2 rounded-lg bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-700 disabled:opacity-50"
        >
          {saving ? 'Saving...' : editingPlan ? 'Publish New Plan Version' : 'Create Pricing Plan'}
        </button>
      </form>

      {loading ? (
        <LoadingState rows={3} label="Loading plans..." />
      ) : plans.length === 0 ? (
        <EmptyState
          title="No pricing plans configured"
          description="Create plans above (e.g. Free, Pro, Prepaid) with features and metered pricing."
        />
      ) : (
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-5">
          {plans.map((p) => {
            const v = p.latestVersion;
            return (
              <div key={p.id} className="bg-white border border-slate-200 rounded-xl p-5 space-y-4">
                <div className="flex items-start justify-between gap-2">
                  <div>
                    <div className="flex items-center gap-2">
                      <h3 className="text-base font-semibold text-slate-900">{p.name}</h3>
                      <StatusBadge status={p.billingMode} />
                      {v && (
                        <span className="text-xs font-mono px-2 py-0.5 rounded bg-slate-100 text-slate-700">
                          v{v.versionNumber}
                        </span>
                      )}
                    </div>
                    <div className="text-xs font-mono text-slate-500 mt-0.5">
                      {p.code} · {p.billingInterval}
                    </div>
                  </div>
                  <div className="text-right">
                    <div className="text-lg font-semibold text-slate-900">
                      {formatCurrency(v?.basePrice ?? 0, currency)}
                    </div>
                    <div className="text-[11px] text-slate-500">per {p.billingInterval.toLowerCase()}</div>
                  </div>
                </div>

                {v && v.features.length > 0 && (
                  <div className="flex flex-wrap gap-1.5">
                    {v.features.map((f) => (
                      <StatusBadge
                        key={f.id}
                        status={f.enabled ? 'ALLOWED' : 'RESTRICTED'}
                        label={`${f.featureName} (${f.featureCode})`}
                      />
                    ))}
                  </div>
                )}

                {v && v.metricPricings.length > 0 && (
                  <div className="border-t border-slate-100 pt-3 space-y-1.5 text-xs text-slate-600">
                    {v.metricPricings.map((mp) => (
                      <div key={mp.id} className="flex flex-wrap items-center justify-between gap-2">
                        <span className="font-mono font-medium text-slate-800">
                          {mp.metricCode} ({mp.pricingModel})
                        </span>
                        <span>
                          {mp.pricingModel === 'GRADUATED'
                            ? `${mp.tiers.length} tiers`
                            : mp.pricingModel === 'INCLUDED_WITH_OVERAGE'
                            ? `${formatQuantity(mp.includedQuantity)} incl · ${formatCurrency(mp.unitPrice, currency)} overage`
                            : `${formatCurrency(mp.unitPrice, currency)} / unit`}
                          {mp.hardLimit != null ? ` · Hard cap: ${formatQuantity(mp.hardLimit)}` : ''}
                        </span>
                      </div>
                    ))}
                  </div>
                )}

                <div className="pt-1 flex justify-end">
                  <button
                    type="button"
                    onClick={() => loadPlanIntoEditor(p)}
                    className="px-3 py-1.5 rounded-lg border border-slate-300 text-xs font-medium text-slate-700 hover:bg-slate-50"
                  >
                    Edit / Publish New Version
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
