const STYLES: Record<string, string> = {
  ACTIVE: 'bg-emerald-50 text-emerald-700 border-emerald-200',
  SUCCEEDED: 'bg-emerald-50 text-emerald-700 border-emerald-200',
  PAID: 'bg-emerald-50 text-emerald-700 border-emerald-200',
  PROCESSED: 'bg-emerald-50 text-emerald-700 border-emerald-200',
  ALLOWED: 'bg-emerald-50 text-emerald-700 border-emerald-200',
  FINALIZED: 'bg-indigo-50 text-indigo-700 border-indigo-200',
  POSTPAID: 'bg-indigo-50 text-indigo-700 border-indigo-200',
  PREPAID: 'bg-teal-50 text-teal-700 border-teal-200',
  CREDIT: 'bg-emerald-50 text-emerald-700 border-emerald-200',
  DEBIT: 'bg-amber-50 text-amber-800 border-amber-200',
  PENDING: 'bg-amber-50 text-amber-800 border-amber-200',
  ATTEMPTED: 'bg-amber-50 text-amber-800 border-amber-200',
  INITIATING: 'bg-amber-50 text-amber-800 border-amber-200',
  UNPAID: 'bg-amber-50 text-amber-800 border-amber-200',
  DRAFT: 'bg-slate-100 text-slate-700 border-slate-200',
  NOT_REQUIRED: 'bg-slate-100 text-slate-600 border-slate-200',
  CANCELLED: 'bg-slate-100 text-slate-600 border-slate-200',
  EXPIRED: 'bg-slate-100 text-slate-600 border-slate-200',
  VOID: 'bg-slate-100 text-slate-500 border-slate-200',
  FAILED: 'bg-rose-50 text-rose-700 border-rose-200',
  FAILED_INIT: 'bg-rose-50 text-rose-700 border-rose-200',
  RESTRICTED: 'bg-rose-50 text-rose-700 border-rose-200',
  REVOKED: 'bg-rose-50 text-rose-700 border-rose-200',
  REFUND_PENDING: 'bg-orange-50 text-orange-700 border-orange-200',
  REFUNDED: 'bg-purple-50 text-purple-700 border-purple-200',
};

export function StatusBadge({ status, label }: { status: string; label?: string }) {
  const key = status.toUpperCase();
  const classes = STYLES[key] ?? 'bg-slate-100 text-slate-700 border-slate-200';
  return (
    <span className={`inline-flex items-center px-2 py-0.5 rounded-full text-xs font-medium border ${classes}`}>
      {label ?? status}
    </span>
  );
}
