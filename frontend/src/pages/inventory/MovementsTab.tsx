import { useCallback, useEffect, useState } from 'react';
import { RefreshCw, Search } from 'lucide-react';
import { fetchStockMovements } from '../../services/inventoryApi';
import { ApiClientError } from '../../services/platformApi';
import type { MovementType, StockMovementItem } from '../../types/inventory';
import { PaginationControls } from '../../components/inventory/PaginationControls';
import { Card } from '../../components/ui/Card';
import { DataTable, type DataColumn } from '../../components/ui/DataTable';
import { ErrorState } from '../../components/ui/ErrorState';
import { LoadingState } from '../../components/ui/LoadingState';
import { StatusBadge } from '../../components/ui/StatusBadge';

export function MovementsTab() {
  const [rows, setRows] = useState<StockMovementItem[]>([]);
  const [movementType, setMovementType] = useState<string>('');
  const [search, setSearch] = useState('');
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(1);
  const [totalElements, setTotalElements] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadData = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await fetchStockMovements({
        movementType: movementType ? (movementType as MovementType) : undefined,
        search: search || undefined,
        page,
        size: 12,
        sortDir: 'desc',
      });
      setRows(res.data?.content ?? []);
      setTotalPages(res.data?.totalPages ?? 1);
      setTotalElements(res.data?.totalElements ?? 0);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Failed to load stock movement history.');
    } finally {
      setLoading(false);
    }
  }, [movementType, page, search]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const badgeForMovement = (type: MovementType) => {
    if (type === 'RECEIVE' || type === 'TRANSFER_IN' || type === 'ADJUSTMENT_IN' || type === 'RELEASE' || type === 'EXPIRE') {
      return 'UP' as const;
    }
    if (type === 'RESERVE') return 'ACTIVE' as const;
    if (type === 'CONFIRM') return 'DEGRADED' as const;
    return 'OFFLINE' as const;
  };

  const columns: DataColumn<StockMovementItem>[] = [
    {
      key: 'timestamp',
      header: 'Timestamp',
      render: (m) => (
        <span className="font-mono text-xs text-slate-600">{new Date(m.createdAt).toLocaleString()}</span>
      ),
    },
    {
      key: 'type',
      header: 'Movement',
      render: (m) => <StatusBadge status={badgeForMovement(m.movementType)} label={m.movementType} />,
    },
    {
      key: 'product',
      header: 'Product / Warehouse',
      render: (m) => (
        <div>
          <p className="font-mono text-xs font-semibold text-slate-900">
            {m.sku} @ {m.warehouseCode}
            {m.relatedWarehouseCode ? ` (↔ ${m.relatedWarehouseCode})` : ''}
          </p>
          <p className="text-xs text-slate-500">{m.productName}</p>
        </div>
      ),
    },
    {
      key: 'delta',
      header: 'Delta',
      align: 'right',
      render: (m) => (
        <span className={`font-mono text-xs font-semibold tabular-nums ${m.quantityDelta >= 0 ? 'text-emerald-700' : 'text-rose-700'}`}>
          {m.quantityDelta >= 0 ? `+${m.quantityDelta}` : m.quantityDelta}
        </span>
      ),
    },
    {
      key: 'after',
      header: 'Balance After (OH / Res / Avail)',
      align: 'right',
      render: (m) => (
        <span className="font-mono text-xs tabular-nums text-slate-700">
          {m.onHandAfter} / {m.reservedAfter} / {m.availableAfter}
        </span>
      ),
    },
    {
      key: 'actor',
      header: 'Actor & Reason',
      render: (m) => (
        <div className="max-w-xs">
          <p className="truncate text-xs font-medium text-slate-800">{m.actorEmail ?? m.actorUserId ?? 'SYSTEM'}</p>
          <p className="truncate text-xs text-slate-500">{m.reason ?? m.referenceCode ?? '—'}</p>
        </div>
      ),
    },
  ];

  return (
    <Card
      title="Immutable Stock Movement Ledger"
      subtitle="Append-only PostgreSQL audit history attributing every stock change to an authenticated actor and correlation ID."
      action={
        <div className="flex flex-wrap items-center gap-2">
          <div className="relative">
            <Search className="pointer-events-none absolute left-2.5 top-2 h-3.5 w-3.5 text-slate-400" />
            <input
              type="text"
              value={search}
              onChange={(e) => {
                setSearch(e.target.value);
                setPage(0);
              }}
              placeholder="SKU, warehouse, ref, actor..."
              className="rounded-md border border-slate-300 py-1.5 pl-8 pr-2.5 text-xs"
            />
          </div>
          <select
            value={movementType}
            onChange={(e) => {
              setMovementType(e.target.value);
              setPage(0);
            }}
            className="rounded-md border border-slate-300 px-2.5 py-1.5 text-xs"
          >
            <option value="">All Movement Types</option>
            <option value="RECEIVE">RECEIVE</option>
            <option value="ADJUSTMENT_IN">ADJUSTMENT_IN</option>
            <option value="ADJUSTMENT_OUT">ADJUSTMENT_OUT</option>
            <option value="TRANSFER_OUT">TRANSFER_OUT</option>
            <option value="TRANSFER_IN">TRANSFER_IN</option>
            <option value="RESERVE">RESERVE</option>
            <option value="CONFIRM">CONFIRM</option>
            <option value="RELEASE">RELEASE</option>
            <option value="EXPIRE">EXPIRE</option>
          </select>
          <button
            type="button"
            onClick={() => void loadData()}
            className="inline-flex items-center gap-1 rounded-md border border-slate-300 bg-white px-2.5 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
          >
            <RefreshCw className="h-3.5 w-3.5" />
            Refresh
          </button>
        </div>
      }
    >
      {loading ? (
        <LoadingState title="Loading movement ledger..." description="Querying immutable movement history..." />
      ) : error ? (
        <ErrorState title="Unable to Load Movement History" message={error} onRetry={() => void loadData()} />
      ) : (
        <>
          <DataTable
            columns={columns}
            rows={rows}
            getRowKey={(m) => m.id}
            emptyMessage="No stock movements recorded yet."
          />
          <PaginationControls
            page={page}
            totalPages={totalPages}
            totalElements={totalElements}
            size={12}
            onPageChange={setPage}
          />
        </>
      )}
    </Card>
  );
}
