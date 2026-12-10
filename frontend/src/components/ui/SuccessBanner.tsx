export function SuccessBanner({
  message,
  onDismiss,
  className = '',
}: {
  message: string | null;
  onDismiss?: () => void;
  className?: string;
}) {
  if (!message) return null;
  return (
    <div
      role="status"
      className={`rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800 flex items-center justify-between gap-3 ${className}`}
    >
      <span>{message}</span>
      {onDismiss && (
        <button
          type="button"
          onClick={onDismiss}
          className="text-xs font-medium text-emerald-700 hover:underline shrink-0"
        >
          Dismiss
        </button>
      )}
    </div>
  );
}
