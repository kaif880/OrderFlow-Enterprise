import { useCallback, useEffect, useMemo, useState, type FormEvent } from 'react';
import { Lock, Plus, RefreshCw, ShoppingBag, Trash2 } from 'lucide-react';
import { useNavigate } from 'react-router-dom';
import { Card } from '../../components/ui/Card';
import { LoadingState } from '../../components/ui/LoadingState';
import { canMutateOrders } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import { fetchInventoryStock, fetchProducts, fetchWarehouses } from '../../services/inventoryApi';
import { createOrder, fetchCustomers } from '../../services/orderApi';
import { ApiClientError } from '../../services/platformApi';
import type { InventoryStockItem, ProductItem, WarehouseItem } from '../../types/inventory';
import type { CustomerItem } from '../../types/order';

interface LineDraft {
  key: string;
  productId: string;
  warehouseId: string; // '' means inherit primary warehouse
  quantity: number;
}

function generateIdempotencyKey(): string {
  return `ord-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
}

export function CreateOrderTab({ onChanged }: { onChanged: () => void }) {
  const { user } = useAuth();
  const canEdit = canMutateOrders(user?.roles);
  const navigate = useNavigate();

  const [customers, setCustomers] = useState<CustomerItem[]>([]);
  const [warehouses, setWarehouses] = useState<WarehouseItem[]>([]);
  const [products, setProducts] = useState<ProductItem[]>([]);
  const [stockRows, setStockRows] = useState<InventoryStockItem[]>([]);
  const [loadingCatalog, setLoadingCatalog] = useState(true);
  const [loadError, setLoadError] = useState<string | null>(null);

  const [customerId, setCustomerId] = useState('');
  const [warehouseId, setWarehouseId] = useState('');
  const [idempotencyKey, setIdempotencyKey] = useState(() => generateIdempotencyKey());
  const [notes, setNotes] = useState('');
  const [lines, setLines] = useState<LineDraft[]>([{ key: 'line-1', productId: '', warehouseId: '', quantity: 1 }]);

  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);

  const loadLookups = useCallback(async () => {
    setLoadingCatalog(true);
    setLoadError(null);
    try {
      const [custRes, whRes, prodRes, stockRes] = await Promise.all([
        fetchCustomers({ active: true, page: 0, size: 100, sortBy: 'fullName', sortDir: 'asc' }),
        fetchWarehouses({ status: 'ACTIVE', page: 0, size: 100, sortBy: 'code', sortDir: 'asc' }),
        fetchProducts({ active: true, page: 0, size: 100, sortBy: 'sku', sortDir: 'asc' }),
        fetchInventoryStock({ page: 0, size: 100, sortBy: 'availableQuantity', sortDir: 'desc' }),
      ]);
      const custList = custRes.data?.content ?? [];
      const whList = whRes.data?.content ?? [];
      const prodList = prodRes.data?.content ?? [];
      setCustomers(custList);
      setWarehouses(whList);
      setProducts(prodList);
      setStockRows(stockRes.data?.content ?? []);

      if (custList.length > 0) setCustomerId((prev) => prev || custList[0].id);
      if (whList.length > 0) setWarehouseId((prev) => prev || whList[0].id);
      if (prodList.length > 0) {
        setLines((prev) =>
          prev.map((ln, idx) => (idx === 0 && !ln.productId ? { ...ln, productId: prodList[0].id } : ln))
        );
      }
    } catch (err) {
      setLoadError(err instanceof ApiClientError ? err.message : 'Unable to load catalog or customer references.');
    } finally {
      setLoadingCatalog(false);
    }
  }, []);

  useEffect(() => {
    void loadLookups();
  }, [loadLookups]);

  const productById = useMemo(() => {
    const map = new Map<string, ProductItem>();
    for (const p of products) map.set(p.id, p);
    return map;
  }, [products]);

  const stockLookup = useMemo(() => {
    const map = new Map<string, InventoryStockItem>();
    for (const s of stockRows) map.set(`${s.productId}:${s.warehouseId}`, s);
    return map;
  }, [stockRows]);

  const previewSummary = useMemo(() => {
    let subtotal = 0;
    let currency = 'USD';
    for (const ln of lines) {
      const p = productById.get(ln.productId);
      if (p) {
        currency = p.currency;
        subtotal += Number(p.unitPrice) * Math.max(0, ln.quantity);
      }
    }
    return { subtotal, currency };
  }, [lines, productById]);

  const addLine = () => {
    const usedIds = new Set(
      lines.map((l) => `${l.productId}:${l.warehouseId || warehouseId}`)
    );
    const nextProd = products.find((p) => !usedIds.has(`${p.id}:${warehouseId}`)) ?? products[0];
    setLines((prev) => [
      ...prev,
      {
        key: `line-${Date.now()}-${prev.length + 1}`,
        productId: nextProd?.id ?? '',
        warehouseId: '',
        quantity: 1,
      },
    ]);
  };

  const removeLine = (key: string) => {
    setLines((prev) => (prev.length > 1 ? prev.filter((l) => l.key !== key) : prev));
  };

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (!canEdit) return;
    setSubmitError(null);

    if (!customerId || !warehouseId) {
      setSubmitError('Select both an active customer and a primary fulfillment warehouse.');
      return;
    }

    const seenPairs = new Set<string>();
    for (const ln of lines) {
      if (!ln.productId) {
        setSubmitError('Select a product SKU for every line item.');
        return;
      }
      if (!Number.isInteger(ln.quantity) || ln.quantity <= 0) {
        setSubmitError('Every item quantity must be a positive whole number.');
        return;
      }
      const effWh = ln.warehouseId || warehouseId;
      const pair = `${ln.productId}:${effWh}`;
      if (seenPairs.has(pair)) {
        setSubmitError('Duplicate SKU + Warehouse line detected. Combine quantities onto one line.');
        return;
      }
      seenPairs.add(pair);
    }

    setSubmitting(true);
    try {
      const res = await createOrder({
        customerId,
        warehouseId,
        idempotencyKey: idempotencyKey.trim(),
        notes: notes.trim() || undefined,
        items: lines.map((ln) => ({
          productId: ln.productId,
          warehouseId: ln.warehouseId || undefined,
          quantity: ln.quantity,
        })),
      });
      onChanged();
      if (res.data?.id) {
        navigate(`/orders/${res.data.id}`);
      } else {
        navigate('/orders');
      }
    } catch (err) {
      setSubmitError(err instanceof ApiClientError ? err.message : 'Order submission failed.');
    } finally {
      setSubmitting(false);
    }
  };

  if (loadingCatalog) {
    return <LoadingState title="Loading Order Builder..." description="Syncing active customers, warehouses, and catalog SKU pricing..." />;
  }

  return (
    <div className="space-y-4">
      {!canEdit && (
        <div className="flex items-center gap-2 rounded-lg border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-xs text-amber-800">
          <Lock className="h-4 w-4 shrink-0" />
          <span>Read-only RBAC mode: ADMIN or OPERATIONS_MANAGER role is required to submit orders.</span>
        </div>
      )}

      {loadError && (
        <div className="rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700">
          {loadError}
        </div>
      )}

      <Card
        title="Multi-Item Order Builder"
        subtitle="Server-validated product prices and real-time multi-warehouse stock allocation."
        action={
          <button
            type="button"
            onClick={() => void loadLookups()}
            className="inline-flex items-center gap-1 rounded border border-slate-300 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50"
          >
            <RefreshCw className="h-3.5 w-3.5" />
            Sync Catalog
          </button>
        }
      >
        <form onSubmit={(e) => void handleSubmit(e)} className="space-y-5">
          {submitError && (
            <div className="rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700">
              {submitError}
            </div>
          )}

          <div className="grid grid-cols-1 gap-4 md:grid-cols-3">
            <div>
              <label htmlFor="order-customer" className="mb-1 block text-xs font-medium text-slate-700">Customer *</label>
              <select
                id="order-customer"
                required
                disabled={!canEdit}
                value={customerId}
                onChange={(e) => setCustomerId(e.target.value)}
                className="w-full rounded-md border border-slate-300 bg-white px-2.5 py-2 text-sm disabled:bg-slate-100"
              >
                <option value="">Select active customer...</option>
                {customers.map((c) => (
                  <option key={c.id} value={c.id}>
                    {c.customerCode} — {c.fullName} ({c.email})
                  </option>
                ))}
              </select>
            </div>

            <div>
              <label htmlFor="order-warehouse" className="mb-1 block text-xs font-medium text-slate-700">Primary Warehouse *</label>
              <select
                id="order-warehouse"
                required
                disabled={!canEdit}
                value={warehouseId}
                onChange={(e) => setWarehouseId(e.target.value)}
                className="w-full rounded-md border border-slate-300 bg-white px-2.5 py-2 text-sm disabled:bg-slate-100"
              >
                <option value="">Select active warehouse...</option>
                {warehouses.map((w) => (
                  <option key={w.id} value={w.id}>
                    {w.code} — {w.name} ({w.region})
                  </option>
                ))}
              </select>
            </div>

            <div>
              <label htmlFor="order-idempotency" className="mb-1 block text-xs font-medium text-slate-700">Idempotency Key *</label>
              <div className="flex gap-1.5">
                <input
                  id="order-idempotency"
                  required
                  minLength={4}
                  maxLength={128}
                  disabled={!canEdit}
                  value={idempotencyKey}
                  onChange={(e) => setIdempotencyKey(e.target.value)}
                  className="w-full rounded-md border border-slate-300 px-2.5 py-2 font-mono text-xs disabled:bg-slate-100"
                />
                <button
                  type="button"
                  disabled={!canEdit}
                  onClick={() => setIdempotencyKey(generateIdempotencyKey())}
                  className="shrink-0 rounded-md border border-slate-300 px-2.5 py-1 text-xs text-slate-700 hover:bg-slate-50 disabled:opacity-50"
                >
                  New
                </button>
              </div>
            </div>
          </div>

          <div className="rounded-lg border border-slate-200 bg-slate-50/70 p-4">
            <div className="mb-3 flex items-center justify-between">
              <div>
                <h4 className="text-sm font-semibold text-slate-900">Order Line Items</h4>
                <p className="text-xs text-slate-500">
                  Unit prices are locked from Inventory Catalog on submission; per-line warehouse overrides Primary Warehouse.
                </p>
              </div>
              {canEdit && (
                <button
                  type="button"
                  onClick={addLine}
                  className="inline-flex items-center gap-1 rounded-md border border-blue-300 bg-blue-50 px-2.5 py-1 text-xs font-medium text-blue-700 hover:bg-blue-100"
                >
                  <Plus className="h-3.5 w-3.5" />
                  Add Line Item
                </button>
              )}
            </div>

            <div className="space-y-3">
              {lines.map((ln, idx) => {
                const product = productById.get(ln.productId);
                const effWh = ln.warehouseId || warehouseId;
                const liveStock = stockLookup.get(`${ln.productId}:${effWh}`);
                const lineEst = product ? Number(product.unitPrice) * ln.quantity : 0;

                return (
                  <div
                    key={ln.key}
                    className="grid grid-cols-1 gap-3 rounded-md border border-slate-200 bg-white p-3 md:grid-cols-12 md:items-end"
                  >
                    <div className="md:col-span-4">
                      <label className="mb-1 block text-[11px] font-medium text-slate-600">
                        Line {idx + 1} SKU *
                      </label>
                      <select
                        aria-label={`Product for line ${idx + 1}`}
                        required
                        disabled={!canEdit}
                        value={ln.productId}
                        onChange={(e) =>
                          setLines((prev) =>
                            prev.map((row) => (row.key === ln.key ? { ...row, productId: e.target.value } : row))
                          )
                        }
                        className="w-full rounded-md border border-slate-300 bg-white px-2 py-1.5 text-sm disabled:bg-slate-100"
                      >
                        <option value="">Select product...</option>
                        {products.map((p) => (
                          <option key={p.id} value={p.id}>
                            {p.sku} — {p.name} ({p.currency} {Number(p.unitPrice).toFixed(2)})
                          </option>
                        ))}
                      </select>
                    </div>

                    <div className="md:col-span-3">
                      <label className="mb-1 block text-[11px] font-medium text-slate-600">
                        Warehouse Allocation
                      </label>
                      <select
                        aria-label={`Warehouse for line ${idx + 1}`}
                        disabled={!canEdit}
                        value={ln.warehouseId}
                        onChange={(e) =>
                          setLines((prev) =>
                            prev.map((row) => (row.key === ln.key ? { ...row, warehouseId: e.target.value } : row))
                          )
                        }
                        className="w-full rounded-md border border-slate-300 bg-white px-2 py-1.5 text-xs disabled:bg-slate-100"
                      >
                        <option value="">Primary Warehouse (Default)</option>
                        {warehouses.map((w) => (
                          <option key={w.id} value={w.id}>
                            {w.code} ({w.city})
                          </option>
                        ))}
                      </select>
                    </div>

                    <div className="md:col-span-2">
                      <label className="mb-1 block text-[11px] font-medium text-slate-600">
                        Qty {liveStock ? `(Avail: ${liveStock.availableQuantity})` : '(Avail: 0)'}
                      </label>
                      <input
                        aria-label={`Quantity for line ${idx + 1}`}
                        type="number"
                        min={1}
                        required
                        disabled={!canEdit}
                        value={ln.quantity}
                        onChange={(e) =>
                          setLines((prev) =>
                            prev.map((row) =>
                              row.key === ln.key ? { ...row, quantity: Number(e.target.value) || 1 } : row
                            )
                          )
                        }
                        className="w-full rounded-md border border-slate-300 px-2 py-1.5 text-sm font-mono disabled:bg-slate-100"
                      />
                    </div>

                    <div className="md:col-span-2 text-right">
                      <div className="text-[11px] text-slate-500">
                        Unit: {product ? `${product.currency} ${Number(product.unitPrice).toFixed(2)}` : '—'}
                      </div>
                      <div className="font-mono text-sm font-semibold text-slate-900">
                        {product ? `${product.currency} ${lineEst.toFixed(2)}` : '—'}
                      </div>
                    </div>

                    <div className="md:col-span-1 flex justify-end">
                      {canEdit && (
                        <button
                          type="button"
                          disabled={lines.length <= 1}
                          onClick={() => removeLine(ln.key)}
                          title="Remove line"
                          className="rounded border border-slate-200 p-1.5 text-slate-500 hover:bg-rose-50 hover:text-rose-600 disabled:opacity-40"
                        >
                          <Trash2 className="h-4 w-4" />
                        </button>
                      )}
                    </div>
                  </div>
                );
              })}
            </div>
          </div>

          <div className="grid grid-cols-1 gap-4 md:grid-cols-3 md:items-end">
            <div className="md:col-span-2">
              <label className="mb-1 block text-xs font-medium text-slate-700">Order Notes</label>
              <input
                maxLength={1000}
                disabled={!canEdit}
                value={notes}
                onChange={(e) => setNotes(e.target.value)}
                placeholder="Fulfillment SLA, customer PO reference, or handling instructions..."
                className="w-full rounded-md border border-slate-300 px-3 py-2 text-sm disabled:bg-slate-100"
              />
            </div>

            <div className="rounded-lg border border-slate-200 bg-slate-50 px-4 py-3 text-right">
              <div className="text-xs text-slate-500">Catalog Subtotal Preview</div>
              <div className="mt-0.5 font-mono text-lg font-bold text-slate-900">
                {previewSummary.currency} {previewSummary.subtotal.toFixed(2)}
              </div>
              <div className="text-[11px] text-slate-500">Server recomputes tax, shipping & totals</div>
            </div>
          </div>

          {canEdit && (
            <div className="flex justify-end gap-3 border-t border-slate-100 pt-4">
              <button
                type="button"
                onClick={() => navigate('/orders')}
                className="rounded-md border border-slate-300 px-4 py-2 text-sm text-slate-700 hover:bg-slate-50"
              >
                Cancel
              </button>
              <button
                type="submit"
                disabled={submitting || customers.length === 0 || warehouses.length === 0 || products.length === 0}
                className="inline-flex items-center gap-2 rounded-md bg-blue-600 px-4 py-2 text-sm font-medium text-white hover:bg-blue-700 disabled:opacity-50"
              >
                <ShoppingBag className="h-4 w-4" />
                {submitting ? 'Reserving Inventory...' : 'Create & Reserve Order'}
              </button>
            </div>
          )}
        </form>
      </Card>
    </div>
  );
}
