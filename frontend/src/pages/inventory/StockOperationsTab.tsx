import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { ArrowRightLeft, PackagePlus, ShieldAlert, SlidersHorizontal } from 'lucide-react';
import { canMutateInventory } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import {
  adjustStock,
  fetchProducts,
  fetchWarehouses,
  receiveStock,
  transferStock,
} from '../../services/inventoryApi';
import { ApiClientError } from '../../services/platformApi';
import type { InventoryStockItem, ProductItem, StockTransferResult, WarehouseItem } from '../../types/inventory';
import { ConfirmDialog } from '../../components/inventory/ConfirmDialog';
import { Card } from '../../components/ui/Card';
import { LoadingState } from '../../components/ui/LoadingState';

interface StockOperationsTabProps {
  mode: 'receive' | 'adjust' | 'transfer';
  onInventoryChanged: () => void;
}

export function StockOperationsTab({ mode, onInventoryChanged }: StockOperationsTabProps) {
  const { user } = useAuth();
  const canEdit = canMutateInventory(user?.roles);

  const [products, setProducts] = useState<ProductItem[]>([]);
  const [warehouses, setWarehouses] = useState<WarehouseItem[]>([]);
  const [loading, setLoading] = useState(true);

  const [productId, setProductId] = useState('');
  const [warehouseId, setWarehouseId] = useState('');
  const [targetWarehouseId, setTargetWarehouseId] = useState('');
  const [quantity, setQuantity] = useState('10');
  const [direction, setDirection] = useState<'INCREASE' | 'DECREASE'>('INCREASE');
  const [reason, setReason] = useState('');
  const [referenceCode, setReferenceCode] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [resultStock, setResultStock] = useState<InventoryStockItem | null>(null);
  const [transferResult, setTransferResult] = useState<StockTransferResult | null>(null);

  const loadLookups = useCallback(async () => {
    setLoading(true);
    try {
      const [prodRes, whRes] = await Promise.all([
        fetchProducts({ active: true, page: 0, size: 100, sortBy: 'sku', sortDir: 'asc' }),
        fetchWarehouses({ page: 0, size: 100, sortBy: 'code', sortDir: 'asc' }),
      ]);
      const pList = prodRes.data?.content ?? [];
      const wList = whRes.data?.content ?? [];
      setProducts(pList);
      setWarehouses(wList);
      if (pList.length > 0 && !productId) setProductId(pList[0].id);
      if (wList.length > 0 && !warehouseId) setWarehouseId(wList[0].id);
      if (wList.length > 1 && !targetWarehouseId) setTargetWarehouseId(wList[1].id);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Unable to load products and warehouses.');
    } finally {
      setLoading(false);
    }
  }, [productId, targetWarehouseId, warehouseId]);

  useEffect(() => {
    void loadLookups();
  }, [loadLookups]);

  useEffect(() => {
    setError(null);
    setResultStock(null);
    setTransferResult(null);
  }, [mode]);

  const executeOperation = async () => {
    setError(null);
    setResultStock(null);
    setTransferResult(null);

    const qtyNum = Number(quantity);
    if (!Number.isInteger(qtyNum) || qtyNum <= 0) {
      setError('Quantity must be a positive integer.');
      return;
    }
    if (!reason.trim()) {
      setError('Operational reason is required.');
      return;
    }

    setSubmitting(true);
    try {
      if (mode === 'receive') {
        const res = await receiveStock({
          productId,
          warehouseId,
          quantity: qtyNum,
          reason: reason.trim(),
          referenceCode: referenceCode.trim() || undefined,
        });
        setResultStock(res.data ?? null);
      } else if (mode === 'adjust') {
        const delta = direction === 'INCREASE' ? qtyNum : -qtyNum;
        const res = await adjustStock({
          productId,
          warehouseId,
          quantityDelta: delta,
          reason: reason.trim(),
          referenceCode: referenceCode.trim() || undefined,
        });
        setResultStock(res.data ?? null);
      } else {
        if (warehouseId === targetWarehouseId) {
          setError('Source and target warehouses must differ.');
          setSubmitting(false);
          setConfirmOpen(false);
          return;
        }
        const res = await transferStock({
          productId,
          sourceWarehouseId: warehouseId,
          targetWarehouseId,
          quantity: qtyNum,
          reason: reason.trim(),
          referenceCode: referenceCode.trim() || undefined,
        });
        setTransferResult(res.data ?? null);
      }
      setReason('');
      setReferenceCode('');
      setConfirmOpen(false);
      onInventoryChanged();
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Operation failed.');
      setConfirmOpen(false);
    } finally {
      setSubmitting(false);
    }
  };

  const handleSubmit = (e: FormEvent) => {
    e.preventDefault();
    if (mode === 'transfer' || (mode === 'adjust' && direction === 'DECREASE')) {
      setConfirmOpen(true);
      return;
    }
    void executeOperation();
  };

  if (loading) {
    return <LoadingState title="Loading inventory catalog and warehouse options..." description="Fetching active SKUs and warehouses..." />;
  }

  const titleMap = {
    receive: 'Receive Inventory Stock',
    adjust: 'Inventory Stock Adjustment',
    transfer: 'Atomic Warehouse Stock Transfer',
  };

  const iconMap = {
    receive: <PackagePlus className="h-5 w-5 text-emerald-600" />,
    adjust: <SlidersHorizontal className="h-5 w-5 text-blue-600" />,
    transfer: <ArrowRightLeft className="h-5 w-5 text-indigo-600" />,
  };

  return (
    <div className="space-y-4">
      {!canEdit && (
        <div className="rounded-md border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-800">
          Read-only RBAC mode: ADMIN or INVENTORY_MANAGER role is required to submit receiving, adjustments, or transfers.
        </div>
      )}
      {error && (
        <div className="flex items-center gap-2 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-sm text-rose-700">
          <ShieldAlert className="h-4 w-4 shrink-0" />
          <span>{error}</span>
        </div>
      )}

      <Card
        title={titleMap[mode]}
        subtitle="Executes inside a PostgreSQL row-locked ACID transaction and records an actor-attributed StockMovement."
        action={iconMap[mode]}
      >
        <form onSubmit={handleSubmit} className="grid grid-cols-1 gap-4 md:grid-cols-2">
          <div>
            <label htmlFor="stock-product" className="block text-xs font-medium text-slate-700">Active Product (SKU)</label>
            <select
              id="stock-product"
              required
              disabled={!canEdit}
              value={productId}
              onChange={(e) => setProductId(e.target.value)}
              className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm disabled:bg-slate-100"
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
            <label htmlFor="stock-warehouse" className="block text-xs font-medium text-slate-700">
              {mode === 'transfer' ? 'Source Warehouse' : 'Warehouse'}
            </label>
            <select
              id="stock-warehouse"
              required
              disabled={!canEdit}
              value={warehouseId}
              onChange={(e) => setWarehouseId(e.target.value)}
              className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm disabled:bg-slate-100"
            >
              <option value="">Select warehouse...</option>
              {warehouses.map((w) => (
                <option key={w.id} value={w.id}>
                  {w.code} — {w.name} ({w.status})
                </option>
              ))}
            </select>
          </div>

          {mode === 'transfer' && (
            <div>
              <label className="block text-xs font-medium text-slate-700">Target Warehouse</label>
              <select
                required
                disabled={!canEdit}
                value={targetWarehouseId}
                onChange={(e) => setTargetWarehouseId(e.target.value)}
                className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm disabled:bg-slate-100"
              >
                <option value="">Select target warehouse...</option>
                {warehouses.map((w) => (
                  <option key={w.id} value={w.id}>
                    {w.code} — {w.name} ({w.status})
                  </option>
                ))}
              </select>
            </div>
          )}

          {mode === 'adjust' && (
            <div>
              <label className="block text-xs font-medium text-slate-700">Adjustment Direction</label>
              <select
                disabled={!canEdit}
                value={direction}
                onChange={(e) => setDirection(e.target.value === 'DECREASE' ? 'DECREASE' : 'INCREASE')}
                className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm disabled:bg-slate-100"
              >
                <option value="INCREASE">Positive Adjustment (+ On Hand)</option>
                <option value="DECREASE">Negative Adjustment (- On Hand)</option>
              </select>
            </div>
          )}

          <div>
            <label htmlFor="stock-quantity" className="block text-xs font-medium text-slate-700">Quantity</label>
            <input
              id="stock-quantity"
              required
              disabled={!canEdit}
              type="number"
              min={1}
              value={quantity}
              onChange={(e) => setQuantity(e.target.value)}
              className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm disabled:bg-slate-100"
            />
          </div>

          <div>
            <label className="block text-xs font-medium text-slate-700">Reference Code (Optional)</label>
            <input
              disabled={!canEdit}
              value={referenceCode}
              onChange={(e) => setReferenceCode(e.target.value)}
              placeholder="PO-2026-0041 / CYCLE-CNT-02"
              className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 font-mono text-sm disabled:bg-slate-100"
            />
          </div>

          <div className="md:col-span-2">
            <label htmlFor="stock-reason" className="block text-xs font-medium text-slate-700">Operational Reason</label>
            <input
              id="stock-reason"
              required
              disabled={!canEdit}
              value={reason}
              onChange={(e) => setReason(e.target.value)}
              placeholder="Inbound PO shipment received / Physical cycle count reconciliation"
              className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm disabled:bg-slate-100"
            />
          </div>

          {canEdit && (
            <div className="md:col-span-2 flex justify-end">
              <button
                type="submit"
                disabled={submitting}
                className="rounded-md bg-blue-600 px-4 py-2 text-sm font-medium text-white hover:bg-blue-700 disabled:opacity-50"
              >
                {submitting ? 'Executing Transaction...' : titleMap[mode]}
              </button>
            </div>
          )}
        </form>
      </Card>

      {resultStock && (
        <Card title="Updated Balance Recorded" subtitle={`${resultStock.sku} @ ${resultStock.warehouseCode}`}>
          <div className="grid grid-cols-3 gap-4 text-center">
            <div className="rounded border border-slate-200 bg-slate-50 p-3">
              <p className="text-xs text-slate-500">On Hand</p>
              <p className="mt-1 font-mono text-lg font-semibold text-slate-900">{resultStock.onHandQuantity}</p>
            </div>
            <div className="rounded border border-slate-200 bg-amber-50 p-3">
              <p className="text-xs text-amber-700">Reserved</p>
              <p className="mt-1 font-mono text-lg font-semibold text-amber-800">{resultStock.reservedQuantity}</p>
            </div>
            <div className="rounded border border-slate-200 bg-emerald-50 p-3">
              <p className="text-xs text-emerald-700">Available</p>
              <p className="mt-1 font-mono text-lg font-semibold text-emerald-800">{resultStock.availableQuantity}</p>
            </div>
          </div>
        </Card>
      )}

      {transferResult && (
        <Card
          title={`Transfer Completed (${transferResult.referenceCode ?? ''})`}
          subtitle={`Moved ${transferResult.transferredQuantity} units atomically from ${transferResult.sourceStock.warehouseCode} to ${transferResult.targetStock.warehouseCode}.`}
        >
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <div className="rounded border border-slate-200 p-3 text-xs">
              <p className="font-semibold text-slate-900">Source: {transferResult.sourceStock.warehouseCode}</p>
              <p className="mt-1 font-mono text-slate-700">
                On Hand: {transferResult.sourceStock.onHandQuantity} | Reserved: {transferResult.sourceStock.reservedQuantity} | Available: {transferResult.sourceStock.availableQuantity}
              </p>
            </div>
            <div className="rounded border border-emerald-200 bg-emerald-50/40 p-3 text-xs">
              <p className="font-semibold text-emerald-900">Target: {transferResult.targetStock.warehouseCode}</p>
              <p className="mt-1 font-mono text-emerald-800">
                On Hand: {transferResult.targetStock.onHandQuantity} | Reserved: {transferResult.targetStock.reservedQuantity} | Available: {transferResult.targetStock.availableQuantity}
              </p>
            </div>
          </div>
        </Card>
      )}

      <ConfirmDialog
        open={confirmOpen}
        title={mode === 'transfer' ? 'Confirm Atomic Warehouse Transfer' : 'Confirm Negative Stock Adjustment'}
        description={
          mode === 'transfer'
            ? `Transfer ${quantity} units atomically between selected warehouses. Both warehouse stock rows will be locked in deterministic order.`
            : `Reduce on-hand inventory by ${quantity} units. Database invariants reject any reduction below reserved quantities.`
        }
        confirmLabel="Confirm Execution"
        tone={mode === 'adjust' ? 'danger' : 'primary'}
        busy={submitting}
        onCancel={() => setConfirmOpen(false)}
        onConfirm={() => void executeOperation()}
      />
    </div>
  );
}
