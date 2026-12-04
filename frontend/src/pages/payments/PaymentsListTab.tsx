import { useCallback, useState } from 'react';
import { Download, Plus } from 'lucide-react';
import { Link } from 'react-router-dom';
import { PaginationControls } from '../../components/inventory/PaginationControls';
import { PaymentStatusBadge } from '../../components/payments/PaymentStatusBadge';
import { Card } from '../../components/ui/Card';
import { DataTable, type DataColumn } from '../../components/ui/DataTable';
import { ErrorState } from '../../components/ui/ErrorState';
import { RecordsToolbar } from '../../components/ui/RecordsToolbar';
import { useRecordsFilters } from '../../context/useRecordsFilters';
import { downloadCsv, getRecordSort } from '../../config/recordFilters';
import { canMutatePayments } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import { useResource } from '../../context/useResource';
import { fetchPayments } from '../../services/paymentApi';
import type { PaymentStatus, PaymentSummaryRow } from '../../types/payment';

const statuses: PaymentStatus[] = ['PENDING', 'AUTHORIZED', 'CAPTURED', 'FAILED', 'PARTIALLY_REFUNDED', 'REFUNDED', 'VOIDED', 'CANCELLED'];

const columns: DataColumn<PaymentSummaryRow>[] = [
  { key: 'number', header: 'Payment', render: (row) => <Link className="text-link whitespace-nowrap" to={`/payments/${row.id}`}>{row.paymentNumber}</Link> },
  { key: 'order', header: 'Order', render: (row) => <><Link className="text-link whitespace-nowrap" to={`/orders/${row.orderId}`}>{row.orderNumber}</Link><p className="muted text-xs">{row.customerCode ?? row.customerEmail ?? '—'}</p></> },
  { key: 'amount', header: 'Amount', align: 'right', render: (row) => <span className="whitespace-nowrap tabular-nums">{row.currency} {Number(row.amount).toFixed(2)}</span> },
  { key: 'settled', header: 'Settlement', align: 'right', render: (row) => <div className="whitespace-nowrap tabular-nums text-xs">
    <p>Captured {row.currency} {Number(row.capturedAmount).toFixed(2)}</p>
    {Number(row.refundedAmount) > 0 && <p className="text-amber-700">Refunded {row.currency} {Number(row.refundedAmount).toFixed(2)}</p>}
  </div> },
  { key: 'status', header: 'Status', render: (row) => <><PaymentStatusBadge status={row.status} />
    {row.failureReason && <p className="mt-1 max-w-56 truncate text-xs text-rose-700" title={row.failureReason}>{row.failureReason}</p>}</> },
  { key: 'sync', header: 'Order sync', render: (row) => <PaymentStatusBadge status={row.orderSyncStatus} /> },
  { key: 'method', header: 'Method', render: (row) => row.paymentMethodLabel.replaceAll('_', ' ').toLowerCase() },
];

export function PaymentsListTab() {
  const { user } = useAuth();
  const canWrite = canMutatePayments(user?.roles);
  const filter = useRecordsFilters<PaymentStatus>();
  const { search, status, failedOnly, sort, page } = filter;
  const [refresh, setRefresh] = useState(0);
  const load = useCallback((signal: AbortSignal) => fetchPayments({
    search, status: status || undefined, failedOnly, page, size: 12, ...getRecordSort(sort),
  }, signal).then(({ data }) => data ?? null), [search, status, failedOnly, sort, page]);
  const { data, loading, error } = useResource(load, refresh);

  return (
    <Card title="Payment ledger" subtitle="Track authorizations, captures, refunds, and order synchronization."
      action={canWrite ? <Link className="primary-button" to="/payments/new"><Plus size={16} aria-hidden="true" />Process payment</Link> : undefined}>
      <RecordsToolbar resource="payments" statuses={statuses} filter={filter} />
      {error ? <ErrorState title="Unable to load payments" message={error} onRetry={() => setRefresh((value) => value + 1)} />
          : <>
            <DataTable columns={columns} rows={data?.content ?? []} loading={loading} getRowKey={(payment) => payment.id} label="Payments" configurable
              emptyMessage={search || status || failedOnly ? 'No payments match these filters.' : 'No payments have been processed.'}
              actions={canWrite && data && data.content.length > 0 && <button type="button" className="secondary-button"
                disabled={filter.draft.trim() !== search}
                onClick={() => downloadCsv('orderflow-payments.csv', ['Payment', 'Order', 'Currency', 'Amount', 'Captured', 'Refunded', 'Status'],
                  data.content.map((row) => [row.paymentNumber, row.orderNumber, row.currency, row.amount, row.capturedAmount, row.refundedAmount, row.status]))}>
                <Download size={15} aria-hidden="true" />Export this page
              </button>} />
            {data && <PaginationControls {...data} onPageChange={filter.setPage} />}
          </>}
    </Card>
  );
}
