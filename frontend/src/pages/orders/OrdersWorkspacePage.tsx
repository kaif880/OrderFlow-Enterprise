import { useCallback, useEffect, useState } from 'react';
import {
  AlertTriangle,
  CheckCircle2,
  Clock,
  DollarSign,
  RefreshCw,
  ShoppingCart,
  Users,
  XCircle,
} from 'lucide-react';
import { Route, Routes } from 'react-router-dom';
import { OrderSubNav } from '../../components/orders/OrderSubNav';
import { MetricCard } from '../../components/ui/MetricCard';
import { PageHeader } from '../../components/ui/PageHeader';
import { StatusBadge } from '../../components/ui/StatusBadge';
import { canMutateOrders } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import { fetchOrderSummary, runOrderReconciliation } from '../../services/orderApi';
import { ApiClientError } from '../../services/platformApi';
import type { OrderMetricsSummary } from '../../types/order';
import { CreateOrderTab } from './CreateOrderTab';
import { CustomersTab } from './CustomersTab';
import { OrderDetailTab } from './OrderDetailTab';
import { OrdersListTab } from './OrdersListTab';
import { OrdersRecoveryTab } from './OrdersRecoveryTab';

export function OrdersWorkspacePage() {
  const { user } = useAuth();
  const canEdit = canMutateOrders(user?.roles);

  const [summary, setSummary] = useState<OrderMetricsSummary | null>(null);
  const [summaryError, setSummaryError] = useState<string | null>(null);
  const [loadingSummary, setLoadingSummary] = useState(true);
  const [reconcileNotice, setReconcileNotice] = useState<string | null>(null);
  const [reconciling, setReconciling] = useState(false);

  const loadSummary = useCallback(async () => {
    setLoadingSummary(true);
    setSummaryError(null);
    try {
      const res = await fetchOrderSummary();
      setSummary(res.data ?? null);
    } catch (err) {
      setSummaryError(err instanceof ApiClientError ? err.message : 'Unable to fetch order summary.');
    } finally {
      setLoadingSummary(false);
    }
  }, []);

  useEffect(() => {
    void loadSummary();
  }, [loadSummary]);

  const handleReconcile = async () => {
    setReconciling(true);
    setReconcileNotice(null);
    try {
      const res = await runOrderReconciliation();
      const d = res.data;
      setReconcileNotice(
        `Reconciliation sweep finished: intents=${d?.intentsProcessed ?? 0}, orders=${d?.ordersReconciled ?? 0}, expired=${d?.expiredOrdersClosed ?? 0}.`
      );
      await loadSummary();
    } catch (err) {
      setSummaryError(err instanceof ApiClientError ? err.message : 'Reconciliation trigger failed.');
    } finally {
      setReconciling(false);
    }
  };

  const fmt = (val?: number | null) => (summary ? String(val ?? 0) : loadingSummary ? '—' : '0');

  return (
    <div>
      <PageHeader
        title="Order Processing Engine"
        description="Server-validated order submission, intent-backed multi-warehouse reservations, compensation, and recovery."
        breadcrumbs={[{ label: 'Operations' }, { label: 'Orders' }]}
        badge={<StatusBadge status="ACTIVE" label="Phase 5 Integrated" />}
        actions={
          <div className="flex items-center gap-2">
            {canEdit && (
              <button
                type="button"
                disabled={reconciling}
                onClick={() => void handleReconcile()}
                className="inline-flex items-center gap-1.5 rounded-md border border-slate-300 bg-white px-3 py-1.5 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50"
              >
                <RefreshCw className={`h-4 w-4 ${reconciling ? 'animate-spin' : ''}`} />
                Run Reconciler
              </button>
            )}
            <button
              type="button"
              onClick={() => void loadSummary()}
              className="inline-flex items-center gap-1.5 rounded-md border border-slate-300 bg-white px-3 py-1.5 text-sm font-medium text-slate-700 hover:bg-slate-50"
            >
              <RefreshCw className="h-4 w-4" />
              Refresh KPIs
            </button>
          </div>
        }
      />

      {summaryError && (
        <div className="mb-4 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700">
          {summaryError}
        </div>
      )}

      {reconcileNotice && (
        <div className="mb-4 rounded-md border border-blue-200 bg-blue-50 px-3 py-2 text-xs text-blue-800">
          {reconcileNotice}
        </div>
      )}

      <div className="mb-6 grid grid-cols-2 gap-3 sm:grid-cols-3 xl:grid-cols-6">
        <MetricCard
          label="Total Orders"
          value={fmt(summary?.totalOrders)}
          detail="Durable order records"
          icon={ShoppingCart}
          tone="default"
        />
        <MetricCard
          label="Awaiting Payment"
          value={fmt(summary?.awaitingPaymentCount)}
          detail={
            summary
              ? `USD ${Number(summary.awaitingPaymentTotalValue).toFixed(2)}`
              : 'Reserved & ready'
          }
          icon={CheckCircle2}
          tone="success"
        />
        <MetricCard
          label="In-Flight Pending"
          value={fmt((summary?.inventoryPendingCount ?? 0) + (summary?.cancellationPendingCount ?? 0) + (summary?.paymentPendingCount ?? 0))}
          detail={summary ? `${summary.confirmedCount ?? 0} confirmed · ${summary.recoverableIntentCount} intents` : 'Reconciler queue'}
          icon={Clock}
          tone="default"
        />
        <MetricCard
          label="Failed / Recovery"
          value={fmt((summary?.inventoryFailedCount ?? 0) + (summary?.compensationRequiredCount ?? 0))}
          detail="Requires retry, payment, or cancel"
          icon={AlertTriangle}
          tone={(summary?.inventoryFailedCount ?? 0) + (summary?.compensationRequiredCount ?? 0) > 0 ? 'warning' : 'default'}
        />
        <MetricCard
          label="Cancelled / Expired"
          value={fmt((summary?.cancelledCount ?? 0) + (summary?.expiredCount ?? 0))}
          detail={summary ? `${summary.cancelledCount} cancel · ${summary.expiredCount} exp` : 'Terminal released'}
          icon={XCircle}
          tone="default"
        />
        <MetricCard
          label="Active Customers"
          value={fmt(summary?.activeCustomers)}
          detail="Enabled buyer profiles"
          icon={Users}
          tone="default"
        />
      </div>

      <OrderSubNav />

      <Routes>
        <Route index element={<OrdersListTab />} />
        <Route path="new" element={<CreateOrderTab onChanged={() => void loadSummary()} />} />
        <Route path="customers" element={<CustomersTab onChanged={() => void loadSummary()} />} />
        <Route path="recovery" element={<OrdersRecoveryTab onChanged={() => void loadSummary()} />} />
        <Route path=":orderId" element={<OrderDetailTab onChanged={() => void loadSummary()} />} />
      </Routes>

      {summary && summary.awaitingPaymentCount > 0 && (
        <div className="mt-4 hidden">
          <DollarSign className="h-3 w-3" />
        </div>
      )}
    </div>
  );
}
