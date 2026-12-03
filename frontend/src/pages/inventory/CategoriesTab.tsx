import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { Edit3, Plus, Search, ShieldAlert } from 'lucide-react';
import { canMutateInventory } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import { createCategory, fetchCategories, updateCategory } from '../../services/inventoryApi';
import { ApiClientError } from '../../services/platformApi';
import type { ProductCategoryItem } from '../../types/inventory';
import { PaginationControls } from '../../components/inventory/PaginationControls';
import { Card } from '../../components/ui/Card';
import { DataTable, type DataColumn } from '../../components/ui/DataTable';
import { ErrorState } from '../../components/ui/ErrorState';
import { LoadingState } from '../../components/ui/LoadingState';
import { StatusBadge } from '../../components/ui/StatusBadge';

export function CategoriesTab() {
  const { user } = useAuth();
  const canEdit = canMutateInventory(user?.roles);

  const [rows, setRows] = useState<ProductCategoryItem[]>([]);
  const [search, setSearch] = useState('');
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(1);
  const [totalElements, setTotalElements] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [actionSuccess, setActionSuccess] = useState<string | null>(null);

  const [showModal, setShowModal] = useState(false);
  const [editing, setEditing] = useState<ProductCategoryItem | null>(null);
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [active, setActive] = useState(true);
  const [saving, setSaving] = useState(false);

  const loadData = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await fetchCategories({
        search: search || undefined,
        page,
        size: 10,
        sortBy: 'name',
        sortDir: 'asc',
      });
      setRows(res.data?.content ?? []);
      setTotalPages(res.data?.totalPages ?? 1);
      setTotalElements(res.data?.totalElements ?? 0);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Failed to load categories.');
    } finally {
      setLoading(false);
    }
  }, [page, search]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const openCreate = () => {
    setEditing(null);
    setCode('');
    setName('');
    setDescription('');
    setActive(true);
    setActionError(null);
    setShowModal(true);
  };

  const openEdit = (cat: ProductCategoryItem) => {
    setEditing(cat);
    setCode(cat.code);
    setName(cat.name);
    setDescription(cat.description ?? '');
    setActive(cat.active);
    setActionError(null);
    setShowModal(true);
  };

  const handleSave = async (e: FormEvent) => {
    e.preventDefault();
    setActionError(null);
    setActionSuccess(null);
    setSaving(true);
    try {
      const payload = {
        code: code.trim(),
        name: name.trim(),
        description: description.trim() || undefined,
        active,
      };
      if (editing) {
        await updateCategory(editing.id, payload);
        setActionSuccess(`Category ${payload.code.toUpperCase()} updated.`);
      } else {
        await createCategory(payload);
        setActionSuccess(`Category ${payload.code.toUpperCase()} created.`);
      }
      setShowModal(false);
      await loadData();
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err.message : 'Unable to save category.');
    } finally {
      setSaving(false);
    }
  };

  const columns: DataColumn<ProductCategoryItem>[] = [
    {
      key: 'code',
      header: 'Code',
      render: (c) => <span className="font-mono text-xs font-semibold text-slate-900">{c.code}</span>,
    },
    {
      key: 'name',
      header: 'Category Name',
      render: (c) => (
        <div>
          <p className="font-medium text-slate-900">{c.name}</p>
          {c.description && <p className="text-xs text-slate-500">{c.description}</p>}
        </div>
      ),
    },
    {
      key: 'status',
      header: 'Status',
      render: (c) => <StatusBadge status={c.active ? 'UP' : 'OFFLINE'} label={c.active ? 'ACTIVE' : 'INACTIVE'} />,
    },
    {
      key: 'actions',
      header: 'Actions',
      align: 'right',
      render: (c) =>
        canEdit ? (
          <button
            type="button"
            onClick={() => openEdit(c)}
            className="inline-flex items-center gap-1 rounded border border-slate-300 bg-white px-2 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50"
          >
            <Edit3 className="h-3.5 w-3.5" />
            Edit
          </button>
        ) : (
          <span className="text-xs text-slate-400">Read-only</span>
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
        title="Product Categories"
        subtitle="Standardized catalog groupings enforced via foreign key on every product."
        action={
          <div className="flex items-center gap-2">
            <div className="relative">
              <Search className="pointer-events-none absolute left-2.5 top-2 h-3.5 w-3.5 text-slate-400" />
              <input
                type="text"
                value={search}
                onChange={(e) => {
                  setSearch(e.target.value);
                  setPage(0);
                }}
                placeholder="Search category..."
                className="rounded-md border border-slate-300 py-1.5 pl-8 pr-2.5 text-xs"
              />
            </div>
            {canEdit && (
              <button
                type="button"
                onClick={openCreate}
                className="inline-flex items-center gap-1.5 rounded-md bg-blue-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-blue-700"
              >
                <Plus className="h-3.5 w-3.5" />
                Add Category
              </button>
            )}
          </div>
        }
      >
        {loading ? (
          <LoadingState title="Loading product categories..." description="Querying catalog categories..." />
        ) : error ? (
          <ErrorState title="Unable to Load Categories" message={error} onRetry={() => void loadData()} />
        ) : (
          <>
            <DataTable
              columns={columns}
              rows={rows}
              getRowKey={(c) => c.id}
              emptyMessage="No categories defined."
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

      {showModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 px-4">
          <div className="w-full max-w-md rounded-xl border border-slate-200 bg-white p-5 shadow-xl">
            <h2 className="text-base font-semibold text-slate-900">
              {editing ? `Edit Category ${editing.code}` : 'Create Product Category'}
            </h2>
            <form onSubmit={(e) => void handleSave(e)} className="mt-4 space-y-3">
              <div>
                <label className="block text-xs font-medium text-slate-700">Code</label>
                <input
                  required
                  value={code}
                  onChange={(e) => setCode(e.target.value)}
                  placeholder="ROBOTICS"
                  className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 font-mono text-sm"
                />
              </div>
              <div>
                <label className="block text-xs font-medium text-slate-700">Name</label>
                <input
                  required
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  placeholder="Robotics & Actuators"
                  className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm"
                />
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
                Category active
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
                  {saving ? 'Saving...' : editing ? 'Save Changes' : 'Create Category'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}
