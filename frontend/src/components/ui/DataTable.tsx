import { useState, type ReactNode } from 'react';

export interface DataColumn<T> {
  key: string;
  header: string;
  align?: 'left' | 'right';
  render: (row: T) => ReactNode;
}

interface DataTableProps<T> {
  columns: DataColumn<T>[];
  rows: T[];
  getRowKey: (row: T) => string;
  emptyMessage?: string;
  label?: string;
  configurable?: boolean;
  actions?: ReactNode;
  loading?: boolean;
}

export function DataTable<T>({
  columns,
  rows,
  getRowKey,
  emptyMessage = 'No records available.',
  label = 'Records',
  configurable = false,
  actions,
  loading = false,
}: DataTableProps<T>) {
  const [hidden, setHidden] = useState<string[]>([]);
  const visible = columns.filter((column, index) => index === 0 || !hidden.includes(column.key));
  return (
    <>
    {(configurable || actions) && <div className="table-tools">
      {configurable && <details className="column-controls">
        <summary className="secondary-button">Columns</summary>
        <fieldset>
          <legend className="sr-only">Visible {label.toLowerCase()} columns</legend>
          {columns.slice(1).map((column) => <label key={column.key}><input type="checkbox"
            checked={!hidden.includes(column.key)}
            onChange={(event) => setHidden((current) => event.target.checked
              ? current.filter((key) => key !== column.key) : [...current, column.key])} />{column.header}</label>)}
        </fieldset>
      </details>}
      {actions}
    </div>}
    <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={`${label} table`}>
      <table className="data-table min-w-full divide-y divide-slate-200 text-left text-sm">
        <thead className="bg-slate-50">
          <tr>
            {visible.map((col) => (
              <th
                key={col.key}
                scope="col"
                className={`whitespace-nowrap px-4 py-2.5 text-xs font-semibold uppercase tracking-wider text-slate-500 ${
                  col.align === 'right' ? 'text-right' : 'text-left'
                }`}
              >
                {col.header}
              </th>
            ))}
          </tr>
        </thead>
        <tbody className="divide-y divide-slate-200 bg-white">
          {loading ? (
            <tr><td colSpan={visible.length}><div className="panel-skeleton" role="status" aria-label={`Loading ${label.toLowerCase()}`}><i /><i /><i /></div></td></tr>
          ) : rows.length === 0 ? (
            <tr>
              <td colSpan={visible.length} className="px-4 py-6 text-center text-sm text-slate-500">
                {emptyMessage}
              </td>
            </tr>
          ) : (
            rows.map((row) => (
              <tr key={getRowKey(row)} className="transition-colors hover:bg-slate-50/70">
                {visible.map((col) => (
                  <td
                    key={col.key}
                    className={`px-4 py-3 align-top text-sm text-slate-700 ${
                      col.align === 'right' ? 'text-right' : 'text-left'
                    }`}
                  >
                    {col.render(row)}
                  </td>
                ))}
              </tr>
            ))
          )}
        </tbody>
      </table>
    </div>
    </>
  );
}
