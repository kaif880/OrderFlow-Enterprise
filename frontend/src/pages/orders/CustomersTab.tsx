import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { Pencil, Plus, Search, UserCheck, UserX } from 'lucide-react';
import { PaginationControls } from '../../components/inventory/PaginationControls';
import { ConfirmDialog } from '../../components/inventory/ConfirmDialog';
import { Modal } from '../../components/ui/Modal';
import { Card } from '../../components/ui/Card';
import { ErrorState } from '../../components/ui/ErrorState';
import { LoadingState } from '../../components/ui/LoadingState';
import { StatusBadge } from '../../components/ui/StatusBadge';
import { canMutateOrders } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import {
  createCustomer,
  fetchCustomers,
  setCustomerActive,
  updateCustomer,
} from '../../services/orderApi';
import { ApiClientError } from '../../services/platformApi';
import type { PageResponse } from '../../types/inventory';
import type { CustomerItem, UpsertCustomerPayload } from '../../types/order';

const EMPTY_FORM: UpsertCustomerPayload = {
  customerCode: '',
  fullName: '',
  email: '',
  phone: '',
  companyName: '',
  shippingAddress: '',
  billingAddress: '',
  active: true,
};

export function CustomersTab({ onChanged }: { onChanged: () => void }) {
  const { user } = useAuth();
  const canEdit = canMutateOrders(user?.roles);

  const [data, setData] = useState<PageResponse<CustomerItem> | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);

  const [search, setSearch] = useState('');
  const [activeFilter, setActiveFilter] = useState<'' | 'true' | 'false'>('');
  const [page, setPage] = useState(0);

  const [modalOpen, setModalOpen] = useState(false);
  const [editing, setEditing] = useState<CustomerItem | null>(null);
  const [form, setForm] = useState<UpsertCustomerPayload>(EMPTY_FORM);
  const [saving, setSaving] = useState(false);
  const [deactivateTarget, setDeactivateTarget] = useState<CustomerItem | null>(null);
  const [deactivating, setDeactivating] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await fetchCustomers({
        search: search || undefined,
        active: activeFilter === '' ? undefined : activeFilter === 'true',
        page,
        size: 10,
        sortBy: 'createdAt',
        sortDir: 'desc',
      });
      setData(res.data ?? null);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Unable to fetch customers.');
    } finally {
      setLoading(false);
    }
  }, [search, activeFilter, page]);

  useEffect(() => {
    void load();
  }, [load]);

  const openCreate = () => {
    setEditing(null);
    setForm(EMPTY_FORM);
    setActionError(null);
    setModalOpen(true);
  };

  const openEdit = (c: CustomerItem) => {
    setEditing(c);
    setForm({
      customerCode: c.customerCode,
      fullName: c.fullName,
      email: c.email,
      phone: c.phone ?? '',
      companyName: c.companyName ?? '',
      shippingAddress: c.shippingAddress ?? '',
      billingAddress: c.billingAddress ?? '',
      active: c.active,
    });
    setActionError(null);
    setModalOpen(true);
  };

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    setSaving(true);
    setActionError(null);
    try {
      if (editing) {
        await updateCustomer(editing.id, form);
      } else {
        await createCustomer(form);
      }
      setModalOpen(false);
      await load();
      onChanged();
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err.message : 'Failed saving customer profile.');
    } finally {
      setSaving(false);
    }
  };

  const handleToggleActive = async (c: CustomerItem) => {
    setActionError(null);
    try {
      await setCustomerActive(c.id, !c.active);
      await load();
      onChanged();
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err.message : 'Failed updating customer status.');
    }
  };

  return (
    <div className="space-y-4">
      <Card
        title="Customer Directory"
        subtitle="Manage enterprise buyer accounts available for Order Processing."
        action={
          canEdit ? (
            <button
              type="button"
              onClick={openCreate}
              className="inline-flex items-center gap-1.5 rounded-md bg-blue-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-blue-700"
            >
              <Plus className="h-3.5 w-3.5" />
              Add Customer
            </button>
          ) : (
            <span className="text-xs text-slate-500">Read-only mode</span>
          )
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
              placeholder="Search code, name, email, or company..."
              className="w-full rounded-md border border-slate-300 py-1.5 pl-8 pr-3 text-sm focus:border-blue-500 focus:outline-none"
            />
          </div>
          <select
            value={activeFilter}
            onChange={(e) => {
              setActiveFilter(e.target.value as '' | 'true' | 'false');
              setPage(0);
            }}
            className="rounded-md border border-slate-300 bg-white px-2.5 py-1.5 text-sm text-slate-700"
          >
            <option value="">All Statuses</option>
            <option value="true">Active Only</option>
            <option value="false">Inactive Only</option>
          </select>
        </div>

        {actionError && !modalOpen && (
          <div className="mb-3 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700">
            {actionError}
          </div>
        )}

        {loading && !data ? (
          <LoadingState title="Loading Customer Directory..." description="Querying buyer profiles..." />
        ) : error ? (
          <ErrorState title="Unable to load customers" message={error} onRetry={() => void load()} />
        ) : !data || data.content.length === 0 ? (
          <div className="rounded-lg border border-dashed border-slate-200 bg-slate-50/70 p-8 text-center">
            <p className="text-sm font-medium text-slate-900">No customer profiles found</p>
            <p className="mt-1 text-xs text-slate-500">
              {canEdit
                ? 'Create an enterprise customer profile to begin submitting orders.'
                : 'No customer records match your current search filters.'}
            </p>
          </div>
        ) : (
          <>
            <div className="overflow-x-auto">
              <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
                <thead className="bg-slate-50 text-xs font-semibold uppercase tracking-wide text-slate-500">
                  <tr>
                    <th className="px-3 py-2.5">Customer</th>
                    <th className="px-3 py-2.5">Email & Phone</th>
                    <th className="px-3 py-2.5">Shipping Destination</th>
                    <th className="px-3 py-2.5">Status</th>
                    <th className="px-3 py-2.5 text-right">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200 bg-white">
                  {data.content.map((c) => (
                    <tr key={c.id} className="hover:bg-slate-50/70">
                      <td className="px-3 py-2.5">
                        <div className="font-mono text-xs font-semibold text-slate-900">{c.customerCode}</div>
                        <div className="text-sm font-medium text-slate-900">{c.fullName}</div>
                        {c.companyName && <div className="text-xs text-slate-500">{c.companyName}</div>}
                      </td>
                      <td className="px-3 py-2.5 text-xs">
                        <div className="text-slate-800">{c.email}</div>
                        <div className="text-slate-500">{c.phone || '—'}</div>
                      </td>
                      <td className="px-3 py-2.5 text-xs text-slate-600 max-w-xs truncate">
                        {c.shippingAddress || '—'}
                      </td>
                      <td className="px-3 py-2.5">
                        <StatusBadge status={c.active ? 'UP' : 'DOWN'} label={c.active ? 'ACTIVE' : 'INACTIVE'} />
                      </td>
                      <td className="px-3 py-2.5 text-right">
                        {canEdit ? (
                          <div className="inline-flex items-center gap-1.5">
                            <button
                              type="button"
                              onClick={() => openEdit(c)}
                              className="inline-flex items-center gap-1 rounded border border-slate-300 px-2 py-1 text-xs text-slate-700 hover:bg-slate-50"
                            >
                              <Pencil className="h-3 w-3" />
                              Edit
                            </button>
                            <button
                              type="button"
                              onClick={() => c.active ? setDeactivateTarget(c) : void handleToggleActive(c)}
                              className="inline-flex items-center gap-1 rounded border border-slate-300 px-2 py-1 text-xs text-slate-700 hover:bg-slate-50"
                            >
                              {c.active ? <UserX className="h-3 w-3 text-rose-600" /> : <UserCheck className="h-3 w-3 text-emerald-600" />}
                              {c.active ? 'Deactivate' : 'Activate'}
                            </button>
                          </div>
                        ) : (
                          <span className="text-xs text-slate-400">Read-only</span>
                        )}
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

      <Modal open={modalOpen && canEdit} title={editing ? `Edit customer ${editing.customerCode}` : 'Create customer'}
        dismissible={!saving} onClose={() => setModalOpen(false)}>
            <form onSubmit={(e) => void handleSubmit(e)} className="space-y-3 p-5">
              {actionError && (
                <div className="rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700">
                  {actionError}
                </div>
              )}
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <div>
                  <label htmlFor="customer-code" className="mb-1 block text-xs font-medium text-slate-700">Customer Code *</label>
                  <input
                    id="customer-code"
                    data-initial-focus
                    required
                    minLength={2}
                    maxLength={64}
                    value={form.customerCode}
                    onChange={(e) => setForm({ ...form, customerCode: e.target.value })}
                    placeholder="CUST-ACME-01"
                    className="w-full rounded-md border border-slate-300 px-2.5 py-1.5 text-sm font-mono uppercase"
                  />
                </div>
                <div>
                  <label htmlFor="customer-name" className="mb-1 block text-xs font-medium text-slate-700">Full Name *</label>
                  <input
                    id="customer-name"
                    required
                    minLength={2}
                    maxLength={150}
                    value={form.fullName}
                    onChange={(e) => setForm({ ...form, fullName: e.target.value })}
                    placeholder="Jane Doe"
                    className="w-full rounded-md border border-slate-300 px-2.5 py-1.5 text-sm"
                  />
                </div>
                <div>
                  <label htmlFor="customer-email" className="mb-1 block text-xs font-medium text-slate-700">Email *</label>
                  <input
                    id="customer-email"
                    required
                    type="email"
                    maxLength={255}
                    value={form.email}
                    onChange={(e) => setForm({ ...form, email: e.target.value })}
                    placeholder="procurement@acme.example"
                    className="w-full rounded-md border border-slate-300 px-2.5 py-1.5 text-sm"
                  />
                </div>
                <div>
                  <label className="mb-1 block text-xs font-medium text-slate-700">Phone</label>
                  <input
                    maxLength={40}
                    value={form.phone}
                    onChange={(e) => setForm({ ...form, phone: e.target.value })}
                    placeholder="+1-555-0199"
                    className="w-full rounded-md border border-slate-300 px-2.5 py-1.5 text-sm"
                  />
                </div>
              </div>
              <div>
                <label className="mb-1 block text-xs font-medium text-slate-700">Company Name</label>
                <input
                  maxLength={200}
                  value={form.companyName}
                  onChange={(e) => setForm({ ...form, companyName: e.target.value })}
                  placeholder="Acme Logistics Corp"
                  className="w-full rounded-md border border-slate-300 px-2.5 py-1.5 text-sm"
                />
              </div>
              <div>
                <label className="mb-1 block text-xs font-medium text-slate-700">Shipping Address</label>
                <input
                  maxLength={500}
                  value={form.shippingAddress}
                  onChange={(e) => setForm({ ...form, shippingAddress: e.target.value })}
                  placeholder="400 Harbor Blvd, Newark NJ"
                  className="w-full rounded-md border border-slate-300 px-2.5 py-1.5 text-sm"
                />
              </div>
              <div>
                <label className="mb-1 block text-xs font-medium text-slate-700">Billing Address</label>
                <input
                  maxLength={500}
                  value={form.billingAddress}
                  onChange={(e) => setForm({ ...form, billingAddress: e.target.value })}
                  placeholder="Same as shipping or PO Box..."
                  className="w-full rounded-md border border-slate-300 px-2.5 py-1.5 text-sm"
                />
              </div>
              <div className="flex items-center gap-2">
                <input
                  id="cust-active"
                  type="checkbox"
                  checked={form.active}
                  onChange={(e) => setForm({ ...form, active: e.target.checked })}
                />
                <label htmlFor="cust-active" className="text-xs font-medium text-slate-700">
                  Customer account active
                </label>
              </div>
              <div className="mt-4 flex justify-end gap-2 pt-2 border-t border-slate-100">
                <button
                  type="button"
                  disabled={saving}
                  onClick={() => setModalOpen(false)}
                  className="rounded-md border border-slate-300 px-3 py-1.5 text-sm text-slate-700 hover:bg-slate-50"
                >
                  Cancel
                </button>
                <button
                  type="submit"
                  disabled={saving}
                  className="rounded-md bg-blue-600 px-3 py-1.5 text-sm font-medium text-white hover:bg-blue-700 disabled:opacity-50"
                >
                  {saving ? 'Saving...' : editing ? 'Save Changes' : 'Create Customer'}
                </button>
              </div>
            </form>
      </Modal>
      <ConfirmDialog open={canEdit && deactivateTarget !== null} title="Deactivate customer?" tone="danger"
        description={`${deactivateTarget?.fullName ?? 'This customer'} will be unavailable for new orders. Existing orders will remain visible.`}
        confirmLabel="Deactivate customer" busy={deactivating} onCancel={() => setDeactivateTarget(null)}
        onConfirm={() => {
          if (!deactivateTarget) return;
          setDeactivating(true);
          void handleToggleActive(deactivateTarget).finally(() => {
            setDeactivating(false);
            setDeactivateTarget(null);
          });
        }} />
    </div>
  );
}
