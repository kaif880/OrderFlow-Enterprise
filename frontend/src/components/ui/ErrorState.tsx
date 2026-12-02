import { AlertTriangle, RefreshCw } from 'lucide-react';

interface ErrorStateProps {
  title: string;
  message: string;
  hint?: string;
  onRetry?: () => void;
}

export function ErrorState({ title, message, hint, onRetry }: ErrorStateProps) {
  return (
    <div
      className="rounded-lg border border-rose-200 bg-rose-50/70 p-5"
      role="alert"
    >
      <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
        <div className="flex items-start gap-3">
          <div className="mt-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-md border border-rose-200 bg-white text-rose-600">
            <AlertTriangle className="h-4 w-4" strokeWidth={1.75} />
          </div>
          <div className="space-y-1">
            <h3 className="text-sm font-semibold text-rose-950">{title}</h3>
            <p className="text-sm text-rose-800">{message}</p>
            {hint && (
              <p className="font-mono text-xs text-rose-700">{hint}</p>
            )}
          </div>
        </div>
        {onRetry && (
          <button
            type="button"
            onClick={onRetry}
            className="inline-flex shrink-0 items-center gap-1.5 rounded-md border border-rose-300 bg-white px-3 py-1.5 text-xs font-medium text-rose-900 transition-colors hover:bg-rose-100"
          >
            <RefreshCw className="h-3.5 w-3.5" />
            Retry Probe
          </button>
        )}
      </div>
    </div>
  );
}
