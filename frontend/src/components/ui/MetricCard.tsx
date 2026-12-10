import type { ReactNode } from 'react';

export function MetricCard({
  label,
  value,
  subtext,
  accent = 'indigo',
  icon,
}: {
  label: string;
  value: string;
  subtext?: string;
  accent?: 'indigo' | 'emerald' | 'amber' | 'slate';
  icon?: ReactNode;
}) {
  const accentClasses: Record<string, string> = {
    indigo: 'text-indigo-600 bg-indigo-50',
    emerald: 'text-emerald-600 bg-emerald-50',
    amber: 'text-amber-600 bg-amber-50',
    slate: 'text-slate-600 bg-slate-100',
  };

  return (
    <div className="bg-white border border-slate-200 rounded-xl p-5 shadow-xs flex flex-col justify-between gap-3">
      <div className="flex items-center justify-between">
        <span className="text-xs font-medium uppercase tracking-wider text-slate-500">{label}</span>
        {icon && <div className={`p-2 rounded-lg ${accentClasses[accent]}`}>{icon}</div>}
      </div>
      <div>
        <div className="text-2xl font-semibold text-slate-900 tracking-tight">{value}</div>
        {subtext && <p className="text-xs text-slate-500 mt-1">{subtext}</p>}
      </div>
    </div>
  );
}
