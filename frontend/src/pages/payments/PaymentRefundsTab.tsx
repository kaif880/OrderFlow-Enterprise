import { useCallback, useEffect, useState } from 'react';
import { Search } from 'lucide-react';
import { Link } from 'react-router-dom';
import { PaginationControls } from '../../components/inventory/PaginationControls';
import { PaymentStatusBadge } from '../../components/payments/PaymentStatusBadge';
import { Card } from '../../components/ui/Card';
import { ErrorState } from '../../components/ui/ErrorState';
import { LoadingState } from '../../components/ui/LoadingState';
import { fetchPaymentRefunds } from '../../services/paymentApi';
import { ApiClientError } from '../../services/platformApi';
import type { PageResponse } from '../../types/inventory';
import type { RefundRecord, RefundStatus, RefundType } from '../../types/payment';

export function PaymentRefundsTab() {
  const [data, setData] = useState<PageResponse<RefundRecord> | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [search, setSearch] = useState('');
  const [status, setStatus] = useState<RefundStatus | ''>('');
  const [refundType, setRefundType] = useState<RefundType | ''>('');
  const [page, setPage] = useState(0);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await fetchPaymentRefunds({
        search: search || undefined,
        status: status || undefined,
        refundType: refundType || undefined,
        page,
        size: 12,
        sortBy: 'createdAt',
        sortDir: 'desc',
      });
      setData(res.data ?? null);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Unable to load refunds.');
    } finally {
      setLoading(false);
    }
  }, [search, status, refundType, page]);

  useEffect(() => {
    void load();
  }, [load]);

  return (
    <Card
      title="Refunds & Compensation Ledger"
      subtitle="Audit partial refunds, full refunds, and automatic inventory-failure compensations."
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
            placeholder="Search refund #, payment #, order #, or reason..."
            className="w-full rounded-md border border-slate-300 py-1.5 pl-8 pr-3 text-sm focus:border-blue-500 focus:outline-none"
          />
        </div>
        <select
          value={refundType}
          onChange={(e) => {
            setRefundType(e.target.value as RefundType | '');
            setPage(0);
          }}
          className="rounded-md border border-slate-300 bg-white px-2.5 py-1.5 text-sm text-slate-700"
        >
          <option value="">All Refund Types</option>
          <option value="PARTIAL">PARTIAL</option>
          <option value="FULL">FULL</option>
          <option value="COMPENSATION">COMPENSATION</option>
        </select>
        <select
          value={status}
          onChange={(e) => {
            setStatus(e.target.value as RefundStatus | '');
            setPage(0);
          }}
          className="rounded-md border border-slate-300 bg-white px-2.5 py-1.5 text-sm text-slate-700"
        >
          <option value="">All Statuses</option>
          <option value="SUCCEEDED">SUCCEEDED</option>
          <option value="PROCESSING">PROCESSING</option>
          <option value="FAILED">FAILED</option>
        </select>
      </div>

      {loading && !data ? (
        <LoadingState title="Loading Refunds..." description="Querying settled and compensating refunds..." />
      ) : error ? (
        <ErrorState title="Refunds unavailable" message={error} onRetry={() => void load()} />
      ) : !data || data.content.length === 0 ? (
        <div className="rounded-lg border border-dashed border-slate-200 bg-slate-50/70 p-8 text-center text-xs text-slate-500">
          No refunds recorded matching active filters. To issue a partial or full refund, inspect a captured payment.
        </div>
      ) : (
        <>
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
              <thead className="bg-slate-50 text-xs font-semibold uppercase tracking-wide text-slate-500">
                <tr>
                  <th className="px-3 py-2.5">Refund #</th>
                  <th className="px-3 py-2.5">Payment / Order</th>
                  <th className="px-3 py-2.5">Type</th>
                  <th className="px-3 py-2.5">Status</th>
                  <th className="px-3 py-2.5 text-right">Amount</th>
                  <th className="px-3 py-2.5">Reason &amp; Provider Ref</th>
                  <th className="px-3 py-2.5">Actor / Time</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 bg-white">
                {data.content.map((ref) => (
                  <tr key={ref.id}>
                    <td className="px-3 py-2.5 font-mono text-xs font-semibold text-slate-900">{ref.refundNumber}</td>
                    <td className="px-3 py-2.5 font-mono text-xs">
                      <Link to={`/payments/${ref.paymentId}`} className="font-semibold text-blue-700 hover:underline">
                        {ref.paymentNumber}
                      </Link>
                      <div className="text-[11px] text-slate-500">
                        <Link to={`/orders/${ref.orderId}`} className="hover:underline">
                          {ref.orderNumber}
                        </Link>
                      </div>
                    </td>
                    <td className="px-3 py-2.5"><PaymentStatusBadge status={ref.refundType} /></td>
                    <td className="px-3 py-2.5"><PaymentStatusBadge status={ref.status} /></td>
                    <td className="px-3 py-2.5 text-right font-mono text-xs font-semibold text-slate-900">
                      {ref.currency} {Number(ref.amount).toFixed(2)}
                    </td>
                    <td className="px-3 py-2.5 text-xs text-slate-700">
                      <div className="max-w-[260px]">{ref.reason}</div>
                      {ref.providerRefundRef && (
                        <div className="font-mono text-[11px] text-slate-400">{ref.providerRefundRef}</div>
                      )}
                    </td>
                    <td className="px-3 py-2.5 text-xs text-slate-600">
                      <div>{ref.requestedByEmail ?? 'SYSTEM'}</div>
                      <div className="text-[11px] text-slate-400">{new Date(ref.createdAt).toLocaleString()}</div>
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
