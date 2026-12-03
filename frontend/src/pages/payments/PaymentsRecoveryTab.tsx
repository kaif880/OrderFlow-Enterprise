import { useCallback, useEffect, useState } from 'react';
import { Eye, RotateCcw } from 'lucide-react';
import { useNavigate } from 'react-router-dom';
import { PaginationControls } from '../../components/inventory/PaginationControls';
import { PaymentStatusBadge } from '../../components/payments/PaymentStatusBadge';
import { Card } from '../../components/ui/Card';
import { ErrorState } from '../../components/ui/ErrorState';
import { LoadingState } from '../../components/ui/LoadingState';
import { canMutatePayments } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import { fetchPayments, retryPayment } from '../../services/paymentApi';
import { ApiClientError } from '../../services/platformApi';
import type { PageResponse } from '../../types/inventory';
import type { PaymentSummaryRow } from '../../types/payment';

export function PaymentsRecoveryTab({ onChanged }: { onChanged: () => void }) {
  const { user } = useAuth();
  const canRecover = canMutatePayments(user?.roles);
  const navigate = useNavigate();

  const [data, setData] = useState<PageResponse<PaymentSummaryRow> | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [page, setPage] = useState(0);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await fetchPayments({ failedOnly: true, page, size: 12, sortBy: 'updatedAt', sortDir: 'desc' });
      setData(res.data ?? null);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Unable to fetch recovery queue.');
    } finally {
      setLoading(false);
    }
  }, [page]);

  useEffect(() => {
    void load();
  }, [load]);

  const handleRetry = async (paymentId: string) => {
    setBusyId(paymentId);
    setError(null);
    try {
      await retryPayment(paymentId, 'SUCCESS', 'Recovered via Failure Recovery Queue');
      onChanged();
      await load();
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Recovery attempt failed.');
    } finally {
      setBusyId(null);
    }
  };

  return (
    <Card
      title="Failed Payments & Settlement Sync Recovery"
      subtitle="Payments declined, awaiting retry, or pending order confirmation/compensation convergence."
    >
      {loading && !data ? (
        <LoadingState title="Loading Recovery Queue..." description="Inspecting failed and unsynchronized payments..." />
      ) : error ? (
        <ErrorState title="Recovery queue error" message={error} onRetry={() => void load()} />
      ) : !data || data.content.length === 0 ? (
        <div className="rounded-lg border border-dashed border-emerald-200 bg-emerald-50/50 p-8 text-center text-xs text-emerald-800">
          Zero failed payments or pending order synchronization tasks in recovery queue.
        </div>
      ) : (
        <>
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
              <thead className="bg-slate-50 text-xs font-semibold uppercase tracking-wide text-slate-500">
                <tr>
                  <th className="px-3 py-2.5">Payment / Order</th>
                  <th className="px-3 py-2.5 text-right">Amount</th>
                  <th className="px-3 py-2.5">Status</th>
                  <th className="px-3 py-2.5">Order Sync</th>
                  <th className="px-3 py-2.5">Failure Diagnostic</th>
                  <th className="px-3 py-2.5 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 bg-white">
                {data.content.map((row) => (
                  <tr key={row.id}>
                    <td className="px-3 py-2.5 font-mono text-xs">
                      <div className="font-semibold text-slate-900">{row.paymentNumber}</div>
                      <div className="text-[11px] text-slate-500">{row.orderNumber}</div>
                    </td>
                    <td className="px-3 py-2.5 text-right font-mono text-xs font-semibold">
                      {row.currency} {Number(row.amount).toFixed(2)}
                    </td>
                    <td className="px-3 py-2.5"><PaymentStatusBadge status={row.status} /></td>
                    <td className="px-3 py-2.5"><PaymentStatusBadge status={row.orderSyncStatus} /></td>
                    <td className="px-3 py-2.5 text-xs text-rose-700 max-w-[260px]">
                      {row.failureReason || row.failureCode || 'Pending reconciliation sweep'}
                    </td>
                    <td className="px-3 py-2.5 text-right">
                      <div className="inline-flex items-center gap-1.5">
                        {canRecover && (
                          <button
                            type="button"
                            disabled={busyId === row.id}
                            onClick={() => void handleRetry(row.id)}
                            className="inline-flex items-center gap-1 rounded bg-blue-600 px-2.5 py-1 text-xs font-medium text-white hover:bg-blue-700 disabled:opacity-50"
                          >
                            <RotateCcw className="h-3.5 w-3.5" />
                            {busyId === row.id ? 'Retrying...' : 'Retry'}
                          </button>
                        )}
                        <button
                          type="button"
                          onClick={() => navigate(`/payments/${row.id}`)}
                          className="inline-flex items-center gap-1 rounded border border-slate-300 px-2 py-1 text-xs text-slate-700 hover:bg-slate-50"
                        >
                          <Eye className="h-3.5 w-3.5" />
                          Inspect
                        </button>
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
