import { useCallback, useEffect, useState } from 'react';
import { AlertTriangle, ArrowLeft, Ban, Clock, CreditCard, RefreshCw, RotateCcw } from 'lucide-react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { Timeline, TimelineEntry } from '../../components/ui/Timeline';
import { ConfirmDialog } from '../../components/inventory/ConfirmDialog';
import { OrderStatusBadge } from '../../components/orders/OrderStatusBadge';
import { Card } from '../../components/ui/Card';
import { ErrorState } from '../../components/ui/ErrorState';
import { LoadingState } from '../../components/ui/LoadingState';
import { canMutateOrders, canMutatePayments } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import { cancelOrder, fetchOrderDetail, retryOrder } from '../../services/orderApi';
import { ApiClientError } from '../../services/platformApi';
import type { OrderDetailRecord } from '../../types/order';

export function OrderDetailTab({ onChanged }: { onChanged: () => void }) {
  const { orderId } = useParams<{ orderId: string }>();
  const navigate = useNavigate();
  const { user } = useAuth();
  const canEdit = canMutateOrders(user?.roles);

  const [order, setOrder] = useState<OrderDetailRecord | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const [cancelOpen, setCancelOpen] = useState(false);
  const [cancelReason, setCancelReason] = useState('Customer requested cancellation');

  const load = useCallback(async () => {
    if (!orderId) return;
    setLoading(true);
    setError(null);
    try {
      const res = await fetchOrderDetail(orderId);
      setOrder(res.data ?? null);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Unable to fetch order details.');
    } finally {
      setLoading(false);
    }
  }, [orderId]);

  useEffect(() => {
    void load();
  }, [load]);

  const handleRetry = async () => {
    if (!order) return;
    setBusy(true);
    setActionError(null);
    try {
      const res = await retryOrder(order.id);
      setOrder(res.data ?? null);
      onChanged();
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err.message : 'Retry recovery failed.');
    } finally {
      setBusy(false);
    }
  };

  const handleConfirmCancel = async () => {
    if (!order) return;
    setBusy(true);
    setActionError(null);
    try {
      const res = await cancelOrder(order.id, cancelReason);
      setOrder(res.data ?? null);
      setCancelOpen(false);
      onChanged();
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err.message : 'Cancellation failed.');
    } finally {
      setBusy(false);
    }
  };

  if (loading && !order) {
    return <LoadingState title="Loading Order Details..." description="Fetching item reservations, timeline history, and operation intents..." />;
  }
  if (error || !order) {
    return <ErrorState title="Order unavailable" message={error ?? 'Order not found.'} onRetry={() => void load()} />;
  }

  const canRetry =
    canEdit &&
    (order.status === 'INVENTORY_FAILED' ||
      order.status === 'INVENTORY_PENDING' ||
      order.status === 'CANCELLATION_PENDING' ||
      order.status === 'PAYMENT_CONFIRMING_INVENTORY' ||
      order.status === 'COMPENSATION_REQUIRED');
  const canCancel =
    canEdit &&
    (order.status === 'CREATED' ||
      order.status === 'INVENTORY_PENDING' ||
      order.status === 'INVENTORY_RESERVED' ||
      order.status === 'INVENTORY_FAILED' ||
      order.status === 'AWAITING_PAYMENT' ||
      order.status === 'PAYMENT_FAILED' ||
      order.status === 'CANCELLATION_PENDING');
  const canPayOrder =
    canMutatePayments(user?.roles) &&
    (order.status === 'AWAITING_PAYMENT' || order.status === 'PAYMENT_FAILED');

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <button
          type="button"
          onClick={() => navigate('/orders')}
          className="inline-flex items-center gap-1.5 rounded-md border border-slate-300 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
        >
          <ArrowLeft className="h-3.5 w-3.5" />
          Back to Orders
        </button>

        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            disabled={busy}
            onClick={() => void load()}
            className="inline-flex items-center gap-1 rounded-md border border-slate-300 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
          >
            <RefreshCw className="h-3.5 w-3.5" />
            Refresh
          </button>
          {canRetry && (
            <button
              type="button"
              disabled={busy}
              onClick={() => void handleRetry()}
              className="inline-flex items-center gap-1.5 rounded-md bg-blue-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-blue-700 disabled:opacity-50"
            >
              <RotateCcw className="h-3.5 w-3.5" />
              {busy ? 'Recovering...' : 'Retry / Recover'}
            </button>
          )}
          {canPayOrder && (
            <Link
              to={`/payments/new?orderId=${order.id}`}
              className="inline-flex items-center gap-1.5 rounded-md bg-emerald-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-emerald-700"
            >
              <CreditCard className="h-3.5 w-3.5" />
              Process Payment
            </Link>
          )}
          {canCancel && (
            <button
              type="button"
              disabled={busy}
              onClick={() => setCancelOpen(true)}
              className="inline-flex items-center gap-1.5 rounded-md bg-rose-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-rose-700 disabled:opacity-50"
            >
              <Ban className="h-3.5 w-3.5" />
              Cancel Order
            </button>
          )}
        </div>
      </div>

      {actionError && (
        <div className="rounded-md border border-rose-200 bg-rose-50 px-3.5 py-2.5 text-xs text-rose-700">
          {actionError}
        </div>
      )}

      {order.failureReason && (
        <div className="flex items-start gap-2.5 rounded-lg border border-rose-200 bg-rose-50 px-4 py-3 text-xs text-rose-800">
          <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-rose-600" />
          <div>
            <div className="font-semibold">Orchestration Failure Diagnostic</div>
            <div className="mt-0.5">{order.failureReason}</div>
          </div>
        </div>
      )}

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
        <Card title={order.orderNumber} subtitle={`Order ID: ${order.id}`} action={<OrderStatusBadge status={order.status} />}>
          <dl className="space-y-2 text-xs">
            <div className="flex justify-between">
              <dt className="text-slate-500">Primary Warehouse</dt>
              <dd className="font-mono font-semibold text-slate-900">{order.warehouseCode}</dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-slate-500">Created By</dt>
              <dd className="text-slate-800">{order.createdByEmail || '—'}</dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-slate-500">Reservation TTL</dt>
              <dd className="font-mono text-slate-800">
                {order.reservationExpiresAt ? new Date(order.reservationExpiresAt).toLocaleString() : '—'}
              </dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-slate-500">Correlation ID</dt>
              <dd className="font-mono text-slate-700">{order.correlationId || '—'}</dd>
            </div>
            {order.notes && (
              <div className="border-t border-slate-100 pt-2">
                <dt className="text-slate-500">Notes</dt>
                <dd className="mt-0.5 text-slate-800">{order.notes}</dd>
              </div>
            )}
            {order.cancellationReason && (
              <div className="border-t border-slate-100 pt-2">
                <dt className="text-slate-500">Cancellation Reason</dt>
                <dd className="mt-0.5 text-rose-700">{order.cancellationReason}</dd>
              </div>
            )}
          </dl>
        </Card>

        <Card title="Customer Snapshot" subtitle={order.customer.customerCode}>
          <dl className="space-y-2 text-xs">
            <div className="flex justify-between">
              <dt className="text-slate-500">Full Name</dt>
              <dd className="font-medium text-slate-900">{order.customer.fullName}</dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-slate-500">Email</dt>
              <dd className="text-slate-800">{order.customer.email}</dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-slate-500">Company</dt>
              <dd className="text-slate-800">{order.customer.companyName || '—'}</dd>
            </div>
            <div className="border-t border-slate-100 pt-2">
              <dt className="text-slate-500">Shipping Address</dt>
              <dd className="mt-0.5 text-slate-800">{order.customer.shippingAddress || '—'}</dd>
            </div>
          </dl>
        </Card>

        <Card title="Monetary Summary" subtitle={`Immutable pricing in ${order.currency}`}>
          <dl className="space-y-2 text-xs">
            <div className="flex justify-between">
              <dt className="text-slate-500">Subtotal</dt>
              <dd className="font-mono text-slate-800">{order.currency} {Number(order.subtotalAmount).toFixed(2)}</dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-slate-500">Tax</dt>
              <dd className="font-mono text-slate-800">{order.currency} {Number(order.taxAmount).toFixed(2)}</dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-slate-500">Shipping</dt>
              <dd className="font-mono text-slate-800">{order.currency} {Number(order.shippingAmount).toFixed(2)}</dd>
            </div>
            <div className="flex justify-between border-t border-slate-200 pt-2 text-sm font-semibold">
              <dt className="text-slate-900">Order Total</dt>
              <dd className="font-mono text-slate-900">{order.currency} {Number(order.totalAmount).toFixed(2)}</dd>
            </div>
            <div className="mt-2 space-y-1.5 border-t border-slate-100 pt-2 text-xs">
              <div className="flex justify-between">
                <dt className="text-slate-500">Payment Status</dt>
                <dd className="font-mono font-semibold text-slate-800">{order.paymentStatus ?? 'UNPAID'}</dd>
              </div>
              <div className="flex justify-between">
                <dt className="text-slate-500">Paid / Refunded</dt>
                <dd className="font-mono text-slate-800">
                  {order.currency} {Number(order.paidAmount ?? 0).toFixed(2)} / {order.currency}{' '}
                  {Number(order.refundedAmount ?? 0).toFixed(2)}
                </dd>
              </div>
              {order.paymentId && canMutatePayments(user?.roles) && (
                <div className="pt-1">
                  <Link
                    to={`/payments/${order.paymentId}`}
                    className="inline-flex items-center gap-1 text-xs font-medium text-blue-700 hover:underline"
                  >
                    <CreditCard className="h-3.5 w-3.5" />
                    Inspect Linked Payment →
                  </Link>
                </div>
              )}
            </div>
          </dl>
        </Card>
      </div>

      <Card title="Line Items & Inventory Reservations" subtitle="Authoritative catalog price snapshots and per-item allocations.">
        <div className="overflow-x-auto">
          <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
            <thead className="bg-slate-50 text-xs font-semibold uppercase tracking-wide text-slate-500">
              <tr>
                <th className="px-3 py-2">#</th>
                <th className="px-3 py-2">SKU / Product</th>
                <th className="px-3 py-2">Warehouse</th>
                <th className="px-3 py-2 text-right">Unit Price</th>
                <th className="px-3 py-2 text-right">Qty</th>
                <th className="px-3 py-2 text-right">Line Total</th>
                <th className="px-3 py-2">Reservation Status</th>
                <th className="px-3 py-2">Reservation ID / Key</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200 bg-white">
              {order.items.map((item) => (
                <tr key={item.id}>
                  <td className="px-3 py-2.5 font-mono text-xs text-slate-500">{item.lineNumber}</td>
                  <td className="px-3 py-2.5">
                    <div className="font-mono text-xs font-semibold text-slate-900">{item.sku}</div>
                    <div className="text-xs text-slate-600">{item.productName}</div>
                  </td>
                  <td className="px-3 py-2.5 font-mono text-xs text-slate-800">{item.warehouseCode}</td>
                  <td className="px-3 py-2.5 text-right font-mono text-xs text-slate-800">
                    {item.currency} {Number(item.unitPrice).toFixed(2)}
                  </td>
                  <td className="px-3 py-2.5 text-right font-mono text-xs font-semibold">{item.quantity}</td>
                  <td className="px-3 py-2.5 text-right font-mono text-xs font-semibold text-slate-900">
                    {item.currency} {Number(item.lineTotalAmount).toFixed(2)}
                  </td>
                  <td className="px-3 py-2.5">
                    <OrderStatusBadge status={item.reservationStatus} />
                    {item.failureReason && (
                      <div className="mt-1 max-w-[200px] text-[11px] text-rose-600">{item.failureReason}</div>
                    )}
                  </td>
                  <td className="px-3 py-2.5 font-mono text-[11px] text-slate-600">
                    <div>{item.reservationId ?? '—'}</div>
                    <div className="text-slate-400 truncate max-w-[220px]" title={item.reservationIdempotencyKey}>
                      {item.reservationIdempotencyKey}
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Card>

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <Card title="Order Status Timeline" subtitle="Auditable state transitions with actor and correlation attribution.">
          <Timeline label="Order status history">
            {order.statusHistory.map((h) => (
              <TimelineEntry key={h.id}>
                <Clock className="mt-0.5 h-3.5 w-3.5 shrink-0 text-slate-400" />
                <div className="flex-1">
                  <div className="flex flex-wrap items-center gap-1.5">
                    {h.fromStatus && (
                      <>
                        <OrderStatusBadge status={h.fromStatus} />
                        <span className="text-slate-400">→</span>
                      </>
                    )}
                    <OrderStatusBadge status={h.toStatus} />
                    <span className="ml-auto text-[11px] text-slate-500">
                      {new Date(h.occurredAt).toLocaleString()}
                    </span>
                  </div>
                  {h.reason && <div className="mt-1 text-slate-700">{h.reason}</div>}
                  <div className="mt-0.5 text-[11px] text-slate-500">
                    Actor: {h.actorEmail || h.actorUserId || 'SYSTEM'}
                    {h.correlationId ? ` · corr: ${h.correlationId}` : ''}
                  </div>
                </div>
              </TimelineEntry>
            ))}
          </Timeline>
        </Card>

        <Card title="Operation Intents Ledger" subtitle="Persisted pre-call intents enabling idempotent retries and crash recovery.">
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-slate-200 text-left text-xs">
              <thead className="bg-slate-50 font-semibold uppercase tracking-wide text-slate-500">
                <tr>
                  <th className="px-2.5 py-2">Operation</th>
                  <th className="px-2.5 py-2">Status</th>
                  <th className="px-2.5 py-2">Attempts</th>
                  <th className="px-2.5 py-2">Diagnostic / Key</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 bg-white">
                {order.operationIntents.map((intent) => (
                  <tr key={intent.id}>
                    <td className="px-2.5 py-2 font-mono font-semibold text-slate-800">{intent.operationType}</td>
                    <td className="px-2.5 py-2">
                      <OrderStatusBadge status={intent.status} />
                    </td>
                    <td className="px-2.5 py-2 font-mono">
                      {intent.attemptCount}/{intent.maxAttempts}
                    </td>
                    <td className="px-2.5 py-2">
                      <div className="font-mono text-[11px] text-slate-500 truncate max-w-[200px]" title={intent.idempotencyKey}>
                        {intent.idempotencyKey}
                      </div>
                      {intent.lastErrorMessage && (
                        <div className="text-[11px] text-rose-600">{intent.lastErrorCode}: {intent.lastErrorMessage}</div>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </Card>
      </div>

      <ConfirmDialog
        open={cancelOpen}
        title={`Cancel ${order.orderNumber}`}
        description="This transitions the order through CANCELLATION_PENDING and releases all reserved inventory units across warehouses."
        confirmLabel="Confirm Cancellation"
        tone="danger"
        busy={busy}
        onCancel={() => setCancelOpen(false)}
        onConfirm={() => void handleConfirmCancel()}
      />

      {cancelOpen && (
        <div className="fixed inset-x-0 bottom-6 z-50 mx-auto max-w-md px-4 pointer-events-none">
          <div className="pointer-events-auto rounded-lg border border-slate-200 bg-white p-3 shadow-lg">
            <label className="mb-1 block text-xs font-medium text-slate-700">Cancellation Reason</label>
            <input
              value={cancelReason}
              onChange={(e) => setCancelReason(e.target.value)}
              maxLength={500}
              className="w-full rounded border border-slate-300 px-2.5 py-1.5 text-xs"
            />
          </div>
        </div>
      )}
    </div>
  );
}
