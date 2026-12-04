import type { ServiceHealthState } from '../../types/platform';

type BadgeVariant = ServiceHealthState | 'PLANNED' | 'ACTIVE' | 'OFFLINE' | 'UNKNOWN';

const BADGE_STYLES: Record<BadgeVariant, string> = {
  UP: 'border-emerald-200 bg-emerald-50 text-emerald-700',
  ACTIVE: 'border-blue-200 bg-blue-50 text-blue-700',
  DOWN: 'border-rose-200 bg-rose-50 text-rose-700',
  DEGRADED: 'border-amber-200 bg-amber-50 text-amber-700',
  UNREACHABLE: 'border-slate-300 bg-slate-100 text-slate-700',
  OFFLINE: 'border-rose-200 bg-rose-50 text-rose-700',
  PLANNED: 'border-slate-200 bg-slate-100 text-slate-600',
  UNKNOWN: 'border-slate-200 bg-slate-100 text-slate-600',
};

const DOT_STYLES: Record<BadgeVariant, string> = {
  UP: 'bg-emerald-600',
  ACTIVE: 'bg-blue-600',
  DOWN: 'bg-rose-600',
  DEGRADED: 'bg-amber-500',
  UNREACHABLE: 'bg-slate-400',
  OFFLINE: 'bg-rose-600',
  PLANNED: 'bg-slate-400',
  UNKNOWN: 'bg-slate-400',
};

interface StatusBadgeProps {
  status: BadgeVariant;
  label?: string;
}

export function StatusBadge({ status, label }: StatusBadgeProps) {
  const badgeStyle = BADGE_STYLES[status] ?? BADGE_STYLES.UNKNOWN;
  const dotStyle = DOT_STYLES[status] ?? DOT_STYLES.UNKNOWN;

  return (
    <span
      className={`inline-flex items-center gap-1.5 whitespace-nowrap rounded-md border px-2 py-0.5 text-xs font-medium ${badgeStyle}`}
    >
      <span className={`h-1.5 w-1.5 rounded-full ${dotStyle}`} aria-hidden="true" />
      {label ?? status}
    </span>
  );
}
