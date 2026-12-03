import { useCallback, useEffect, useState } from 'react';
import { Search } from 'lucide-react';
import { Link } from 'react-router-dom';
import { PaginationControls } from '../../components/inventory/PaginationControls';
import { PaymentStatusBadge } from '../../components/payments/PaymentStatusBadge';
import { Card } from '../../components/ui/Card';
import { ErrorState } from '../../components/ui/ErrorState';
import { LoadingState } from '../../components/ui/LoadingState';
import { fetchPaymentTransactions } from '../../services/paymentApi';
import { ApiClientError } from '../../services/platformApi';
import type { PageResponse } from '../../types/inventory';
import type {
  PaymentTransactionRecord,
  PaymentTransactionStatus,
  PaymentTransactionType,
} from '../../types/payment';

const TX_TYPES: PaymentTransactionType[] = [
  'AUTHORIZATION',
  'CAPTURE',
  'VOID',
  'CANCELLATION',
  'REFUND',
  'COMPENSATION_REFUND',
];

export function PaymentTransactionsTab() {
  const [data, setData] = useState<PageResponse<PaymentTransactionRecord> | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [search, setSearch] = useState('');
  const [txType, setTxType] = useState<PaymentTransactionType | ''>('');
  const [txStatus, setTxStatus] = useState<PaymentTransactionStatus | ''>('');
  const [page, setPage] = useState(0);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await fetchPaymentTransactions({
        search: search || undefined,
        transactionType: txType || undefined,
        status: txStatus || undefined,
        page,
        size: 15,
        sortBy: 'occurredAt',
        sortDir: 'desc',
      });
      setData(res.data ?? null);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Unable to load payment transactions.');
    } finally {
      setLoading(false);
    }
  }, [search, txType, txStatus, page]);

  useEffect(() => {
    void load();
  }, [load]);

  return (
    <Card
      title="Immutable Financial Transaction Ledger"
      subtitle="Append-only record of every authorization, capture, void, cancellation, and refund."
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
            placeholder="Search TX ref, payment #, order #, provider ref, or actor..."
            className="w-full rounded-md border border-slate-300 py-1.5 pl-8 pr-3 text-sm focus:border-blue-500 focus:outline-none"
          />
        </div>
        <select
          value={txType}
          onChange={(e) => {
            setTxType(e.target.value as PaymentTransactionType | '');
            setPage(0);
          }}
          className="rounded-md border border-slate-300 bg-white px-2.5 py-1.5 text-sm text-slate-700"
        >
          <option value="">All Types</option>
          {TX_TYPES.map((t) => (
            <option key={t} value={t}>
              {t}
            </option>
          ))}
        </select>
        <select
          value={txStatus}
          onChange={(e) => {
            setTxStatus(e.target.value as PaymentTransactionStatus | '');
            setPage(0);
          }}
          className="rounded-md border border-slate-300 bg-white px-2.5 py-1.5 text-sm text-slate-700"
        >
          <option value="">All Outcomes</option>
          <option value="SUCCEEDED">SUCCEEDED</option>
          <option value="FAILED">FAILED</option>
        </select>
      </div>

      {loading && !data ? (
        <LoadingState title="Loading Transaction Ledger..." description="Querying immutable financial records..." />
      ) : error ? (
        <ErrorState title="Transaction ledger unavailable" message={error} onRetry={() => void load()} />
      ) : !data || data.content.length === 0 ? (
        <div className="rounded-lg border border-dashed border-slate-200 bg-slate-50/70 p-8 text-center text-xs text-slate-500">
          No payment transactions recorded for the selected filters.
        </div>
      ) : (
        <>
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
              <thead className="bg-slate-50 text-xs font-semibold uppercase tracking-wide text-slate-500">
                <tr>
                  <th className="px-3 py-2.5">TX Reference</th>
                  <th className="px-3 py-2.5">Payment / Order</th>
                  <th className="px-3 py-2.5">Type</th>
                  <th className="px-3 py-2.5">Status</th>
                  <th className="px-3 py-2.5 text-right">Amount</th>
                  <th className="px-3 py-2.5">Provider Ref</th>
                  <th className="px-3 py-2.5">Actor / Time</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 bg-white">
                {data.content.map((tx) => (
                  <tr key={tx.id}>
                    <td className="px-3 py-2.5 font-mono text-xs font-semibold text-slate-900">
                      {tx.transactionReference}
                    </td>
                    <td className="px-3 py-2.5 font-mono text-xs">
                      <Link to={`/payments/${tx.paymentId}`} className="font-semibold text-blue-700 hover:underline">
                        {tx.paymentNumber}
                      </Link>
                      <div className="text-[11px] text-slate-500">
                        <Link to={`/orders/${tx.orderId}`} className="hover:underline">
                          {tx.orderNumber}
                        </Link>
                      </div>
                    </td>
                    <td className="px-3 py-2.5"><PaymentStatusBadge status={tx.transactionType} /></td>
                    <td className="px-3 py-2.5">
                      <PaymentStatusBadge status={tx.status} />
                      {tx.failureReason && (
                        <div className="mt-0.5 max-w-[200px] truncate text-[11px] text-rose-600" title={tx.failureReason}>
                          {tx.failureReason}
                        </div>
                      )}
                    </td>
                    <td className="px-3 py-2.5 text-right font-mono text-xs font-semibold text-slate-900">
                      {tx.currency} {Number(tx.amount).toFixed(2)}
                    </td>
                    <td className="px-3 py-2.5 font-mono text-xs text-slate-600">
                      <div>{tx.providerTransactionRef ?? '—'}</div>
                      <div className="text-[11px] text-slate-400">{tx.providerResponseCode ?? ''}</div>
                    </td>
                    <td className="px-3 py-2.5 text-xs text-slate-600">
                      <div>{tx.actorEmail ?? tx.actorUserId ?? 'SYSTEM'}</div>
                      <div className="text-[11px] text-slate-400">{new Date(tx.occurredAt).toLocaleString()}</div>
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
