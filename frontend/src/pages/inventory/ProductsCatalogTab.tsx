import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { Edit3, Eye, Plus, Power, PowerOff, Search, ShieldAlert } from 'lucide-react';
import { canMutateInventory } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import {
  createProduct,
  fetchCategories,
  fetchProducts,
  setProductActive,
  updateProduct,
} from '../../services/inventoryApi';
import { ApiClientError } from '../../services/platformApi';
import type { ProductCategoryItem, ProductItem } from '../../types/inventory';
import { ConfirmDialog } from '../../components/inventory/ConfirmDialog';
import { PaginationControls } from '../../components/inventory/PaginationControls';
import { Card } from '../../components/ui/Card';
import { DataTable, type DataColumn } from '../../components/ui/DataTable';
import { ErrorState } from '../../components/ui/ErrorState';
import { LoadingState } from '../../components/ui/LoadingState';
import { StatusBadge } from '../../components/ui/StatusBadge';

interface ProductsCatalogTabProps {
  onInventoryChanged: () => void;
}

export function ProductsCatalogTab({ onInventoryChanged }: ProductsCatalogTabProps) {
  const { user } = useAuth();
  const canEdit = canMutateInventory(user?.roles);

  const [products, setProducts] = useState<ProductItem[]>([]);
  const [categories, setCategories] = useState<ProductCategoryItem[]>([]);
  const [search, setSearch] = useState('');
  const [categoryId, setCategoryId] = useState('');
  const [activeFilter, setActiveFilter] = useState<string>('');
  const [sortBy, setSortBy] = useState('createdAt');
  const [sortDir, setSortDir] = useState<'asc' | 'desc'>('desc');
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(1);
  const [totalElements, setTotalElements] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [actionSuccess, setActionSuccess] = useState<string | null>(null);

  const [selectedProduct, setSelectedProduct] = useState<ProductItem | null>(null);
  const [showModal, setShowModal] = useState(false);
  const [editing, setEditing] = useState<ProductItem | null>(null);
  const [sku, setSku] = useState('');
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [formCategoryId, setFormCategoryId] = useState('');
  const [unitPrice, setUnitPrice] = useState('0.00');
  const [currency, setCurrency] = useState('USD');
  const [reorderThreshold, setReorderThreshold] = useState('10');
  const [active, setActive] = useState(true);
  const [saving, setSaving] = useState(false);

  const [toggleTarget, setToggleTarget] = useState<ProductItem | null>(null);
  const [toggleBusy, setToggleBusy] = useState(false);

  const loadData = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [prodRes, catRes] = await Promise.all([
        fetchProducts({
          search: search || undefined,
          categoryId: categoryId || undefined,
          active: activeFilter === '' ? undefined : activeFilter === 'true',
          page,
          size: 10,
          sortBy,
          sortDir,
        }),
        fetchCategories({ page: 0, size: 100, sortBy: 'name', sortDir: 'asc' }),
      ]);
      setProducts(prodRes.data?.content ?? []);
      setTotalPages(prodRes.data?.totalPages ?? 1);
      setTotalElements(prodRes.data?.totalElements ?? 0);
      setCategories(catRes.data?.content ?? []);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Failed to load products.');
    } finally {
      setLoading(false);
    }
  }, [activeFilter, categoryId, page, search, sortBy, sortDir]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const openCreateModal = () => {
    setEditing(null);
    setSku('');
    setName('');
    setDescription('');
    setFormCategoryId(categories[0]?.id ?? '');
    setUnitPrice('25.00');
    setCurrency('USD');
    setReorderThreshold('10');
    setActive(true);
    setActionError(null);
    setShowModal(true);
  };

  const openEditModal = (product: ProductItem) => {
    setEditing(product);
    setSku(product.sku);
    setName(product.name);
    setDescription(product.description ?? '');
    setFormCategoryId(product.categoryId);
    setUnitPrice(Number(product.unitPrice).toFixed(2));
    setCurrency(product.currency);
    setReorderThreshold(String(product.reorderThreshold));
    setActive(product.active);
    setActionError(null);
    setShowModal(true);
  };

  const handleSave = async (e: FormEvent) => {
    e.preventDefault();
    setActionError(null);
    setActionSuccess(null);
    const price = Number(unitPrice);
    const threshold = Number(reorderThreshold);
    if (!Number.isFinite(price) || price < 0) {
      setActionError('Unit price must be a non-negative monetary amount.');
      return;
    }
    if (!Number.isInteger(threshold) || threshold < 0) {
      setActionError('Reorder threshold must be zero or positive integer.');
      return;
    }
    if (!formCategoryId) {
      setActionError('Select a product category.');
      return;
    }

    setSaving(true);
    try {
      const payload = {
        sku: sku.trim(),
        name: name.trim(),
        description: description.trim() || undefined,
        categoryId: formCategoryId,
        unitPrice: price,
        currency: currency.trim().toUpperCase(),
        reorderThreshold: threshold,
        active,
      };
      if (editing) {
        await updateProduct(editing.id, payload);
        setActionSuccess(`Product ${payload.sku.toUpperCase()} updated.`);
      } else {
        await createProduct(payload);
        setActionSuccess(`Product ${payload.sku.toUpperCase()} created.`);
      }
      setShowModal(false);
      await loadData();
      onInventoryChanged();
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err.message : 'Unable to save product.');
    } finally {
      setSaving(false);
    }
  };

  const handleToggleActive = async () => {
    if (!toggleTarget) return;
    setToggleBusy(true);
    setActionError(null);
    setActionSuccess(null);
    try {
      await setProductActive(toggleTarget.id, !toggleTarget.active);
      setActionSuccess(`Product ${toggleTarget.sku} ${toggleTarget.active ? 'deactivated' : 'activated'}.`);
      setToggleTarget(null);
      await loadData();
      onInventoryChanged();
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err.message : 'Unable to update product status.');
      setToggleTarget(null);
    } finally {
      setToggleBusy(false);
    }
  };

  const columns: DataColumn<ProductItem>[] = [
    {
      key: 'sku',
      header: 'SKU & Product',
      render: (p) => (
        <div>
          <p className="font-mono text-xs font-semibold text-slate-900">{p.sku}</p>
          <p className="font-medium text-slate-800">{p.name}</p>
        </div>
      ),
    },
    {
      key: 'category',
      header: 'Category',
      render: (p) => (
        <div>
          <p className="text-xs font-medium text-slate-800">{p.categoryName}</p>
          <p className="font-mono text-[11px] text-slate-500">{p.categoryCode}</p>
        </div>
      ),
    },
    {
      key: 'price',
      header: 'Unit Price',
      align: 'right',
      render: (p) => (
        <span className="font-mono text-xs tabular-nums text-slate-800">
          {p.currency} {Number(p.unitPrice).toFixed(2)}
        </span>
      ),
    },
    {
      key: 'threshold',
      header: 'Reorder Threshold',
      align: 'right',
      render: (p) => <span className="font-mono text-xs tabular-nums text-slate-700">{p.reorderThreshold}</span>,
    },
    {
      key: 'status',
      header: 'Status',
      render: (p) => <StatusBadge status={p.active ? 'UP' : 'OFFLINE'} label={p.active ? 'ACTIVE' : 'INACTIVE'} />,
    },
    {
      key: 'actions',
      header: 'Actions',
      align: 'right',
      render: (p) => (
        <div className="flex flex-wrap justify-end gap-1.5">
          <button
            type="button"
            onClick={() => setSelectedProduct(p)}
            className="inline-flex items-center gap-1 rounded border border-slate-300 bg-white px-2 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50"
          >
            <Eye className="h-3.5 w-3.5" />
            Details
          </button>
          {canEdit && (
            <>
              <button
                type="button"
                onClick={() => openEditModal(p)}
                className="inline-flex items-center gap-1 rounded border border-slate-300 bg-white px-2 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50"
              >
                <Edit3 className="h-3.5 w-3.5" />
                Edit
              </button>
              <button
                type="button"
                onClick={() => setToggleTarget(p)}
                className={`inline-flex items-center gap-1 rounded border px-2 py-1 text-xs font-medium ${
                  p.active
                    ? 'border-rose-200 bg-rose-50 text-rose-700 hover:bg-rose-100'
                    : 'border-emerald-200 bg-emerald-50 text-emerald-700 hover:bg-emerald-100'
                }`}
              >
                {p.active ? <PowerOff className="h-3.5 w-3.5" /> : <Power className="h-3.5 w-3.5" />}
                {p.active ? 'Deactivate' : 'Activate'}
              </button>
            </>
          )}
        </div>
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
        title="Product Catalog"
        subtitle="Master SKU catalog with BigDecimal pricing, category classification, and reorder thresholds."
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
                placeholder="Search SKU or name..."
                className="rounded-md border border-slate-300 py-1.5 pl-8 pr-2.5 text-xs"
              />
            </div>
            <select
              value={categoryId}
              onChange={(e) => {
                setCategoryId(e.target.value);
                setPage(0);
              }}
              className="rounded-md border border-slate-300 px-2.5 py-1.5 text-xs"
            >
              <option value="">All Categories</option>
              {categories.map((c) => (
                <option key={c.id} value={c.id}>
                  {c.name}
                </option>
              ))}
            </select>
            <select
              value={activeFilter}
              onChange={(e) => {
                setActiveFilter(e.target.value);
                setPage(0);
              }}
              className="rounded-md border border-slate-300 px-2.5 py-1.5 text-xs"
            >
              <option value="">All Status</option>
              <option value="true">Active Only</option>
              <option value="false">Inactive Only</option>
            </select>
            <select
              value={`${sortBy}:${sortDir}`}
              onChange={(e) => {
                const [field, dir] = e.target.value.split(':');
                setSortBy(field);
                setSortDir(dir === 'asc' ? 'asc' : 'desc');
                setPage(0);
              }}
              className="rounded-md border border-slate-300 px-2.5 py-1.5 text-xs"
            >
              <option value="createdAt:desc">Newest First</option>
              <option value="sku:asc">SKU (A → Z)</option>
              <option value="name:asc">Name (A → Z)</option>
              <option value="unitPrice:desc">Price (High → Low)</option>
            </select>
            {canEdit && (
              <button
                type="button"
                onClick={openCreateModal}
                className="inline-flex items-center gap-1.5 rounded-md bg-blue-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-blue-700"
              >
                <Plus className="h-3.5 w-3.5" />
                Add Product
              </button>
            )}
          </div>
        }
      >
        {loading ? (
          <LoadingState title="Loading product catalog..." description="Querying active and inactive SKUs..." />
        ) : error ? (
          <ErrorState title="Unable to Load Products" message={error} onRetry={() => void loadData()} />
        ) : (
          <>
            <DataTable
              columns={columns}
              rows={products}
              getRowKey={(p) => p.id}
              emptyMessage="No products found matching your filters."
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

      {selectedProduct && (
        <Card
          title={`Product Detail: ${selectedProduct.sku}`}
          subtitle={selectedProduct.name}
          action={
            <button
              type="button"
              onClick={() => setSelectedProduct(null)}
              className="rounded border border-slate-300 px-2.5 py-1 text-xs text-slate-600 hover:bg-slate-50"
            >
              Close
            </button>
          }
        >
          <dl className="grid grid-cols-1 gap-4 text-sm sm:grid-cols-4">
            <div>
              <dt className="text-xs text-slate-500">Product ID</dt>
              <dd className="mt-0.5 font-mono text-xs text-slate-800">{selectedProduct.id}</dd>
            </div>
            <div>
              <dt className="text-xs text-slate-500">Category</dt>
              <dd className="mt-0.5 font-medium text-slate-900">
                {selectedProduct.categoryName} ({selectedProduct.categoryCode})
              </dd>
            </div>
            <div>
              <dt className="text-xs text-slate-500">Unit Price</dt>
              <dd className="mt-0.5 font-mono text-slate-900">
                {selectedProduct.currency} {Number(selectedProduct.unitPrice).toFixed(4)}
              </dd>
            </div>
            <div>
              <dt className="text-xs text-slate-500">Reorder Threshold</dt>
              <dd className="mt-0.5 font-mono text-slate-900">{selectedProduct.reorderThreshold} units</dd>
            </div>
            <div className="sm:col-span-4">
              <dt className="text-xs text-slate-500">Description</dt>
              <dd className="mt-0.5 text-slate-700">
                {selectedProduct.description || 'No description recorded.'}
              </dd>
            </div>
          </dl>
        </Card>
      )}

      {showModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 px-4">
          <div className="w-full max-w-lg rounded-xl border border-slate-200 bg-white p-5 shadow-xl">
            <h2 className="text-base font-semibold text-slate-900">
              {editing ? `Edit Product ${editing.sku}` : 'Create Catalog Product'}
            </h2>
            <form onSubmit={(e) => void handleSave(e)} className="mt-4 space-y-3">
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <div>
                  <label className="block text-xs font-medium text-slate-700">SKU</label>
                  <input
                    required
                    value={sku}
                    onChange={(e) => setSku(e.target.value)}
                    placeholder="SKU-EDGE-GPU-01"
                    className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 font-mono text-sm"
                  />
                </div>
                <div>
                  <label className="block text-xs font-medium text-slate-700">Category</label>
                  <select
                    required
                    value={formCategoryId}
                    onChange={(e) => setFormCategoryId(e.target.value)}
                    className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm"
                  >
                    <option value="">Select category...</option>
                    {categories.map((c) => (
                      <option key={c.id} value={c.id}>
                        {c.name} ({c.code})
                      </option>
                    ))}
                  </select>
                </div>
              </div>
              <div>
                <label className="block text-xs font-medium text-slate-700">Product Name</label>
                <input
                  required
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  placeholder="Industrial Vision Compute Module"
                  className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm"
                />
              </div>
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                <div>
                  <label className="block text-xs font-medium text-slate-700">Unit Price</label>
                  <input
                    required
                    type="number"
                    step="0.01"
                    min="0"
                    value={unitPrice}
                    onChange={(e) => setUnitPrice(e.target.value)}
                    className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm"
                  />
                </div>
                <div>
                  <label className="block text-xs font-medium text-slate-700">Currency</label>
                  <input
                    required
                    maxLength={3}
                    value={currency}
                    onChange={(e) => setCurrency(e.target.value)}
                    className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 font-mono text-sm uppercase"
                  />
                </div>
                <div>
                  <label className="block text-xs font-medium text-slate-700">Reorder Threshold</label>
                  <input
                    required
                    type="number"
                    min="0"
                    value={reorderThreshold}
                    onChange={(e) => setReorderThreshold(e.target.value)}
                    className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm"
                  />
                </div>
              </div>
              <div>
                <label className="block text-xs font-medium text-slate-700">Description</label>
                <textarea
                  rows={2}
                  value={description}
                  onChange={(e) => setDescription(e.target.value)}
                  className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm"
                />
              </div>
              <label className="inline-flex items-center gap-2 text-xs font-medium text-slate-700">
                <input type="checkbox" checked={active} onChange={(e) => setActive(e.target.checked)} />
                Product is active and available for reservations
              </label>
              <div className="flex justify-end gap-2 pt-3">
                <button
                  type="button"
                  onClick={() => setShowModal(false)}
                  className="rounded-md border border-slate-300 px-3 py-1.5 text-sm text-slate-700 hover:bg-slate-50"
                >
                  Cancel
                </button>
                <button
                  type="submit"
                  disabled={saving}
                  className="rounded-md bg-blue-600 px-3 py-1.5 text-sm font-medium text-white hover:bg-blue-700 disabled:opacity-50"
                >
                  {saving ? 'Saving...' : editing ? 'Save Changes' : 'Create Product'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      <ConfirmDialog
        open={toggleTarget !== null}
        title={toggleTarget?.active ? 'Deactivate Product' : 'Activate Product'}
        description={`Confirm ${toggleTarget?.active ? 'deactivating' : 'activating'} SKU ${toggleTarget?.sku ?? ''}. Deactivated products cannot accept new receiving or stock reservations.`}
        confirmLabel={toggleTarget?.active ? 'Deactivate' : 'Activate'}
        tone={toggleTarget?.active ? 'danger' : 'primary'}
        busy={toggleBusy}
        onCancel={() => setToggleTarget(null)}
        onConfirm={() => void handleToggleActive()}
      />
    </div>
  );
}
