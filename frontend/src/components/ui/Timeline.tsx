import type { ReactNode } from 'react';

export function Timeline({ children, label }: { children: ReactNode; label: string }) {
  return <ol className="record-timeline" aria-label={label}>{children}</ol>;
}

export function TimelineEntry({ children }: { children: ReactNode }) {
  return <li className="record-timeline-entry">{children}</li>;
}
