import { useCallback, useState } from 'react';
import { Download, Plus } from 'lucide-react';
import { Link } from 'react-router-dom';
import { PaginationControls } from '../../components/inventory/PaginationControls';
import { OrderStatusBadge } from '../../components/orders/OrderStatusBadge';
import { Card } from '../../components/ui/Card';
import { DataTable, type DataColumn } from '../../components/ui/DataTable';
import { ErrorState } from '../../components/ui/ErrorState';
import { RecordsToolbar } from '../../components/ui/RecordsToolbar';
import { useRecordsFilters } from '../../context/useRecordsFilters';
import { downloadCsv, getRecordSort } from '../../config/recordFilters';
import { canMutateOrders } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import { useResource } from '../../context/useResource';
import { fetchOrders } from '../../services/orderApi';
import type { OrderStatus, OrderSummaryRow } from '../../types/order';

const statuses: OrderStatus[] = [
  'AWAITING_PAYMENT', 'PAYMENT_PENDING', 'PAYMENT_AUTHORIZED', 'PAYMENT_FAILED', 'PAYMENT_CONFIRMING_INVENTORY',
  'CONFIRMED', 'COMPENSATION_REQUIRED', 'INVENTORY_PENDING', 'INVENTORY_RESERVED', 'INVENTORY_FAILED',
  'CANCELLATION_PENDING', 'CANCELLED', 'EXPIRED', 'CREATED',
];

const columns: DataColumn<OrderSummaryRow>[] = [
  { key: 'number', header: 'Order', render: (row) => <Link className="text-link whitespace-nowrap" to={`/orders/${row.id}`}>{row.orderNumber}</Link> },
  { key: 'customer', header: 'Customer', render: (row) => <><p className="font-medium">{row.customerName}</p><p className="muted text-xs">{row.customerCode} · {row.customerEmail}</p></> },
  { key: 'warehouse', header: 'Warehouse', render: (row) => row.warehouseCode },
  { key: 'lines', header: 'Lines', align: 'right', render: (row) => row.itemCount },
  { key: 'total', header: 'Total', align: 'right', render: (row) => <span className="whitespace-nowrap tabular-nums">{row.currency} {Number(row.totalAmount).toFixed(2)}</span> },
  { key: 'status', header: 'Status', render: (row) => <>
    <OrderStatusBadge status={row.status} />
    {row.paymentStatus && <p className="muted mt-1 text-xs">Payment: {row.paymentStatus.replaceAll('_', ' ').toLowerCase()}</p>}
    {row.failureReason && <p className="mt-1 max-w-56 truncate text-xs text-rose-700" title={row.failureReason}>{row.failureReason}</p>}
  </> },
  { key: 'created', header: 'Created', render: (row) => <time dateTime={row.createdAt}>{new Date(row.createdAt).toLocaleString()}</time> },
];

export function OrdersListTab() {
  const { user } = useAuth();
  const canWrite = canMutateOrders(user?.roles);
  const filter = useRecordsFilters<OrderStatus>();
  const { search, status, failedOnly, sort, page } = filter;
  const [refresh, setRefresh] = useState(0);
  const load = useCallback((signal: AbortSignal) => fetchOrders({
    search, status: status || undefined, failedOnly, page, size: 12, ...getRecordSort(sort),
  }, signal).then(({ data }) => data ?? null), [search, status, failedOnly, sort, page]);
  const { data, loading, error } = useResource(load, refresh);

  return (
    <Card title="Order ledger" subtitle="Track fulfillment, payment, and recovery status."
      action={canWrite ? <Link className="primary-button" to="/orders/new"><Plus size={16} aria-hidden="true" />New order</Link> : undefined}>
      <RecordsToolbar resource="orders" statuses={statuses} filter={filter} />
      {error ? <ErrorState title="Unable to load orders" message={error} onRetry={() => setRefresh((value) => value + 1)} />
          : <>
            <DataTable columns={columns} rows={data?.content ?? []} loading={loading} getRowKey={(order) => order.id} label="Orders" configurable
              emptyMessage={search || status || failedOnly ? 'No orders match these filters.' : 'No orders have been created.'}
              actions={canWrite && data && data.content.length > 0 && <button type="button" className="secondary-button"
                disabled={filter.draft.trim() !== search}
                onClick={() => downloadCsv('orderflow-orders.csv', ['Order', 'Warehouse', 'Lines', 'Currency', 'Total', 'Status', 'Created'],
                  data.content.map((row) => [row.orderNumber, row.warehouseCode, row.itemCount, row.currency, row.totalAmount, row.status, row.createdAt]))}>
                <Download size={15} aria-hidden="true" />Export this page
              </button>} />
            {data && <PaginationControls {...data} onPageChange={filter.setPage} />}
          </>}
    </Card>
  );
}
