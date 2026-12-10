export function LoadingState({ rows = 4, label = 'Loading...' }: { rows?: number; label?: string }) {
  return (
    <div className="bg-white border border-slate-200 rounded-xl p-6 space-y-4" aria-busy="true">
      <div className="flex items-center justify-between">
        <div className="h-4 w-40 bg-slate-200 rounded animate-pulse" />
        <span className="text-xs text-slate-400">{label}</span>
      </div>
      <div className="space-y-3">
        {Array.from({ length: rows }).map((_, i) => (
          <div key={i} className="h-10 bg-slate-100 rounded-lg animate-pulse" />
        ))}
      </div>
    </div>
  );
}
