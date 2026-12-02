import type { LucideIcon } from 'lucide-react';
import { StatusBadge } from './StatusBadge';

interface EmptyStateProps {
  icon: LucideIcon;
  title: string;
  description: string;
  phaseLabel: string;
  ownerService: string;
  plannedItems?: string[];
}

export function EmptyState({
  icon: Icon,
  title,
  description,
  phaseLabel,
  ownerService,
  plannedItems = [],
}: EmptyStateProps) {
  return (
    <div className="rounded-lg border border-slate-200 bg-white p-8">
      <div className="mx-auto max-w-2xl text-center">
        <div className="mx-auto mb-4 flex h-11 w-11 items-center justify-center rounded-lg border border-slate-200 bg-slate-50 text-slate-500">
          <Icon className="h-5 w-5" strokeWidth={1.6} />
        </div>
        <div className="mb-2 flex items-center justify-center gap-2">
          <StatusBadge status="PLANNED" label={phaseLabel} />
          <span className="rounded-md border border-slate-200 bg-slate-50 px-2 py-0.5 font-mono text-xs text-slate-600">
            {ownerService}
          </span>
        </div>
        <h3 className="mt-2 text-base font-semibold text-slate-900">{title}</h3>
        <p className="mt-1.5 text-sm text-slate-600">{description}</p>

        {plannedItems.length > 0 && (
          <div className="mt-6 rounded-md border border-slate-200 bg-slate-50 p-4 text-left">
            <p className="text-xs font-semibold uppercase tracking-wide text-slate-500">
              Scheduled Implementation Scope
            </p>
            <ul className="mt-2.5 space-y-1.5 text-sm text-slate-700">
              {plannedItems.map((item) => (
                <li key={item} className="flex items-start gap-2">
                  <span className="mt-1.5 h-1.5 w-1.5 shrink-0 rounded-full bg-blue-600" />
                  <span>{item}</span>
                </li>
              ))}
            </ul>
          </div>
        )}
      </div>
    </div>
  );
}
