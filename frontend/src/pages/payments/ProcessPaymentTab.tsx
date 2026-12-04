import { useCallback, useEffect, useState } from 'react';
import { RefreshCw, ShieldAlert, ShieldCheck } from 'lucide-react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { ConfirmDialog } from '../../components/inventory/ConfirmDialog';
import { OrderStatusBadge } from '../../components/orders/OrderStatusBadge';
import { Card } from '../../components/ui/Card';
import { ErrorState } from '../../components/ui/ErrorState';
import { LoadingState } from '../../components/ui/LoadingState';
import { canMutatePayments } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import { fetchOrders } from '../../services/orderApi';
import { createPayment, fetchSimulationCapabilities } from '../../services/paymentApi';
import { ApiClientError } from '../../services/platformApi';
import type { OrderSummaryRow } from '../../types/order';
import type { SimulationCapabilities, SimulationScenario } from '../../types/payment';

function newIdemKey() {
  return `pay-ui-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`;
}

export function ProcessPaymentTab({ onChanged }: { onChanged: () => void }) {
  const { user } = useAuth();
  const canPay = canMutatePayments(user?.roles);
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const preselectedOrderId = searchParams.get('orderId') ?? '';

  const [orders, setOrders] = useState<OrderSummaryRow[]>([]);
  const [simCaps, setSimCaps] = useState<SimulationCapabilities>({
    controlsEnabled: false,
    supportedScenarios: ['SUCCESS'],
  });
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [orderId, setOrderId] = useState(preselectedOrderId);
  const [paymentMethod, setPaymentMethod] = useState('SIMULATED_CARD');
  const [paymentTokenRef, setPaymentTokenRef] = useState('SIM-TOK-VISA-4242');
  const [captureImmediately, setCaptureImmediately] = useState(true);
  const [simulationScenario, setSimulationScenario] = useState<SimulationScenario>('SUCCESS');
  const [idempotencyKey, setIdempotencyKey] = useState(newIdemKey);

  const [confirmOpen, setConfirmOpen] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);

  const loadContext = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [ordersRes, simRes] = await Promise.all([
        fetchOrders({ size: 50, sortBy: 'createdAt', sortDir: 'desc' }),
        fetchSimulationCapabilities(),
      ]);
      const eligible = (ordersRes.data?.content ?? []).filter(
        (o) => o.status === 'AWAITING_PAYMENT' || o.status === 'PAYMENT_FAILED'
      );
      setOrders(eligible);
      if (preselectedOrderId && eligible.some((o) => o.id === preselectedOrderId)) {
        setOrderId(preselectedOrderId);
      } else if (!orderId && eligible.length > 0) {
        setOrderId(eligible[0].id);
      }
      if (simRes.data) {
        setSimCaps(simRes.data);
      }
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Unable to load eligible orders.');
    } finally {
      setLoading(false);
    }
  }, [preselectedOrderId, orderId]);

  useEffect(() => {
    void loadContext();
  }, [loadContext]);

  const selectedOrder = orders.find((o) => o.id === orderId) ?? null;

  const validateBeforeConfirm = () => {
    setSubmitError(null);
    if (!canPay) {
      setSubmitError('Only ADMIN or FINANCE_MANAGER roles can process payments.');
      return;
    }
    if (!selectedOrder) {
      setSubmitError('Select an eligible order awaiting payment.');
      return;
    }
    if (!paymentTokenRef.trim() || paymentTokenRef.trim().length < 4) {
      setSubmitError('Provide a non-sensitive simulated token reference (e.g. SIM-TOK-VISA-4242).');
      return;
    }
    if (!idempotencyKey.trim() || idempotencyKey.trim().length < 4) {
      setSubmitError('Idempotency key must be at least 4 characters.');
      return;
    }
    setConfirmOpen(true);
  };

  const handleSubmit = async () => {
    if (!selectedOrder) return;
    setSubmitting(true);
    setSubmitError(null);
    try {
      const res = await createPayment({
        orderId: selectedOrder.id,
        idempotencyKey: idempotencyKey.trim(),
        paymentMethod,
        paymentTokenRef: paymentTokenRef.trim(),
        captureImmediately,
        simulationScenario: simCaps.controlsEnabled ? simulationScenario : 'SUCCESS',
      });
      setConfirmOpen(false);
      onChanged();
      if (res.data?.id) {
        navigate(`/payments/${res.data.id}`);
      } else {
        navigate('/payments');
      }
    } catch (err) {
      setConfirmOpen(false);
      setSubmitError(err instanceof ApiClientError ? err.message : 'Payment submission failed.');
    } finally {
      setSubmitting(false);
    }
  };

  if (loading) {
    return <LoadingState title="Loading Payment Terminal..." description="Fetching eligible orders and simulation policy..." />;
  }
  if (error) {
    return <ErrorState title="Payment terminal unavailable" message={error} onRetry={() => void loadContext()} />;
  }

  return (
    <div className="space-y-4">
      {!canPay && (
        <div className="flex items-center gap-2 rounded-lg border border-amber-200 bg-amber-50 px-4 py-3 text-xs text-amber-800">
          <ShieldAlert className="h-4 w-4 shrink-0 text-amber-600" />
          Read-only RBAC mode: ADMIN or FINANCE_MANAGER role is required to submit or capture payments.
        </div>
      )}

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
        <Card
          title="Process Simulated Payment"
          subtitle="Non-production simulated gateway using non-sensitive token references only."
          className="lg:col-span-2"
        >
          <div className="space-y-4 text-sm">
            {submitError && (
              <div className="rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700">
                {submitError}
              </div>
            )}

            <div>
              <label htmlFor="payment-order" className="mb-1 block text-xs font-medium text-slate-700">Eligible Order (Authoritative Amount)</label>
              <select
                id="payment-order"
                value={orderId}
                disabled={!canPay || orders.length === 0}
                onChange={(e) => setOrderId(e.target.value)}
                className="w-full rounded-md border border-slate-300 bg-white px-3 py-2 text-sm disabled:bg-slate-100"
              >
                {orders.length === 0 ? (
                  <option value="">No orders currently in AWAITING_PAYMENT or PAYMENT_FAILED</option>
                ) : (
                  orders.map((o) => (
                    <option key={o.id} value={o.id}>
                      {o.orderNumber} — {o.customerCode} ({o.status}) — {o.currency} {Number(o.totalAmount).toFixed(2)}
                    </option>
                  ))
                )}
              </select>
            </div>

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <div>
                <label className="mb-1 block text-xs font-medium text-slate-700">Simulated Method</label>
                <select
                  value={paymentMethod}
                  disabled={!canPay}
                  onChange={(e) => setPaymentMethod(e.target.value)}
                  className="w-full rounded-md border border-slate-300 bg-white px-3 py-2 text-sm disabled:bg-slate-100"
                >
                  <option value="SIMULATED_CARD">SIMULATED_CARD</option>
                  <option value="SIMULATED_ACH">SIMULATED_ACH</option>
                  <option value="SIMULATED_WIRE">SIMULATED_WIRE</option>
                </select>
              </div>
              <div>
                <label className="mb-1 block text-xs font-medium text-slate-700">
                  Simulated Token Ref (No raw PAN / CVV)
                </label>
                <input
                  type="text"
                  value={paymentTokenRef}
                  disabled={!canPay}
                  maxLength={64}
                  onChange={(e) => setPaymentTokenRef(e.target.value)}
                  placeholder="SIM-TOK-VISA-4242"
                  className="w-full rounded-md border border-slate-300 px-3 py-2 font-mono text-sm disabled:bg-slate-100"
                />
              </div>
            </div>

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <div>
                <label htmlFor="payment-settlement" className="mb-1 block text-xs font-medium text-slate-700">Settlement Mode</label>
                <select
                  id="payment-settlement"
                  value={captureImmediately ? 'CAPTURE' : 'AUTHORIZE'}
                  disabled={!canPay}
                  onChange={(e) => setCaptureImmediately(e.target.value === 'CAPTURE')}
                  className="w-full rounded-md border border-slate-300 bg-white px-3 py-2 text-sm disabled:bg-slate-100"
                >
                  <option value="CAPTURE">Authorize &amp; Capture Immediately</option>
                  <option value="AUTHORIZE">Authorize Only (Capture Later)</option>
                </select>
              </div>
              <div>
                <label className="mb-1 block text-xs font-medium text-slate-700">Idempotency Key</label>
                <div className="flex gap-1.5">
                  <input
                    type="text"
                    value={idempotencyKey}
                    disabled={!canPay}
                    maxLength={128}
                    onChange={(e) => setIdempotencyKey(e.target.value)}
                    className="w-full rounded-md border border-slate-300 px-3 py-2 font-mono text-xs disabled:bg-slate-100"
                  />
                  <button
                    type="button"
                    disabled={!canPay}
                    onClick={() => setIdempotencyKey(newIdemKey())}
                    title="Generate new idempotency key"
                    className="rounded-md border border-slate-300 bg-white px-2.5 py-2 text-xs text-slate-700 hover:bg-slate-50 disabled:opacity-50"
                  >
                    <RefreshCw className="h-3.5 w-3.5" />
                  </button>
                </div>
              </div>
            </div>

            {simCaps.controlsEnabled && (
              <div className="rounded-lg border border-blue-200 bg-blue-50/70 p-3">
                <label className="mb-1 block text-xs font-semibold text-blue-900">
                  Authorized Dev/Test Simulation Scenario
                </label>
                <select
                  value={simulationScenario}
                  disabled={!canPay}
                  onChange={(e) => setSimulationScenario(e.target.value as SimulationScenario)}
                  className="w-full rounded-md border border-blue-300 bg-white px-3 py-1.5 font-mono text-xs text-slate-800 disabled:bg-slate-100"
                >
                  {simCaps.supportedScenarios.map((sc) => (
                    <option key={sc} value={sc}>
                      {sc}
                    </option>
                  ))}
                </select>
                <p className="mt-1.5 text-[11px] text-blue-800">
                  Scenario overrides are strictly disabled in non-dev/test environments by server policy.
                </p>
              </div>
            )}

            {canPay && (
              <div className="pt-2">
                <button
                  type="button"
                  disabled={!selectedOrder || submitting}
                  onClick={validateBeforeConfirm}
                  className="inline-flex items-center gap-1.5 rounded-md bg-blue-600 px-4 py-2 text-sm font-medium text-white hover:bg-blue-700 disabled:opacity-50"
                >
                  <ShieldCheck className="h-4 w-4" />
                  {captureImmediately ? 'Submit & Capture Payment' : 'Authorize Simulated Payment'}
                </button>
              </div>
            )}
          </div>
        </Card>

        <Card title="Authoritative Order Quote" subtitle="Loaded server-side from Order Service (read-only)">
          {selectedOrder ? (
            <dl className="space-y-2 text-xs">
              <div className="flex justify-between">
                <dt className="text-slate-500">Order #</dt>
                <dd className="font-mono font-semibold text-slate-900">{selectedOrder.orderNumber}</dd>
              </div>
              <div className="flex justify-between">
                <dt className="text-slate-500">Order Status</dt>
                <dd><OrderStatusBadge status={selectedOrder.status} /></dd>
              </div>
              <div className="flex justify-between">
                <dt className="text-slate-500">Customer</dt>
                <dd className="text-slate-800">{selectedOrder.customerName}</dd>
              </div>
              <div className="flex justify-between">
                <dt className="text-slate-500">Subtotal</dt>
                <dd className="font-mono">{selectedOrder.currency} {Number(selectedOrder.subtotalAmount).toFixed(2)}</dd>
              </div>
              <div className="flex justify-between">
                <dt className="text-slate-500">Tax / Shipping</dt>
                <dd className="font-mono">
                  {selectedOrder.currency} {(Number(selectedOrder.taxAmount) + Number(selectedOrder.shippingAmount)).toFixed(2)}
                </dd>
              </div>
              <div className="flex justify-between border-t border-slate-200 pt-2 text-sm font-semibold">
                <dt className="text-slate-900">Charge Amount</dt>
                <dd className="font-mono text-blue-700">
                  {selectedOrder.currency} {Number(selectedOrder.totalAmount).toFixed(2)}
                </dd>
              </div>
              <p className="pt-2 text-[11px] text-slate-500">
                Payment amount cannot be altered from the browser. Order Service remains authoritative and locks concurrent cancellation prior to charging.
              </p>
            </dl>
          ) : (
            <p className="text-xs text-slate-500">Select an order to inspect server-validated totals.</p>
          )}
        </Card>
      </div>

      <ConfirmDialog
        open={confirmOpen}
        title={`${captureImmediately ? 'Authorize & Capture' : 'Authorize'} ${selectedOrder?.orderNumber ?? ''}`}
        description={`Charge simulated amount ${selectedOrder?.currency ?? 'USD'} ${Number(selectedOrder?.totalAmount ?? 0).toFixed(2)} using token ${paymentTokenRef}?${simCaps.controlsEnabled ? ` Scenario: ${simulationScenario}.` : ''}`}
        confirmLabel={captureImmediately ? 'Confirm Capture' : 'Confirm Authorization'}
        busy={submitting}
        onCancel={() => setConfirmOpen(false)}
        onConfirm={() => void handleSubmit()}
      />
    </div>
  );
}
