import { useCallback, useEffect, useState } from 'react';
import { Eye, Plus, Search } from 'lucide-react';
import { Link, useNavigate } from 'react-router-dom';
import { PaginationControls } from '../../components/inventory/PaginationControls';
import { PaymentStatusBadge } from '../../components/payments/PaymentStatusBadge';
import { Card } from '../../components/ui/Card';
import { ErrorState } from '../../components/ui/ErrorState';
import { LoadingState } from '../../components/ui/LoadingState';
import { canMutatePayments } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import { fetchPayments } from '../../services/paymentApi';
import { ApiClientError } from '../../services/platformApi';
import type { PageResponse } from '../../types/inventory';
import type { PaymentStatus, PaymentSummaryRow } from '../../types/payment';

const PAYMENT_STATUSES: PaymentStatus[] = [
  'PENDING',
  'AUTHORIZED',
  'CAPTURED',
  'FAILED',
  'PARTIALLY_REFUNDED',
  'REFUNDED',
  'VOIDED',
  'CANCELLED',
];

export function PaymentsListTab() {
  const { user } = useAuth();
  const canPay = canMutatePayments(user?.roles);
  const navigate = useNavigate();

  const [data, setData] = useState<PageResponse<PaymentSummaryRow> | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [search, setSearch] = useState('');
  const [status, setStatus] = useState<PaymentStatus | ''>('');
  const [failedOnly, setFailedOnly] = useState(false);
  const [page, setPage] = useState(0);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await fetchPayments({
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
      setError(err instanceof ApiClientError ? err.message : 'Unable to load payments.');
    } finally {
      setLoading(false);
    }
  }, [search, status, failedOnly, page]);

  useEffect(() => {
    void load();
  }, [load]);

  return (
    <Card
      title="Payment Ledger & Order Settlement"
      subtitle="Idempotent simulated authorizations, captures, order inventory confirmation sync, and refunds."
      action={
        canPay ? (
          <button
            type="button"
            onClick={() => navigate('/payments/new')}
            className="inline-flex items-center gap-1.5 rounded-md bg-blue-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-blue-700"
          >
            <Plus className="h-3.5 w-3.5" />
            Process Payment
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
            placeholder="Search payment #, order #, customer, or provider ref..."
            className="w-full rounded-md border border-slate-300 py-1.5 pl-8 pr-3 text-sm focus:border-blue-500 focus:outline-none"
          />
        </div>
        <select
          value={status}
          onChange={(e) => {
            setStatus(e.target.value as PaymentStatus | '');
            setPage(0);
          }}
          className="rounded-md border border-slate-300 bg-white px-2.5 py-1.5 text-sm text-slate-700"
        >
          <option value="">All Statuses</option>
          {PAYMENT_STATUSES.map((st) => (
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
        <LoadingState title="Loading Payments..." description="Fetching simulated gateway settlements and sync statuses..." />
      ) : error ? (
        <ErrorState title="Unable to load payments" message={error} onRetry={() => void load()} />
      ) : !data || data.content.length === 0 ? (
        <div className="rounded-lg border border-dashed border-slate-200 bg-slate-50/70 p-8 text-center">
          <p className="text-sm font-medium text-slate-900">No payments match the active filters</p>
          <p className="mt-1 text-xs text-slate-500">
            {canPay
              ? 'Select an order awaiting payment to initiate a simulated charge or adjust your filters.'
              : 'Payments initiated by Admin or Finance teams will appear here.'}
          </p>
        </div>
      ) : (
        <>
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
              <thead className="bg-slate-50 text-xs font-semibold uppercase tracking-wide text-slate-500">
                <tr>
                  <th className="px-3 py-2.5">Payment #</th>
                  <th className="px-3 py-2.5">Order</th>
                  <th className="px-3 py-2.5 text-right">Amount</th>
                  <th className="px-3 py-2.5 text-right">Captured / Refunded</th>
                  <th className="px-3 py-2.5">Payment Status</th>
                  <th className="px-3 py-2.5">Order Sync</th>
                  <th className="px-3 py-2.5">Method / Ref</th>
                  <th className="px-3 py-2.5 text-right">Inspect</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 bg-white">
                {data.content.map((row) => (
                  <tr
                    key={row.id}
                    onClick={() => navigate(`/payments/${row.id}`)}
                    className="cursor-pointer hover:bg-slate-50/80"
                  >
                    <td className="px-3 py-2.5 font-mono text-xs font-semibold text-blue-700">{row.paymentNumber}</td>
                    <td className="px-3 py-2.5" onClick={(e) => e.stopPropagation()}>
                      <Link
                        to={`/orders/${row.orderId}`}
                        className="font-mono text-xs font-semibold text-slate-900 hover:text-blue-700"
                      >
                        {row.orderNumber}
                      </Link>
                      <div className="text-xs text-slate-500">{row.customerCode ?? row.customerEmail ?? '—'}</div>
                    </td>
                    <td className="px-3 py-2.5 text-right font-mono text-xs font-semibold text-slate-900">
                      {row.currency} {Number(row.amount).toFixed(2)}
                    </td>
                    <td className="px-3 py-2.5 text-right font-mono text-xs text-slate-700">
                      <div>Cap: {row.currency} {Number(row.capturedAmount).toFixed(2)}</div>
                      {Number(row.refundedAmount) > 0 && (
                        <div className="text-amber-700">Ref: {row.currency} {Number(row.refundedAmount).toFixed(2)}</div>
                      )}
                    </td>
                    <td className="px-3 py-2.5">
                      <PaymentStatusBadge status={row.status} />
                      {row.failureReason && (
                        <div className="mt-0.5 max-w-[200px] truncate text-[11px] text-rose-600" title={row.failureReason}>
                          {row.failureReason}
                        </div>
                      )}
                    </td>
                    <td className="px-3 py-2.5">
                      <PaymentStatusBadge status={row.orderSyncStatus} />
                    </td>
                    <td className="px-3 py-2.5 font-mono text-xs text-slate-600">
                      <div>{row.paymentMethodLabel}</div>
                      <div className="text-[11px] text-slate-400">{row.paymentTokenRef}</div>
                    </td>
                    <td className="px-3 py-2.5 text-right" onClick={(e) => e.stopPropagation()}>
                      <button
                        type="button"
                        onClick={() => navigate(`/payments/${row.id}`)}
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
