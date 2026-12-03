import { useCallback, useEffect, useState } from 'react';
import { RefreshCw, Search } from 'lucide-react';
import { fetchInventoryStock, fetchWarehouses } from '../../services/inventoryApi';
import { ApiClientError } from '../../services/platformApi';
import type { InventoryStockItem, WarehouseItem } from '../../types/inventory';
import { PaginationControls } from '../../components/inventory/PaginationControls';
import { Card } from '../../components/ui/Card';
import { DataTable, type DataColumn } from '../../components/ui/DataTable';
import { ErrorState } from '../../components/ui/ErrorState';
import { LoadingState } from '../../components/ui/LoadingState';
import { StatusBadge } from '../../components/ui/StatusBadge';

export function InventoryStockTab() {
  const [rows, setRows] = useState<InventoryStockItem[]>([]);
  const [warehouses, setWarehouses] = useState<WarehouseItem[]>([]);
  const [warehouseId, setWarehouseId] = useState('');
  const [search, setSearch] = useState('');
  const [lowStockOnly, setLowStockOnly] = useState(false);
  const [outOfStockOnly, setOutOfStockOnly] = useState(false);
  const [sortBy, setSortBy] = useState('availableQuantity');
  const [sortDir, setSortDir] = useState<'asc' | 'desc'>('asc');
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(1);
  const [totalElements, setTotalElements] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadData = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [stockRes, whRes] = await Promise.all([
        fetchInventoryStock({
          warehouseId: warehouseId || undefined,
          search: search || undefined,
          lowStockOnly,
          outOfStockOnly,
          page,
          size: 10,
          sortBy,
          sortDir,
        }),
        fetchWarehouses({ page: 0, size: 100, sortBy: 'code', sortDir: 'asc' }),
      ]);
      setRows(stockRes.data?.content ?? []);
      setTotalPages(stockRes.data?.totalPages ?? 1);
      setTotalElements(stockRes.data?.totalElements ?? 0);
      setWarehouses(whRes.data?.content ?? []);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Failed to load stock balances.');
    } finally {
      setLoading(false);
    }
  }, [lowStockOnly, outOfStockOnly, page, search, sortBy, sortDir, warehouseId]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const columns: DataColumn<InventoryStockItem>[] = [
    {
      key: 'product',
      header: 'SKU & Product',
      render: (s) => (
        <div>
          <p className="font-mono text-xs font-semibold text-slate-900">{s.sku}</p>
          <p className="font-medium text-slate-800">{s.productName}</p>
          <p className="text-xs text-slate-500">{s.categoryName}</p>
        </div>
      ),
    },
    {
      key: 'warehouse',
      header: 'Warehouse',
      render: (s) => (
        <div>
          <p className="font-mono text-xs font-semibold text-slate-800">{s.warehouseCode}</p>
          <p className="text-xs text-slate-500">{s.warehouseName}</p>
        </div>
      ),
    },
    {
      key: 'onHand',
      header: 'On Hand',
      align: 'right',
      render: (s) => <span className="font-mono text-xs tabular-nums text-slate-900">{s.onHandQuantity}</span>,
    },
    {
      key: 'reserved',
      header: 'Reserved',
      align: 'right',
      render: (s) => <span className="font-mono text-xs tabular-nums text-amber-700">{s.reservedQuantity}</span>,
    },
    {
      key: 'available',
      header: 'Available',
      align: 'right',
      render: (s) => (
        <span className="font-mono text-xs font-semibold tabular-nums text-emerald-700">{s.availableQuantity}</span>
      ),
    },
    {
      key: 'threshold',
      header: 'Reorder / Status',
      render: (s) => (
        <div className="flex flex-col gap-1">
          {s.outOfStock ? (
            <StatusBadge status="OFFLINE" label="OUT OF STOCK" />
          ) : s.lowStock ? (
            <StatusBadge status="DEGRADED" label="LOW STOCK" />
          ) : (
            <StatusBadge status="UP" label="IN STOCK" />
          )}
          <span className="text-xs text-slate-500">Threshold: {s.reorderThreshold}</span>
        </div>
      ),
    },
  ];

  return (
    <Card
      title="Multi-Warehouse Stock Balances"
      subtitle="Strict database invariant enforced on every transaction: available = on-hand - reserved."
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
              placeholder="Search SKU, product, warehouse..."
              className="rounded-md border border-slate-300 py-1.5 pl-8 pr-2.5 text-xs"
            />
          </div>
          <select
            value={warehouseId}
            onChange={(e) => {
              setWarehouseId(e.target.value);
              setPage(0);
            }}
            className="rounded-md border border-slate-300 px-2.5 py-1.5 text-xs"
          >
            <option value="">All Warehouses</option>
            {warehouses.map((w) => (
              <option key={w.id} value={w.id}>
                {w.code} — {w.name}
              </option>
            ))}
          </select>
          <select
            value={`${sortBy}:${sortDir}`}
            onChange={(e) => {
              const [field, dir] = e.target.value.split(':');
              setSortBy(field);
              setSortDir(dir === 'desc' ? 'desc' : 'asc');
              setPage(0);
            }}
            className="rounded-md border border-slate-300 px-2.5 py-1.5 text-xs"
          >
            <option value="availableQuantity:asc">Available (Low → High)</option>
            <option value="availableQuantity:desc">Available (High → Low)</option>
            <option value="onHandQuantity:desc">On Hand (High → Low)</option>
            <option value="reservedQuantity:desc">Reserved (High → Low)</option>
          </select>
          <label className="inline-flex items-center gap-1.5 text-xs text-slate-700">
            <input
              type="checkbox"
              checked={lowStockOnly}
              onChange={(e) => {
                setLowStockOnly(e.target.checked);
                if (e.target.checked) setOutOfStockOnly(false);
                setPage(0);
              }}
            />
            Low-stock
          </label>
          <label className="inline-flex items-center gap-1.5 text-xs text-slate-700">
            <input
              type="checkbox"
              checked={outOfStockOnly}
              onChange={(e) => {
                setOutOfStockOnly(e.target.checked);
                if (e.target.checked) setLowStockOnly(false);
                setPage(0);
              }}
            />
            Out-of-stock
          </label>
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
        <LoadingState title="Loading inventory balances..." description="Querying stock positions across warehouses..." />
      ) : error ? (
        <ErrorState title="Unable to Load Stock Balances" message={error} onRetry={() => void loadData()} />
      ) : (
        <>
          <DataTable
            columns={columns}
            rows={rows}
            getRowKey={(r) => r.id}
            emptyMessage="No stock balances match the selected filters."
          />
          <PaginationControls
            page={page}
            totalPages={totalPages}
            totalElements={totalElements}
            size={10}
            onPageChange={setPage}
          />
        </>
      )}
    </Card>
  );
}
