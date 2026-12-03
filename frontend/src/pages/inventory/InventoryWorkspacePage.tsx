import { useCallback, useEffect, useState } from 'react';
import {
  AlertTriangle,
  Boxes,
  CheckCircle2,
  Lock,
  Package,
  PackageX,
  RefreshCw,
  Warehouse,
} from 'lucide-react';
import { Route, Routes } from 'react-router-dom';
import { fetchInventorySummary } from '../../services/inventoryApi';
import { ApiClientError } from '../../services/platformApi';
import type { InventorySummaryMetrics } from '../../types/inventory';
import { InventorySubNav } from '../../components/inventory/InventorySubNav';
import { MetricCard } from '../../components/ui/MetricCard';
import { PageHeader } from '../../components/ui/PageHeader';
import { StatusBadge } from '../../components/ui/StatusBadge';
import { CategoriesTab } from './CategoriesTab';
import { InventoryStockTab } from './InventoryStockTab';
import { MovementsTab } from './MovementsTab';
import { ProductsCatalogTab } from './ProductsCatalogTab';
import { ReservationsTab } from './ReservationsTab';
import { StockOperationsTab } from './StockOperationsTab';

export function InventoryWorkspacePage() {
  const [summary, setSummary] = useState<InventorySummaryMetrics | null>(null);
  const [summaryError, setSummaryError] = useState<string | null>(null);
  const [loadingSummary, setLoadingSummary] = useState(true);

  const loadSummary = useCallback(async () => {
    setLoadingSummary(true);
    setSummaryError(null);
    try {
      const res = await fetchInventorySummary();
      setSummary(res.data ?? null);
    } catch (err) {
      setSummaryError(err instanceof ApiClientError ? err.message : 'Unable to fetch inventory summary.');
    } finally {
      setLoadingSummary(false);
    }
  }, []);

  useEffect(() => {
    void loadSummary();
  }, [loadSummary]);

  const fmt = (val?: number | null) => (summary ? String(val ?? 0) : loadingSummary ? '—' : '0');

  return (
    <div>
      <PageHeader
        title="Inventory Operations"
        description="Multi-warehouse stock ledger, SKU catalog, atomic warehouse transfers, and pessimistic-locked reservation engine."
        breadcrumbs={[{ label: 'Operations' }, { label: 'Inventory' }]}
        badge={<StatusBadge status="ACTIVE" label="Phase 3 Live" />}
        actions={
          <button
            type="button"
            onClick={() => void loadSummary()}
            className="inline-flex items-center gap-1.5 rounded-md border border-slate-300 bg-white px-3 py-1.5 text-sm font-medium text-slate-700 hover:bg-slate-50"
          >
            <RefreshCw className="h-4 w-4" />
            Refresh KPIs
          </button>
        }
      />

      {summaryError && (
        <div className="mb-4 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700">
          {summaryError}
        </div>
      )}

      <div className="mb-6 grid grid-cols-2 gap-3 sm:grid-cols-4 xl:grid-cols-7">
        <MetricCard
          label="Active Products"
          value={fmt(summary?.activeProducts)}
          detail={summary ? `${summary.totalProducts} total SKUs` : 'Master catalog'}
          icon={Package}
          tone="default"
        />
        <MetricCard
          label="Active Warehouses"
          value={fmt(summary?.activeWarehouses)}
          detail={summary ? `${summary.totalWarehouses} locations` : 'Fulfillment sites'}
          icon={Warehouse}
          tone="default"
        />
        <MetricCard
          label="On-Hand Qty"
          value={fmt(summary?.totalOnHand)}
          detail="Total physical stock"
          icon={Boxes}
          tone="default"
        />
        <MetricCard
          label="Available Qty"
          value={fmt(summary?.totalAvailable)}
          detail="On-hand minus reserved"
          icon={CheckCircle2}
          tone="success"
        />
        <MetricCard
          label="Reserved Qty"
          value={fmt(summary?.totalReserved)}
          detail={summary ? `${summary.activeReservations} active holds` : 'Allocated stock'}
          icon={Lock}
          tone="warning"
        />
        <MetricCard
          label="Low-Stock SKUs"
          value={fmt(summary?.lowStockProducts)}
          detail="At or below threshold"
          icon={AlertTriangle}
          tone={summary && summary.lowStockProducts > 0 ? 'warning' : 'muted'}
        />
        <MetricCard
          label="Out-of-Stock SKUs"
          value={fmt(summary?.outOfStockProducts)}
          detail="Zero available units"
          icon={PackageX}
          tone={summary && summary.outOfStockProducts > 0 ? 'danger' : 'muted'}
        />
      </div>

      <InventorySubNav />

      <Routes>
        <Route index element={<InventoryStockTab />} />
        <Route path="products" element={<ProductsCatalogTab onInventoryChanged={() => void loadSummary()} />} />
        <Route path="categories" element={<CategoriesTab />} />
        <Route path="receive" element={<StockOperationsTab mode="receive" onInventoryChanged={() => void loadSummary()} />} />
        <Route path="adjust" element={<StockOperationsTab mode="adjust" onInventoryChanged={() => void loadSummary()} />} />
        <Route path="transfers" element={<StockOperationsTab mode="transfer" onInventoryChanged={() => void loadSummary()} />} />
        <Route path="reservations" element={<ReservationsTab onInventoryChanged={() => void loadSummary()} />} />
        <Route path="movements" element={<MovementsTab />} />
      </Routes>
    </div>
  );
}
