import { extractErrorMessage } from '../../lib/http';

export function ErrorBanner({
  error,
  onRetry,
  className = '',
}: {
  error: unknown;
  onRetry?: () => void;
  className?: string;
}) {
  if (!error) return null;
  const { code, message } = extractErrorMessage(error);
  return (
    <div
      role="alert"
      className={`rounded-lg border border-rose-200 bg-rose-50 px-4 py-3 text-sm text-rose-800 flex flex-col sm:flex-row sm:items-center sm:justify-between gap-2 ${className}`}
    >
      <div className="flex items-start gap-2.5">
        <span className="font-mono text-xs font-semibold px-1.5 py-0.5 rounded bg-rose-100 text-rose-900 shrink-0 mt-0.5">
          {code}
        </span>
        <span>{message}</span>
      </div>
      {onRetry && (
        <button
          type="button"
          onClick={onRetry}
          className="text-xs font-medium px-3 py-1.5 rounded-md bg-white border border-rose-300 text-rose-700 hover:bg-rose-100 transition-colors self-start sm:self-auto"
        >
          Retry
        </button>
      )}
    </div>
  );
}
