export const recordSorts = [
  { value: 'newest', label: 'Newest first' },
  { value: 'oldest', label: 'Oldest first' },
  { value: 'updated', label: 'Recently updated' },
] as const;

export type RecordSort = (typeof recordSorts)[number]['value'];

export function getRecordSort(sort: RecordSort) {
  return { sortBy: sort === 'updated' ? 'updatedAt' : 'createdAt', sortDir: sort === 'oldest' ? 'asc' : 'desc' } as const;
}

export type CsvCell = string | number;

export function serializeCsv(headers: string[], rows: CsvCell[][]) {
  const escape = (cell: CsvCell) => {
    let value = String(cell);
    if (typeof cell === 'string' && (/^\s*[=+\-@]/.test(value) || /^[\t\r\n]/.test(value))) value = "'" + value;
    return '"' + value.replaceAll('"', '""') + '"';
  };
  return [headers, ...rows].map((row) => row.map(escape).join(',')).join('\r\n') + '\r\n';
}

export function downloadCsv(filename: string, headers: string[], rows: CsvCell[][]) {
  const url = URL.createObjectURL(new Blob(['\uFEFF', serializeCsv(headers, rows)], { type: 'text/csv;charset=utf-8' }));
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.append(link);
  link.click();
  link.remove();
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}
