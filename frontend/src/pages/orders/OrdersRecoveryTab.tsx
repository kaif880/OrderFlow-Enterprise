import { useCallback, useEffect, useState } from 'react';
import { Eye, RotateCcw, ShieldAlert } from 'lucide-react';
import { useNavigate } from 'react-router-dom';
import { PaginationControls } from '../../components/inventory/PaginationControls';
import { OrderStatusBadge } from '../../components/orders/OrderStatusBadge';
import { Card } from '../../components/ui/Card';
import { ErrorState } from '../../components/ui/ErrorState';
import { LoadingState } from '../../components/ui/LoadingState';
import { canMutateOrders } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import { fetchOrders, retryOrder } from '../../services/orderApi';
import { ApiClientError } from '../../services/platformApi';
import type { PageResponse } from '../../types/inventory';
import type { OrderStatus, OrderSummaryRow } from '../../types/order';

export function OrdersRecoveryTab({ onChanged }: { onChanged: () => void }) {
  const { user } = useAuth();
  const canEdit = canMutateOrders(user?.roles);
  const navigate = useNavigate();

  const [data, setData] = useState<PageResponse<OrderSummaryRow> | null>(null);
  const [filterMode, setFilterMode] = useState<'FAILED_QUEUE' | 'PENDING_ONLY'>('FAILED_QUEUE');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [actionMsg, setActionMsg] = useState<string | null>(null);
  const [busyOrderId, setBusyOrderId] = useState<string | null>(null);
  const [page, setPage] = useState(0);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const status: OrderStatus | undefined =
        filterMode === 'PENDING_ONLY' ? 'INVENTORY_PENDING' : undefined;
      const res = await fetchOrders({
        status,
        failedOnly: filterMode === 'FAILED_QUEUE',
        page,
        size: 10,
        sortBy: 'updatedAt',
        sortDir: 'desc',
      });
      setData(res.data ?? null);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Unable to fetch recovery queue.');
    } finally {
      setLoading(false);
    }
  }, [filterMode, page]);

  useEffect(() => {
    void load();
  }, [load]);

  const handleRetry = async (orderId: string) => {
    setBusyOrderId(orderId);
    setActionMsg(null);
    try {
      const res = await retryOrder(orderId);
      setActionMsg(`Order ${res.data?.orderNumber ?? orderId} transitioned to ${res.data?.status}.`);
      await load();
      onChanged();
    } catch (err) {
      setActionMsg(err instanceof ApiClientError ? err.message : 'Recovery retry failed.');
    } finally {
      setBusyOrderId(null);
    }
  };

  return (
    <Card
      title="Failed & In-Flight Order Recovery"
      subtitle="Visibility into INVENTORY_FAILED, CANCELLATION_PENDING, and stalled INVENTORY_PENDING orders awaiting reconciliation or retry."
      action={
        <div className="flex items-center gap-2">
          <select
            value={filterMode}
            onChange={(e) => {
              setFilterMode(e.target.value as 'FAILED_QUEUE' | 'PENDING_ONLY');
              setPage(0);
            }}
            className="rounded-md border border-slate-300 bg-white px-2.5 py-1 text-xs text-slate-700"
          >
            <option value="FAILED_QUEUE">Failed & Cancellation Pending</option>
            <option value="PENDING_ONLY">In-Flight INVENTORY_PENDING</option>
          </select>
        </div>
      }
    >
      {actionMsg && (
        <div className="mb-3 rounded-md border border-blue-200 bg-blue-50 px-3 py-2 text-xs text-blue-800">
          {actionMsg}
        </div>
      )}

      {loading && !data ? (
        <LoadingState title="Checking Recoverable Orders..." description="Scanning failed and pending orchestration states..." />
      ) : error ? (
        <ErrorState title="Recovery queue unavailable" message={error} onRetry={() => void load()} />
      ) : !data || data.content.length === 0 ? (
        <div className="rounded-lg border border-dashed border-slate-200 bg-slate-50/70 p-8 text-center">
          <p className="text-sm font-medium text-slate-900">No orders requiring recovery</p>
          <p className="mt-1 text-xs text-slate-500">
            All submitted orders completed allocation, cancellation, or expiration cleanly.
          </p>
        </div>
      ) : (
        <>
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
              <thead className="bg-slate-50 text-xs font-semibold uppercase tracking-wide text-slate-500">
                <tr>
                  <th className="px-3 py-2.5">Order #</th>
                  <th className="px-3 py-2.5">Customer / Hub</th>
                  <th className="px-3 py-2.5">Status</th>
                  <th className="px-3 py-2.5">Failure Reason</th>
                  <th className="px-3 py-2.5 text-right">Recovery Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 bg-white">
                {data.content.map((row) => (
                  <tr key={row.id} className="hover:bg-slate-50/70">
                    <td className="px-3 py-2.5 font-mono text-xs font-semibold text-blue-700">{row.orderNumber}</td>
                    <td className="px-3 py-2.5 text-xs">
                      <div className="font-medium text-slate-900">{row.customerName}</div>
                      <div className="font-mono text-slate-500">{row.warehouseCode} · {row.currency} {Number(row.totalAmount).toFixed(2)}</div>
                    </td>
                    <td className="px-3 py-2.5">
                      <OrderStatusBadge status={row.status} />
                    </td>
                    <td className="px-3 py-2.5 text-xs text-rose-700 max-w-sm">
                      <div className="flex items-start gap-1.5">
                        <ShieldAlert className="mt-0.5 h-3.5 w-3.5 shrink-0" />
                        <span>{row.failureReason || 'Awaiting compensation or inventory recovery'}</span>
                      </div>
                    </td>
                    <td className="px-3 py-2.5 text-right">
                      <div className="inline-flex items-center gap-1.5">
                        <button
                          type="button"
                          onClick={() => navigate(`/orders/${row.id}`)}
                          className="inline-flex items-center gap-1 rounded border border-slate-300 px-2 py-1 text-xs text-slate-700 hover:bg-slate-50"
                        >
                          <Eye className="h-3.5 w-3.5" />
                          Inspect
                        </button>
                        {canEdit && (
                          <button
                            type="button"
                            disabled={busyOrderId === row.id}
                            onClick={() => void handleRetry(row.id)}
                            className="inline-flex items-center gap-1 rounded bg-blue-600 px-2.5 py-1 text-xs font-medium text-white hover:bg-blue-700 disabled:opacity-50"
                          >
                            <RotateCcw className="h-3.5 w-3.5" />
                            {busyOrderId === row.id ? 'Retrying...' : 'Retry'}
                          </button>
                        )}
                      </div>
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
