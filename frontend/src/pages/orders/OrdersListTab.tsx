import { useCallback, useEffect, useState } from 'react';
import { Eye, Plus, Search } from 'lucide-react';
import { useNavigate } from 'react-router-dom';
import { PaginationControls } from '../../components/inventory/PaginationControls';
import { OrderStatusBadge } from '../../components/orders/OrderStatusBadge';
import { Card } from '../../components/ui/Card';
import { ErrorState } from '../../components/ui/ErrorState';
import { LoadingState } from '../../components/ui/LoadingState';
import { canMutateOrders } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import { fetchOrders } from '../../services/orderApi';
import { ApiClientError } from '../../services/platformApi';
import type { PageResponse } from '../../types/inventory';
import type { OrderStatus, OrderSummaryRow } from '../../types/order';

const ORDER_STATUSES: OrderStatus[] = [
  'AWAITING_PAYMENT',
  'PAYMENT_PENDING',
  'PAYMENT_AUTHORIZED',
  'PAYMENT_FAILED',
  'PAYMENT_CONFIRMING_INVENTORY',
  'CONFIRMED',
  'COMPENSATION_REQUIRED',
  'INVENTORY_PENDING',
  'INVENTORY_RESERVED',
  'INVENTORY_FAILED',
  'CANCELLATION_PENDING',
  'CANCELLED',
  'EXPIRED',
  'CREATED',
];

export function OrdersListTab() {
  const { user } = useAuth();
  const canCreate = canMutateOrders(user?.roles);
  const navigate = useNavigate();

  const [data, setData] = useState<PageResponse<OrderSummaryRow> | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [search, setSearch] = useState('');
  const [status, setStatus] = useState<OrderStatus | ''>('');
  const [failedOnly, setFailedOnly] = useState(false);
  const [page, setPage] = useState(0);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await fetchOrders({
        search: search || undefined,
        status: status || undefined,
        failedOnly,
        page,
        size: 10,
        sortBy: 'createdAt',
        sortDir: 'desc',
      });
      setData(res.data ?? null);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Unable to load orders.');
    } finally {
      setLoading(false);
    }
  }, [search, status, failedOnly, page]);

  useEffect(() => {
    void load();
  }, [load]);

  return (
    <Card
      title="Order Processing Ledger"
      subtitle="Live multi-item orders with authoritative pricing, allocation state, and recovery visibility."
      action={
        canCreate ? (
          <button
            type="button"
            onClick={() => navigate('/orders/new')}
            className="inline-flex items-center gap-1.5 rounded-md bg-blue-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-blue-700"
          >
            <Plus className="h-3.5 w-3.5" />
            New Order
          </button>
        ) : undefined
      }
    >
      <div className="mb-4 flex flex-wrap items-center gap-3">
        <div className="relative flex-1 min-w-[220px]">
          <Search className="pointer-events-none absolute left-2.5 top-2 h-4 w-4 text-slate-400" />
          <input
            type="text"
            value={search}
            onChange={(e) => {
              setSearch(e.target.value);
              setPage(0);
            }}
            placeholder="Search order #, warehouse code, or customer..."
            className="w-full rounded-md border border-slate-300 py-1.5 pl-8 pr-3 text-sm focus:border-blue-500 focus:outline-none"
          />
        </div>
        <select
          value={status}
          onChange={(e) => {
            setStatus(e.target.value as OrderStatus | '');
            setPage(0);
          }}
          className="rounded-md border border-slate-300 bg-white px-2.5 py-1.5 text-sm text-slate-700"
        >
          <option value="">All Statuses</option>
          {ORDER_STATUSES.map((st) => (
            <option key={st} value={st}>
              {st}
            </option>
          ))}
        </select>
        <label className="inline-flex items-center gap-1.5 text-xs font-medium text-slate-700 cursor-pointer">
          <input
            type="checkbox"
            checked={failedOnly}
            onChange={(e) => {
              setFailedOnly(e.target.checked);
              setPage(0);
            }}
          />
          Recovery Attention Only
        </label>
      </div>

      {loading && !data ? (
        <LoadingState title="Loading Order Ledger..." description="Querying multi-warehouse orders..." />
      ) : error ? (
        <ErrorState title="Unable to load orders" message={error} onRetry={() => void load()} />
      ) : !data || data.content.length === 0 ? (
        <div className="rounded-lg border border-dashed border-slate-200 bg-slate-50/70 p-8 text-center">
          <p className="text-sm font-medium text-slate-900">No orders match the active filters</p>
          <p className="mt-1 text-xs text-slate-500">
            {canCreate
              ? 'Submit a new order using the Multi-Item Order Builder or adjust filters.'
              : 'Orders created by Operations or Admin teams will appear here.'}
          </p>
        </div>
      ) : (
        <>
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
              <thead className="bg-slate-50 text-xs font-semibold uppercase tracking-wide text-slate-500">
                <tr>
                  <th className="px-3 py-2.5">Order #</th>
                  <th className="px-3 py-2.5">Customer</th>
                  <th className="px-3 py-2.5">Primary Hub</th>
                  <th className="px-3 py-2.5">Lines</th>
                  <th className="px-3 py-2.5 text-right">Total</th>
                  <th className="px-3 py-2.5">Status</th>
                  <th className="px-3 py-2.5">Created</th>
                  <th className="px-3 py-2.5 text-right">Inspect</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 bg-white">
                {data.content.map((row) => (
                  <tr
                    key={row.id}
                    onClick={() => navigate(`/orders/${row.id}`)}
                    className="cursor-pointer hover:bg-slate-50/80"
                  >
                    <td className="px-3 py-2.5 font-mono text-xs font-semibold text-blue-700">
                      {row.orderNumber}
                    </td>
                    <td className="px-3 py-2.5">
                      <div className="text-sm font-medium text-slate-900">{row.customerName}</div>
                      <div className="text-xs text-slate-500">{row.customerCode} · {row.customerEmail}</div>
                    </td>
                    <td className="px-3 py-2.5 font-mono text-xs text-slate-700">{row.warehouseCode}</td>
                    <td className="px-3 py-2.5 font-mono text-xs text-slate-700">{row.itemCount}</td>
                    <td className="px-3 py-2.5 text-right font-mono text-xs font-semibold text-slate-900">
                      {row.currency} {Number(row.totalAmount).toFixed(2)}
                    </td>
                    <td className="px-3 py-2.5">
                      <div className="flex flex-wrap items-center gap-1">
                        <OrderStatusBadge status={row.status} />
                        {row.paymentStatus && (
                          <span className="rounded bg-slate-100 px-1.5 py-0.5 font-mono text-[10px] font-medium text-slate-700">
                            PAY:{row.paymentStatus}
                          </span>
                        )}
                      </div>
                      {row.failureReason && (
                        <div className="mt-0.5 max-w-[220px] truncate text-[11px] text-rose-600" title={row.failureReason}>
                          {row.failureReason}
                        </div>
                      )}
                    </td>
                    <td className="px-3 py-2.5 text-xs text-slate-500">
                      {new Date(row.createdAt).toLocaleString()}
                    </td>
                    <td className="px-3 py-2.5 text-right" onClick={(e) => e.stopPropagation()}>
                      <button
                        type="button"
                        onClick={() => navigate(`/orders/${row.id}`)}
                        className="inline-flex items-center gap-1 rounded border border-slate-300 px-2 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50"
                      >
                        <Eye className="h-3.5 w-3.5" />
                        Details
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <PaginationControls
            page={data.page}
            totalPages={data.totalPages}
            totalElements={data.totalElements}
            size={data.size}
            onPageChange={setPage}
          />
        </>
      )}
    </Card>
  );
}
