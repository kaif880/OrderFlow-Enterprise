interface LoadingStateProps {
  title?: string;
  description?: string;
  rows?: number;
}

export function LoadingState({
  title = 'Loading live platform telemetry',
  description = 'Querying API Gateway and registered microservice Actuator endpoints...',
  rows = 4,
}: LoadingStateProps) {
  return (
    <div className="rounded-lg border border-slate-200 bg-white p-5" role="status" aria-live="polite">
      <div className="mb-4 flex items-center gap-2.5">
        <span className="h-2.5 w-2.5 animate-pulse rounded-full bg-blue-600" />
        <div>
          <p className="text-sm font-medium text-slate-900">{title}</p>
          <p className="text-xs text-slate-500">{description}</p>
        </div>
      </div>
      <div className="space-y-2.5">
        {Array.from({ length: rows }).map((_, idx) => (
          <div key={idx} className="h-9 animate-pulse rounded border border-slate-100 bg-slate-100" />
        ))}
      </div>
    </div>
  );
}
