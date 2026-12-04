import { useState, type ReactNode } from 'react';
import { Activity, ArrowRight, Boxes, CircleAlert, PackageCheck, RefreshCw, Warehouse } from 'lucide-react';
import { Link } from 'react-router-dom';
import { orderStatusRows } from '../config/overviewMetrics';
import { hasAllowedRole, MODULE_ALLOWED_ROLES } from '../config/rbac';
import { useAuth } from '../context/AuthContext';
import { useResource, type Resource } from '../context/useResource';
import { fetchEventSummary } from '../services/eventMonitorApi';
import { fetchIncidentSummary } from '../services/incidentsApi';
import { fetchInventorySummary, fetchLowStock } from '../services/inventoryApi';
import { fetchOrders, fetchOrderSummary } from '../services/orderApi';
import { fetchPaymentSummary } from '../services/paymentApi';
import { fetchPlatformHealth } from '../services/platformApi';
import { PageHeader } from '../components/ui/PageHeader';
import { StatusBadge } from '../components/ui/StatusBadge';
import { OrderStatusBadge } from '../components/orders/OrderStatusBadge';

const count = new Intl.NumberFormat();
const getOrders = (signal: AbortSignal) => fetchOrderSummary(signal).then(({ data }) => data ?? null);
const getRecent = (signal: AbortSignal) => fetchOrders({ size: 6, sortBy: 'updatedAt', sortDir: 'desc' }, signal).then(({ data }) => data?.content ?? null);
const getInventory = (signal: AbortSignal) => fetchInventorySummary(signal).then(({ data }) => data ?? null);
const getLowStock = (signal: AbortSignal) => fetchLowStock(5, signal).then(({ data }) => data ?? null);
const getPayments = (signal: AbortSignal) => fetchPaymentSummary(signal).then(({ data }) => data ?? null);
const getHealth = (signal: AbortSignal) => fetchPlatformHealth(signal).then(({ data }) => data ?? null);

function Panel({ title, description, link, action, children }: {
  title: string; description: string; link?: string; action?: string; children: ReactNode;
}) {
  return (
    <section className="dashboard-panel">
      <div className="panel-heading">
        <div><h2>{title}</h2><p>{description}</p></div>
        {link && <Link to={link} className="text-link panel-action">{action} <ArrowRight size={14} aria-hidden="true" /></Link>}
      </div>
      {children}
    </section>
  );
}

function Result<T>({ result, children }: { result: Resource<T>; children: (data: T) => ReactNode }) {
  if (result.data !== null) return children(result.data);
  if (result.loading) return <div className="panel-skeleton" role="status" aria-label="Loading data"><i /><i /><i /></div>;
  return <p className="quiet-message" role="status">Data unavailable. Use Refresh to try again.</p>;
}

function KPI({ title, value, foot, icon, to }: { title: string; value?: number; foot: string; icon: ReactNode; to: string }) {
  const content = <>
      <span className="kpi-icon">{icon}</span>
      <span className="kpi-label">{title}</span>
      <span className="kpi-value">{value === undefined ? '—' : count.format(value)}</span>
      <span className="kpi-foot">{foot}</span>
  </>;
  return to.startsWith('#') ? <a className="dashboard-kpi" href={to}>{content}</a>
    : <Link className="dashboard-kpi" to={to}>{content}</Link>;
}

function PaymentPanel({ refresh }: { refresh: number }) {
  const payments = useResource(getPayments, refresh);
  return (
    <Panel title="Payments & refunds" description="Counts across all payment records" link="/payments" action="View payments">
      <Result result={payments}>{(data) => <dl className="overview-stat-list">
        <div><dt>Payments in captured status</dt><dd>{count.format(data.capturedPaymentsCount)}</dd></div>
        <div><dt>Refund records</dt><dd>{count.format(data.totalRefundCount)}</dd></div>
        <div><dt>Failed payments</dt><dd>{count.format(data.failedPaymentsCount)}</dd></div>
        <div><dt>Recoverable attempts</dt><dd>{count.format(data.recoverableAttemptCount)}</dd></div>
      </dl>}</Result>
    </Panel>
  );
}

function IncidentPanel({ refresh, canSeeEvents }: { refresh: number; canSeeEvents: boolean }) {
  const incidents = useResource(fetchIncidentSummary, refresh);
  return (
    <Panel title="Incidents & exceptions" description="Active and failed operations" link="/incidents" action="View incidents">
      <Result result={incidents}>{(data) => <dl className="overview-stat-list">
        <div><dt>Active incidents</dt><dd>{count.format(data.openCount + data.acknowledgedCount)}</dd></div>
        <div><dt>Critical open incidents</dt><dd>{count.format(data.criticalOpenCount)}</dd></div>
        {canSeeEvents && <>
          <div><dt>Failed outbox events</dt><dd>{count.format(data.failedOutboxCount)}</dd></div>
          <div><dt>Dead-lettered events</dt><dd>{count.format(data.deadLetterInboxCount)}</dd></div>
          <div><dt>Sagas needing intervention</dt><dd>{count.format(data.manualInterventionSagas)}</dd></div>
        </>}
      </dl>}</Result>
    </Panel>
  );
}

function SagaPanel({ refresh }: { refresh: number }) {
  const sagas = useResource(fetchEventSummary, refresh);
  return <Panel title="Saga execution" description="Workflow states across all executions" link="/events" action="View Sagas">
    <Result result={sagas}>{(data) => <dl className="overview-stat-list">
      <div><dt>Total executions</dt><dd>{count.format(data.totalSagas)}</dd></div>
      <div><dt>Active executions</dt><dd>{count.format(data.activeSagas)}</dd></div>
      <div><dt>Completed</dt><dd>{count.format(data.completedSagas)}</dd></div>
      <div><dt>Compensating or compensated</dt><dd>{count.format(data.compensatingSagas + data.compensatedSagas)}</dd></div>
      <div><dt>Failed</dt><dd>{count.format(data.failedSagas)}</dd></div>
    </dl>}</Result>
  </Panel>;
}

export function OverviewPage() {
  const { user } = useAuth();
  const [refresh, setRefresh] = useState(0);
  const orders = useResource(getOrders, refresh);
  const recent = useResource(getRecent, refresh);
  const inventory = useResource(getInventory, refresh);
  const lowStock = useResource(getLowStock, refresh);
  const health = useResource(getHealth, refresh);
  const canSeeEvents = hasAllowedRole(user?.roles, MODULE_ALLOWED_ROLES.events);
  const date = health.data?.checkedAt;

  return (
    <div className="overview-page">
      <PageHeader title="Operations overview" description="Track orders, inventory, and exceptions across your operations."
        breadcrumbs={[{ label: 'Workspace' }, { label: 'Overview' }]}
        actions={<button className="secondary-button" type="button" onClick={() => setRefresh((value) => value + 1)}>
          <RefreshCw size={15} aria-hidden="true" />Refresh
        </button>} />

      <section className="overview-kpis" aria-label="Key operational metrics">
        <KPI title="Total orders" value={orders.data?.totalOrders} foot={orders.data ? `${count.format(orders.data.awaitingPaymentCount)} awaiting payment` : 'Order summary'} icon={<PackageCheck size={18} aria-hidden="true" />} to="/orders" />
        <KPI title="Available stock" value={inventory.data?.totalAvailable} foot="Units across warehouses" icon={<Boxes size={18} aria-hidden="true" />} to="/inventory" />
        <KPI title="Low-stock products" value={inventory.data?.lowStockProducts} foot={inventory.data ? `${count.format(inventory.data.outOfStockProducts)} out of stock` : 'Inventory alerts'} icon={<Warehouse size={18} aria-hidden="true" />} to="/inventory" />
        <KPI title="Healthy services" value={health.data?.healthyServices} foot={health.data ? `Of ${health.data.totalServices} downstream services` : 'Latest platform check'} icon={<Activity size={18} aria-hidden="true" />} to="#service-health" />
      </section>

      <div className="overview-grid">
        <div className="overview-column">
        <Panel title="Order status" description="Orders by current workflow state · count" link="/orders" action="View orders">
          <Result result={orders}>{(data) => {
            const segments = orderStatusRows(data);
            const scale = Math.max(1, ...segments.map((segment) => segment.count));
            if (segments.length === 0) return <p className="quiet-message">Order status will appear when orders are created.</p>;
            return <ul className="order-chart" aria-label="Order status distribution">
              {segments.map(({ label, count: value, tone }) => (
                <li key={label}>
                  <span>{label}</span>
                  <span className="chart-track" aria-hidden="true"><span className={`chart-bar chart-bar--${tone}`} style={{ width: `${value / scale * 100}%` }} /></span>
                  <strong>{count.format(value)}</strong>
                </li>
              ))}
            </ul>;
          }}</Result>
        </Panel>

        <Panel title="Recent activity" description="Most recently updated orders" link="/orders" action="View orders">
          <Result result={recent}>{(items) => items.length === 0 ? <p className="quiet-message">No order activity yet.</p> :
            <div className="recent-orders">
              {items.map((order) => (
                <Link className="recent-order" to={`/orders/${order.id}`} key={order.id}>
                  <span><strong>{order.orderNumber}</strong><small>{order.customerName}</small></span>
                  <OrderStatusBadge status={order.status} />
                  <time dateTime={order.updatedAt}>{new Date(order.updatedAt).toLocaleDateString()}</time>
                </Link>
              ))}
            </div>}</Result>
        </Panel>

        </div>
        <div className="overview-column">
        <div id="service-health">
          <Panel title="Service health" description={date ? `Checked at ${new Date(date).toLocaleTimeString()}` : 'Latest Gateway probes'}>
            <Result result={health}>{(data) => <ul className="overview-health">
              <li><span>API Gateway</span><StatusBadge status={data.gatewayStatus} /></li>
              {data.services.map((service) => <li key={service.serviceId}>
                <span title={service.error ?? undefined}>{service.displayName}</span>
                <span className="flex flex-wrap justify-end items-center gap-2">
                  {service.latencyMs != null && <span className="muted text-xs">{service.latencyMs} ms</span>}
                  <StatusBadge status={service.status} />
                </span>
              </li>)}
            </ul>}</Result>
          </Panel>
        </div>

        <Panel title="Low-stock alerts" description="Stock at or below its reorder threshold" link="/inventory" action="View stock">
          <Result result={lowStock}>{({ content }) => content.length === 0 ? <p className="quiet-message">No stock balances are at their reorder threshold.</p> :
            <ul className="low-stock-list">{content.map((item) => <li key={`${item.productId}:${item.warehouseId}`}>
              <CircleAlert size={16} className="stock-alert-icon" aria-hidden="true" />
              <span><strong>{item.productName}</strong><small>{item.sku} · {item.warehouseCode}</small></span>
              <span className="stock-available">{count.format(item.availableQuantity)} left</span>
            </li>)}</ul>}</Result>
        </Panel>
        </div>
      </div>
      <div className="overview-more">
        {hasAllowedRole(user?.roles, MODULE_ALLOWED_ROLES.payments) && <PaymentPanel refresh={refresh} />}
        {hasAllowedRole(user?.roles, MODULE_ALLOWED_ROLES.incidents) && <IncidentPanel refresh={refresh} canSeeEvents={canSeeEvents} />}
        {canSeeEvents && <SagaPanel refresh={refresh} />}
      </div>
    </div>
  );
}
