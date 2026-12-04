import { Search } from 'lucide-react';
import { recordSorts, type RecordSort } from '../../config/recordFilters';
import type { useRecordsFilters } from '../../context/useRecordsFilters';

export function RecordsToolbar<T extends string>({ resource, statuses, filter }: {
  resource: 'orders' | 'payments';
  statuses: readonly T[];
  filter: ReturnType<typeof useRecordsFilters<T>>;
}) {
  return (
    <div className="records-toolbar" aria-label={`Filter ${resource}`}>
      <label className="record-search">
        <Search size={16} aria-hidden="true" />
        <input type="search" className="surface-input" aria-label={`Search ${resource}`} placeholder={`Search ${resource}…`}
          value={filter.draft} onChange={(event) => filter.setDraft(event.target.value)} />
      </label>
      <select className="surface-input" aria-label={`Filter ${resource} by status`} value={filter.status}
        onChange={(event) => filter.setStatus(event.target.value as T | '')}>
        <option value="">All statuses</option>
        {statuses.map((status) => <option key={status} value={status}>{status.toLowerCase().replaceAll('_', ' ')}</option>)}
      </select>
      <select className="surface-input" aria-label={`Sort ${resource}`} value={filter.sort}
        onChange={(event) => filter.setSort(event.target.value as RecordSort)}>
        {recordSorts.map((sort) => <option key={sort.value} value={sort.value}>{sort.label}</option>)}
      </select>
      <label className="record-check"><input type="checkbox" checked={filter.failedOnly}
        onChange={(event) => filter.setFailedOnly(event.target.checked)} />Needs recovery</label>
    </div>
  );
}
