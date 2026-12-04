import { useEffect, useState } from 'react';
import type { RecordSort } from '../config/recordFilters';

export function useRecordsFilters<T extends string>() {
  const [draft, setDraft] = useState('');
  const [search, setSearch] = useState('');
  const [status, setStatus] = useState<T | ''>('');
  const [failedOnly, setFailedOnly] = useState(false);
  const [sort, setSort] = useState<RecordSort>('newest');
  const [page, setPage] = useState(0);

  useEffect(() => {
    if (draft.trim() === search) return;
    const timer = window.setTimeout(() => { setPage(0); setSearch(draft.trim()); }, 250);
    return () => window.clearTimeout(timer);
  }, [draft, search]);

  return {
    draft, search, status, failedOnly, sort, page, setDraft, setPage,
    setStatus: (value: T | '') => { setStatus(value); setPage(0); },
    setFailedOnly: (value: boolean) => { setFailedOnly(value); setPage(0); },
    setSort: (value: RecordSort) => { setSort(value); setPage(0); },
  };
}
