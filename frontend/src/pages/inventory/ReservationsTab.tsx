import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { CheckCircle2, Lock, Plus, RefreshCw, Search, ShieldAlert, Unlock } from 'lucide-react';
import { canMutateReservations } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import {
  confirmReservation,
  fetchProducts,
  fetchReservations,
  fetchWarehouses,
  releaseReservation,
  reserveStock,
} from '../../services/inventoryApi';
import { ApiClientError } from '../../services/platformApi';
import type { ProductItem, ReservationStatus, StockReservationItem, WarehouseItem } from '../../types/inventory';
import { ConfirmDialog } from '../../components/inventory/ConfirmDialog';
import { PaginationControls } from '../../components/inventory/PaginationControls';
import { Card } from '../../components/ui/Card';
import { DataTable, type DataColumn } from '../../components/ui/DataTable';
import { ErrorState } from '../../components/ui/ErrorState';
import { LoadingState } from '../../components/ui/LoadingState';
import { StatusBadge } from '../../components/ui/StatusBadge';

interface ReservationsTabProps {
  onInventoryChanged: () => void;
}

export function ReservationsTab({ onInventoryChanged }: ReservationsTabProps) {
  const { user } = useAuth();
  const canReserve = canMutateReservations(user?.roles);

  const [rows, setRows] = useState<StockReservationItem[]>([]);
  const [products, setProducts] = useState<ProductItem[]>([]);
  const [warehouses, setWarehouses] = useState<WarehouseItem[]>([]);
  const [statusFilter, setStatusFilter] = useState<string>('');
  const [search, setSearch] = useState('');
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(1);
  const [totalElements, setTotalElements] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [actionSuccess, setActionSuccess] = useState<string | null>(null);

  const [showCreate, setShowCreate] = useState(false);
  const [productId, setProductId] = useState('');
  const [warehouseId, setWarehouseId] = useState('');
  const [quantity, setQuantity] = useState('5');
  const [ttlMinutes, setTtlMinutes] = useState('15');
  const [orderReference, setOrderReference] = useState('');
  const [idempotencyKey, setIdempotencyKey] = useState('');
  const [saving, setSaving] = useState(false);

  const [pendingAction, setPendingAction] = useState<{
    type: 'confirm' | 'release';
    reservation: StockReservationItem;
  } | null>(null);
  const [actionBusy, setActionBusy] = useState(false);

  const loadData = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [resList, prodRes, whRes] = await Promise.all([
        fetchReservations({
          status: statusFilter ? (statusFilter as ReservationStatus) : undefined,
          search: search || undefined,
          page,
          size: 10,
          sortBy: 'createdAt',
          sortDir: 'desc',
        }),
        fetchProducts({ active: true, page: 0, size: 100, sortBy: 'sku', sortDir: 'asc' }),
        fetchWarehouses({ status: 'ACTIVE', page: 0, size: 100, sortBy: 'code', sortDir: 'asc' }),
      ]);
      setRows(resList.data?.content ?? []);
      setTotalPages(resList.data?.totalPages ?? 1);
      setTotalElements(resList.data?.totalElements ?? 0);
      const pList = prodRes.data?.content ?? [];
      const wList = whRes.data?.content ?? [];
      setProducts(pList);
      setWarehouses(wList);
      if (pList.length > 0 && !productId) setProductId(pList[0].id);
      if (wList.length > 0 && !warehouseId) setWarehouseId(wList[0].id);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Failed to load stock reservations.');
    } finally {
      setLoading(false);
    }
  }, [page, productId, search, statusFilter, warehouseId]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const openCreateModal = () => {
    setIdempotencyKey(`res-${crypto.randomUUID().slice(0, 12)}`);
    setOrderReference('');
    setQuantity('5');
    setTtlMinutes('15');
    setActionError(null);
    setShowCreate(true);
  };

  const handleCreateReservation = async (e: FormEvent) => {
    e.preventDefault();
    setActionError(null);
    setActionSuccess(null);
    const qty = Number(quantity);
    const ttl = Number(ttlMinutes);
    if (!Number.isInteger(qty) || qty <= 0) {
      setActionError('Quantity must be positive.');
      return;
    }
    if (!Number.isInteger(ttl) || ttl < 1 || ttl > 1440) {
      setActionError('TTL must be between 1 and 1440 minutes.');
      return;
    }

    setSaving(true);
    try {
      const res = await reserveStock({
        productId,
        warehouseId,
        quantity: qty,
        idempotencyKey: idempotencyKey.trim(),
        orderReference: orderReference.trim() || undefined,
        ttlMinutes: ttl,
      });
      setActionSuccess(`Reservation ${res.data?.idempotencyKey ?? idempotencyKey} active (${res.data?.status}).`);
      setShowCreate(false);
      await loadData();
      onInventoryChanged();
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err.message : 'Unable to create stock reservation.');
    } finally {
      setSaving(false);
    }
  };

  const executeLifecycleAction = async () => {
    if (!pendingAction) return;
    setActionBusy(true);
    setActionError(null);
    setActionSuccess(null);
    try {
      if (pendingAction.type === 'confirm') {
        await confirmReservation(pendingAction.reservation.id, 'Confirmed via Operations Console');
        setActionSuccess(`Reservation ${pendingAction.reservation.idempotencyKey} CONFIRMED and on-hand deducted.`);
      } else {
        await releaseReservation(pendingAction.reservation.id, 'Released via Operations Console');
        setActionSuccess(`Reservation ${pendingAction.reservation.idempotencyKey} RELEASED back to available stock.`);
      }
      setPendingAction(null);
      await loadData();
      onInventoryChanged();
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err.message : 'Reservation transition failed.');
      setPendingAction(null);
    } finally {
      setActionBusy(false);
    }
  };

  const badgeForStatus = (status: ReservationStatus) => {
    if (status === 'CONFIRMED') return 'UP' as const;
    if (status === 'RESERVED') return 'ACTIVE' as const;
    if (status === 'RELEASED') return 'PLANNED' as const;
    return 'OFFLINE' as const;
  };

  const columns: DataColumn<StockReservationItem>[] = [
    {
      key: 'idempotencyKey',
      header: 'Reservation Key / Order Ref',
      render: (r) => (
        <div>
          <p className="font-mono text-xs font-semibold text-slate-900">{r.idempotencyKey}</p>
          <p className="text-xs text-slate-500">{r.orderReference ? `Ref: ${r.orderReference}` : 'Manual Allocation'}</p>
        </div>
      ),
    },
    {
      key: 'sku',
      header: 'SKU & Warehouse',
      render: (r) => (
        <div>
          <p className="font-mono text-xs font-semibold text-slate-800">
            {r.sku} @ {r.warehouseCode}
          </p>
          <p className="text-xs text-slate-500">{r.productName}</p>
        </div>
      ),
    },
    {
      key: 'qty',
      header: 'Qty',
      align: 'right',
      render: (r) => <span className="font-mono text-xs font-semibold tabular-nums">{r.quantity}</span>,
    },
    {
      key: 'status',
      header: 'Status',
      render: (r) => <StatusBadge status={badgeForStatus(r.status)} label={r.status} />,
    },
    {
      key: 'expiresAt',
      header: 'Expires At',
      render: (r) => (
        <span className="font-mono text-xs text-slate-600">{new Date(r.expiresAt).toLocaleString()}</span>
      ),
    },
    {
      key: 'actions',
      header: 'Lifecycle Actions',
      align: 'right',
      render: (r) =>
        canReserve && r.status === 'RESERVED' ? (
          <div className="flex justify-end gap-1.5">
            <button
              type="button"
              onClick={() => setPendingAction({ type: 'confirm', reservation: r })}
              className="inline-flex items-center gap-1 rounded border border-emerald-200 bg-emerald-50 px-2 py-1 text-xs font-medium text-emerald-700 hover:bg-emerald-100"
            >
              <CheckCircle2 className="h-3.5 w-3.5" />
              Confirm
            </button>
            <button
              type="button"
              onClick={() => setPendingAction({ type: 'release', reservation: r })}
              className="inline-flex items-center gap-1 rounded border border-rose-200 bg-rose-50 px-2 py-1 text-xs font-medium text-rose-700 hover:bg-rose-100"
            >
              <Unlock className="h-3.5 w-3.5" />
              Release
            </button>
          </div>
        ) : (
          <span className="text-xs text-slate-400">{r.status === 'RESERVED' ? 'Read-only' : r.status}</span>
        ),
    },
  ];

  return (
    <div className="space-y-4">
      {actionError && (
        <div className="flex items-center gap-2 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-sm text-rose-700">
          <ShieldAlert className="h-4 w-4 shrink-0" />
          <span>{actionError}</span>
        </div>
      )}
      {actionSuccess && (
        <div className="rounded-md border border-emerald-200 bg-emerald-50 px-3 py-2 text-sm text-emerald-700">
          {actionSuccess}
        </div>
      )}

      <Card
        title="Idempotent Stock Reservations"
        subtitle="Explicit warehouse allocation using PostgreSQL PESSIMISTIC_WRITE locks and a 60-second automated TTL expiration sweep."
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
                placeholder="Key, order ref, SKU..."
                className="rounded-md border border-slate-300 py-1.5 pl-8 pr-2.5 text-xs"
              />
            </div>
            <select
              value={statusFilter}
              onChange={(e) => {
                setStatusFilter(e.target.value);
                setPage(0);
              }}
              className="rounded-md border border-slate-300 px-2.5 py-1.5 text-xs"
            >
              <option value="">All Statuses</option>
              <option value="RESERVED">RESERVED</option>
              <option value="CONFIRMED">CONFIRMED</option>
              <option value="RELEASED">RELEASED</option>
              <option value="EXPIRED">EXPIRED</option>
            </select>
            <button
              type="button"
              onClick={() => void loadData()}
              className="inline-flex items-center gap-1 rounded-md border border-slate-300 bg-white px-2.5 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              Refresh
            </button>
            {canReserve && (
              <button
                type="button"
                onClick={openCreateModal}
                className="inline-flex items-center gap-1.5 rounded-md bg-blue-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-blue-700"
              >
                <Plus className="h-3.5 w-3.5" />
                Reserve Stock
              </button>
            )}
          </div>
        }
      >
        {loading ? (
          <LoadingState title="Loading stock reservations..." description="Querying reservation holds and expirations..." />
        ) : error ? (
          <ErrorState title="Unable to Load Reservations" message={error} onRetry={() => void loadData()} />
        ) : (
          <>
            <DataTable
              columns={columns}
              rows={rows}
              getRowKey={(r) => r.id}
              emptyMessage="No stock reservations found."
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

      {showCreate && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 px-4">
          <div className="w-full max-w-lg rounded-xl border border-slate-200 bg-white p-5 shadow-xl">
            <div className="flex items-center gap-2">
              <Lock className="h-5 w-5 text-blue-600" />
              <h2 className="text-base font-semibold text-slate-900">Reserve Warehouse Inventory</h2>
            </div>
            <form onSubmit={(e) => void handleCreateReservation(e)} className="mt-4 space-y-3">
              <div>
                <label className="block text-xs font-medium text-slate-700">Active Product</label>
                <select
                  required
                  value={productId}
                  onChange={(e) => setProductId(e.target.value)}
                  className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm"
                >
                  <option value="">Select product...</option>
                  {products.map((p) => (
                    <option key={p.id} value={p.id}>
                      {p.sku} — {p.name}
                    </option>
                  ))}
                </select>
              </div>
              <div>
                <label className="block text-xs font-medium text-slate-700">Explicit Warehouse</label>
                <select
                  required
                  value={warehouseId}
                  onChange={(e) => setWarehouseId(e.target.value)}
                  className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm"
                >
                  <option value="">Select active warehouse...</option>
                  {warehouses.map((w) => (
                    <option key={w.id} value={w.id}>
                      {w.code} — {w.name}
                    </option>
                  ))}
                </select>
              </div>
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <div>
                  <label className="block text-xs font-medium text-slate-700">Quantity</label>
                  <input
                    required
                    type="number"
                    min={1}
                    value={quantity}
                    onChange={(e) => setQuantity(e.target.value)}
                    className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm"
                  />
                </div>
                <div>
                  <label className="block text-xs font-medium text-slate-700">TTL (Minutes)</label>
                  <input
                    required
                    type="number"
                    min={1}
                    max={1440}
                    value={ttlMinutes}
                    onChange={(e) => setTtlMinutes(e.target.value)}
                    className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm"
                  />
                </div>
              </div>
              <div>
                <label className="block text-xs font-medium text-slate-700">Idempotency Key</label>
                <input
                  required
                  value={idempotencyKey}
                  onChange={(e) => setIdempotencyKey(e.target.value)}
                  className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 font-mono text-sm"
                />
              </div>
              <div>
                <label className="block text-xs font-medium text-slate-700">Order Reference (Optional)</label>
                <input
                  value={orderReference}
                  onChange={(e) => setOrderReference(e.target.value)}
                  placeholder="ORD-2026-1001"
                  className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 font-mono text-sm"
                />
              </div>
              <div className="flex justify-end gap-2 pt-3">
                <button
                  type="button"
                  onClick={() => setShowCreate(false)}
                  className="rounded-md border border-slate-300 px-3 py-1.5 text-sm text-slate-700 hover:bg-slate-50"
                >
                  Cancel
                </button>
                <button
                  type="submit"
                  disabled={saving}
                  className="rounded-md bg-blue-600 px-3 py-1.5 text-sm font-medium text-white hover:bg-blue-700 disabled:opacity-50"
                >
                  {saving ? 'Locking & Reserving...' : 'Create Reservation'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      <ConfirmDialog
        open={pendingAction !== null}
        title={pendingAction?.type === 'confirm' ? 'Confirm Stock Reservation' : 'Release Stock Reservation'}
        description={
          pendingAction?.type === 'confirm'
            ? `Confirm reservation ${pendingAction?.reservation.idempotencyKey ?? ''} (${pendingAction?.reservation.quantity ?? 0} units of ${pendingAction?.reservation.sku ?? ''}). This permanently deducts on-hand and reserved stock.`
            : `Release reservation ${pendingAction?.reservation.idempotencyKey ?? ''} (${pendingAction?.reservation.quantity ?? 0} units of ${pendingAction?.reservation.sku ?? ''}) back to available stock.`
        }
        confirmLabel={pendingAction?.type === 'confirm' ? 'Confirm Deduction' : 'Release Stock'}
        tone={pendingAction?.type === 'release' ? 'danger' : 'primary'}
        busy={actionBusy}
        onCancel={() => setPendingAction(null)}
        onConfirm={() => void executeLifecycleAction()}
      />
    </div>
  );
}
