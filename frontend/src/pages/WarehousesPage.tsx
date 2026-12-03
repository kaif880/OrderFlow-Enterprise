import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { Boxes, Edit3, Plus, RefreshCw, Search, ShieldAlert, Warehouse as WarehouseIcon } from 'lucide-react';
import { canMutateInventory } from '../config/rbac';
import { useAuth } from '../context/AuthContext';
import {
  createWarehouse,
  fetchWarehouses,
  fetchWarehouseStock,
  updateWarehouse,
  updateWarehouseStatus,
} from '../services/inventoryApi';
import { ApiClientError } from '../services/platformApi';
import type { InventoryStockItem, WarehouseItem, WarehouseStatus } from '../types/inventory';
import { ConfirmDialog } from '../components/inventory/ConfirmDialog';
import { PaginationControls } from '../components/inventory/PaginationControls';
import { Card } from '../components/ui/Card';
import { DataTable, type DataColumn } from '../components/ui/DataTable';
import { ErrorState } from '../components/ui/ErrorState';
import { LoadingState } from '../components/ui/LoadingState';
import { PageHeader } from '../components/ui/PageHeader';
import { StatusBadge } from '../components/ui/StatusBadge';

export function WarehousesPage() {
  const { user } = useAuth();
  const canEdit = canMutateInventory(user?.roles);

  const [warehouses, setWarehouses] = useState<WarehouseItem[]>([]);
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(1);
  const [totalElements, setTotalElements] = useState(0);
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState<string>('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [actionSuccess, setActionSuccess] = useState<string | null>(null);

  const [selectedWarehouse, setSelectedWarehouse] = useState<WarehouseItem | null>(null);
  const [warehouseStock, setWarehouseStock] = useState<InventoryStockItem[]>([]);
  const [stockLoading, setStockLoading] = useState(false);

  const [showModal, setShowModal] = useState(false);
  const [editing, setEditing] = useState<WarehouseItem | null>(null);
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [region, setRegion] = useState('');
  const [city, setCity] = useState('');
  const [country, setCountry] = useState('');
  const [address, setAddress] = useState('');
  const [capacityUnits, setCapacityUnits] = useState('');
  const [modalStatus, setModalStatus] = useState<WarehouseStatus>('ACTIVE');
  const [saving, setSaving] = useState(false);

  const [pendingStatusChange, setPendingStatusChange] = useState<{
    warehouse: WarehouseItem;
    nextStatus: WarehouseStatus;
  } | null>(null);
  const [statusBusy, setStatusBusy] = useState(false);

  const loadWarehouses = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await fetchWarehouses({
        search: search || undefined,
        status: statusFilter ? (statusFilter as WarehouseStatus) : undefined,
        page,
        size: 10,
        sortBy: 'code',
        sortDir: 'asc',
      });
      const data = res.data;
      setWarehouses(data?.content ?? []);
      setTotalPages(data?.totalPages ?? 1);
      setTotalElements(data?.totalElements ?? 0);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Failed to load warehouses.');
    } finally {
      setLoading(false);
    }
  }, [page, search, statusFilter]);

  useEffect(() => {
    void loadWarehouses();
  }, [loadWarehouses]);

  const loadWarehouseInventory = async (wh: WarehouseItem) => {
    setSelectedWarehouse(wh);
    setStockLoading(true);
    try {
      const res = await fetchWarehouseStock(wh.id, { page: 0, size: 50 });
      setWarehouseStock(res.data?.content ?? []);
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err.message : 'Failed to inspect warehouse stock.');
    } finally {
      setStockLoading(false);
    }
  };

  const openCreateModal = () => {
    setEditing(null);
    setCode('');
    setName('');
    setRegion('');
    setCity('');
    setCountry('');
    setAddress('');
    setCapacityUnits('');
    setModalStatus('ACTIVE');
    setActionError(null);
    setShowModal(true);
  };

  const openEditModal = (wh: WarehouseItem) => {
    setEditing(wh);
    setCode(wh.code);
    setName(wh.name);
    setRegion(wh.region);
    setCity(wh.city);
    setCountry(wh.country);
    setAddress(wh.address ?? '');
    setCapacityUnits(wh.capacityUnits != null ? String(wh.capacityUnits) : '');
    setModalStatus(wh.status);
    setActionError(null);
    setShowModal(true);
  };

  const handleSave = async (e: FormEvent) => {
    e.preventDefault();
    setActionError(null);
    setActionSuccess(null);
    const parsedCap = capacityUnits.trim() ? Number(capacityUnits.trim()) : null;
    if (parsedCap !== null && (!Number.isInteger(parsedCap) || parsedCap <= 0)) {
      setActionError('Capacity units must be a positive whole number.');
      return;
    }

    setSaving(true);
    try {
      const payload = {
        code: code.trim(),
        name: name.trim(),
        region: region.trim(),
        city: city.trim(),
        country: country.trim(),
        address: address.trim() || undefined,
        status: modalStatus,
        capacityUnits: parsedCap,
      };
      if (editing) {
        await updateWarehouse(editing.id, payload);
        setActionSuccess(`Warehouse ${payload.code.toUpperCase()} updated.`);
      } else {
        await createWarehouse(payload);
        setActionSuccess(`Warehouse ${payload.code.toUpperCase()} created.`);
      }
      setShowModal(false);
      await loadWarehouses();
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err.message : 'Unable to save warehouse.');
    } finally {
      setSaving(false);
    }
  };

  const executeStatusChange = async () => {
    if (!pendingStatusChange) return;
    setActionError(null);
    setActionSuccess(null);
    setStatusBusy(true);
    try {
      const updated = await updateWarehouseStatus(pendingStatusChange.warehouse.id, pendingStatusChange.nextStatus);
      setActionSuccess(
        `Warehouse ${updated.data?.code ?? pendingStatusChange.warehouse.code} transitioned to ${pendingStatusChange.nextStatus}.`
      );
      setPendingStatusChange(null);
      await loadWarehouses();
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err.message : 'Unable to update warehouse status.');
      setPendingStatusChange(null);
    } finally {
      setStatusBusy(false);
    }
  };

  const statusBadgeVariant = (status: WarehouseStatus) => {
    if (status === 'ACTIVE') return 'UP' as const;
    if (status === 'MAINTENANCE') return 'DEGRADED' as const;
    return 'OFFLINE' as const;
  };

  const columns: DataColumn<WarehouseItem>[] = [
    {
      key: 'code',
      header: 'Warehouse',
      render: (wh) => (
        <div>
          <p className="font-mono text-xs font-semibold text-slate-900">{wh.code}</p>
          <p className="text-sm font-medium text-slate-800">{wh.name}</p>
          <p className="text-xs text-slate-500">
            {wh.city}, {wh.country} ({wh.region})
          </p>
        </div>
      ),
    },
    {
      key: 'status',
      header: 'Status',
      render: (wh) => <StatusBadge status={statusBadgeVariant(wh.status)} label={wh.status} />,
    },
    {
      key: 'capacity',
      header: 'On-Hand / Capacity',
      align: 'right',
      render: (wh) => (
        <span className="font-mono text-xs tabular-nums text-slate-800">
          {wh.totalOnHandUnits} / {wh.capacityUnits != null ? wh.capacityUnits : 'Unlimited'}
        </span>
      ),
    },
    {
      key: 'reservations',
      header: 'Active Reservations',
      align: 'right',
      render: (wh) => (
        <span className="font-mono text-xs tabular-nums text-slate-700">{wh.activeReservationCount}</span>
      ),
    },
    {
      key: 'actions',
      header: 'Controls',
      align: 'right',
      render: (wh) => (
        <div className="flex flex-wrap justify-end gap-1.5">
          <button
            type="button"
            onClick={() => void loadWarehouseInventory(wh)}
            className="inline-flex items-center gap-1 rounded border border-slate-300 bg-white px-2 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50"
          >
            <Boxes className="h-3.5 w-3.5" />
            Stock
          </button>
          {canEdit && (
            <>
              <button
                type="button"
                onClick={() => openEditModal(wh)}
                className="inline-flex items-center gap-1 rounded border border-slate-300 bg-white px-2 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50"
              >
                <Edit3 className="h-3.5 w-3.5" />
                Edit
              </button>
              {wh.status !== 'ACTIVE' && (
                <button
                  type="button"
                  onClick={() => setPendingStatusChange({ warehouse: wh, nextStatus: 'ACTIVE' })}
                  className="rounded border border-emerald-200 bg-emerald-50 px-2 py-1 text-xs font-medium text-emerald-700 hover:bg-emerald-100"
                >
                  Activate
                </button>
              )}
              {wh.status !== 'INACTIVE' && (
                <button
                  type="button"
                  onClick={() => setPendingStatusChange({ warehouse: wh, nextStatus: 'INACTIVE' })}
                  className="rounded border border-rose-200 bg-rose-50 px-2 py-1 text-xs font-medium text-rose-700 hover:bg-rose-100"
                >
                  Deactivate
                </button>
              )}
            </>
          )}
        </div>
      ),
    },
  ];

  const stockColumns: DataColumn<InventoryStockItem>[] = [
    {
      key: 'sku',
      header: 'Product',
      render: (s) => (
        <div>
          <p className="font-mono text-xs font-semibold text-slate-900">{s.sku}</p>
          <p className="text-xs text-slate-600">{s.productName}</p>
        </div>
      ),
    },
    {
      key: 'onHand',
      header: 'On Hand',
      align: 'right',
      render: (s) => <span className="font-mono text-xs tabular-nums">{s.onHandQuantity}</span>,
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
      render: (s) => <span className="font-mono text-xs font-semibold tabular-nums text-emerald-700">{s.availableQuantity}</span>,
    },
    {
      key: 'health',
      header: 'Threshold Status',
      render: (s) =>
        s.outOfStock ? (
          <StatusBadge status="OFFLINE" label="OUT OF STOCK" />
        ) : s.lowStock ? (
          <StatusBadge status="DEGRADED" label={`LOW (<= ${s.reorderThreshold})`} />
        ) : (
          <StatusBadge status="UP" label="HEALTHY" />
        ),
    },
  ];

  return (
    <div>
      <PageHeader
        title="Warehouses"
        description="Manage fulfillment locations, unit capacities, operational status lifecycle, and warehouse stock balances."
        breadcrumbs={[{ label: 'Operations' }, { label: 'Warehouses' }]}
        badge={<StatusBadge status="ACTIVE" label="Phase 3 Live" />}
        actions={
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => void loadWarehouses()}
              className="inline-flex items-center gap-1.5 rounded-md border border-slate-300 bg-white px-3 py-1.5 text-sm font-medium text-slate-700 hover:bg-slate-50"
            >
              <RefreshCw className="h-4 w-4" />
              Refresh
            </button>
            {canEdit && (
              <button
                type="button"
                onClick={openCreateModal}
                className="inline-flex items-center gap-1.5 rounded-md bg-blue-600 px-3 py-1.5 text-sm font-medium text-white hover:bg-blue-700"
              >
                <Plus className="h-4 w-4" />
                Add Warehouse
              </button>
            )}
          </div>
        }
      />

      {actionError && (
        <div className="mb-4 flex items-center gap-2 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-sm text-rose-700">
          <ShieldAlert className="h-4 w-4 shrink-0" />
          <span>{actionError}</span>
        </div>
      )}
      {actionSuccess && (
        <div className="mb-4 rounded-md border border-emerald-200 bg-emerald-50 px-3 py-2 text-sm text-emerald-700">
          {actionSuccess}
        </div>
      )}

      <Card
        title="Fulfillment Locations"
        subtitle="Deactivation is automatically blocked while active RESERVED stock reservations exist."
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
                placeholder="Search code, name, city..."
                className="rounded-md border border-slate-300 py-1.5 pl-8 pr-2.5 text-xs focus:border-blue-500 focus:outline-none"
              />
            </div>
            <select
              value={statusFilter}
              onChange={(e) => {
                setStatusFilter(e.target.value);
                setPage(0);
              }}
              className="rounded-md border border-slate-300 px-2.5 py-1.5 text-xs focus:border-blue-500 focus:outline-none"
            >
              <option value="">All Statuses</option>
              <option value="ACTIVE">ACTIVE</option>
              <option value="MAINTENANCE">MAINTENANCE</option>
              <option value="INACTIVE">INACTIVE</option>
            </select>
          </div>
        }
      >
        {loading ? (
          <LoadingState title="Loading warehouses..." description="Querying inventory service..." />
        ) : error ? (
          <ErrorState title="Unable to Load Warehouses" message={error} onRetry={() => void loadWarehouses()} />
        ) : (
          <>
            <DataTable
              columns={columns}
              rows={warehouses}
              getRowKey={(wh) => wh.id}
              emptyMessage="No warehouses provisioned yet."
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

      {selectedWarehouse && (
        <div className="mt-6">
          <Card
            title={`Location Inventory: ${selectedWarehouse.code} — ${selectedWarehouse.name}`}
            subtitle={`${selectedWarehouse.city}, ${selectedWarehouse.country} (${selectedWarehouse.region})`}
            action={
              <button
                type="button"
                onClick={() => setSelectedWarehouse(null)}
                className="rounded border border-slate-300 px-2.5 py-1 text-xs font-medium text-slate-600 hover:bg-slate-50"
              >
                Close Stock View
              </button>
            }
          >
            {stockLoading ? (
              <LoadingState title="Loading warehouse stock..." description="Querying warehouse inventory balances..." />
            ) : (
              <DataTable
                columns={stockColumns}
                rows={warehouseStock}
                getRowKey={(s) => s.id}
                emptyMessage="No product inventory recorded at this warehouse yet."
              />
            )}
          </Card>
        </div>
      )}

      {showModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 px-4">
          <div className="w-full max-w-lg rounded-xl border border-slate-200 bg-white p-5 shadow-xl">
            <div className="flex items-center gap-2">
              <WarehouseIcon className="h-5 w-5 text-blue-600" />
              <h2 className="text-base font-semibold text-slate-900">
                {editing ? `Edit Warehouse ${editing.code}` : 'Create Warehouse'}
              </h2>
            </div>
            <form onSubmit={(e) => void handleSave(e)} className="mt-4 space-y-3">
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <div>
                  <label className="block text-xs font-medium text-slate-700">Code</label>
                  <input
                    required
                    value={code}
                    onChange={(e) => setCode(e.target.value)}
                    placeholder="WH-US-EAST-1"
                    className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 font-mono text-sm"
                  />
                </div>
                <div>
                  <label className="block text-xs font-medium text-slate-700">Status</label>
                  <select
                    value={modalStatus}
                    onChange={(e) => setModalStatus(e.target.value as WarehouseStatus)}
                    className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm"
                  >
                    <option value="ACTIVE">ACTIVE</option>
                    <option value="MAINTENANCE">MAINTENANCE</option>
                    <option value="INACTIVE">INACTIVE</option>
                  </select>
                </div>
              </div>
              <div>
                <label className="block text-xs font-medium text-slate-700">Warehouse Name</label>
                <input
                  required
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  placeholder="Newark Automated Hub"
                  className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm"
                />
              </div>
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                <div>
                  <label className="block text-xs font-medium text-slate-700">Region</label>
                  <input
                    required
                    value={region}
                    onChange={(e) => setRegion(e.target.value)}
                    placeholder="US-EAST"
                    className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm"
                  />
                </div>
                <div>
                  <label className="block text-xs font-medium text-slate-700">City</label>
                  <input
                    required
                    value={city}
                    onChange={(e) => setCity(e.target.value)}
                    placeholder="Newark"
                    className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm"
                  />
                </div>
                <div>
                  <label className="block text-xs font-medium text-slate-700">Country</label>
                  <input
                    required
                    value={country}
                    onChange={(e) => setCountry(e.target.value)}
                    placeholder="USA"
                    className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm"
                  />
                </div>
              </div>
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <div>
                  <label className="block text-xs font-medium text-slate-700">Capacity Units (Optional)</label>
                  <input
                    type="number"
                    min={1}
                    value={capacityUnits}
                    onChange={(e) => setCapacityUnits(e.target.value)}
                    placeholder="10000"
                    className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm"
                  />
                </div>
                <div>
                  <label className="block text-xs font-medium text-slate-700">Address (Optional)</label>
                  <input
                    value={address}
                    onChange={(e) => setAddress(e.target.value)}
                    placeholder="100 Logistics Blvd"
                    className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm"
                  />
                </div>
              </div>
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
                  {saving ? 'Saving...' : editing ? 'Save Changes' : 'Create Warehouse'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      <ConfirmDialog
        open={pendingStatusChange !== null}
        title={`Change Warehouse Status to ${pendingStatusChange?.nextStatus ?? ''}`}
        description={`Confirm transitioning warehouse ${pendingStatusChange?.warehouse.code ?? ''} (${pendingStatusChange?.warehouse.name ?? ''}) to ${pendingStatusChange?.nextStatus ?? ''}. Deactivation will be rejected if active RESERVED reservations exist.`}
        confirmLabel={`Set ${pendingStatusChange?.nextStatus ?? ''}`}
        tone={pendingStatusChange?.nextStatus === 'INACTIVE' ? 'danger' : 'primary'}
        busy={statusBusy}
        onCancel={() => setPendingStatusChange(null)}
        onConfirm={() => void executeStatusChange()}
      />
    </div>
  );
}
