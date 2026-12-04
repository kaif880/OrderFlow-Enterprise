import { useCallback, useEffect, useState } from 'react';
import { AlertTriangle, ArrowLeft, Ban, CheckCircle2, Clock, RefreshCw, RotateCcw, Undo2 } from 'lucide-react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { Timeline, TimelineEntry } from '../../components/ui/Timeline';
import { ConfirmDialog } from '../../components/inventory/ConfirmDialog';
import { PaymentStatusBadge } from '../../components/payments/PaymentStatusBadge';
import { Card } from '../../components/ui/Card';
import { ErrorState } from '../../components/ui/ErrorState';
import { LoadingState } from '../../components/ui/LoadingState';
import { canMutatePayments } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import {
  cancelPayment,
  captureAuthorizedPayment,
  fetchPaymentDetail,
  fetchSimulationCapabilities,
  refundPayment,
  retryPayment,
  voidPayment,
} from '../../services/paymentApi';
import { ApiClientError } from '../../services/platformApi';
import type { PaymentDetailRecord, SimulationCapabilities, SimulationScenario } from '../../types/payment';

function newIdemKey(prefix: string) {
  return `${prefix}-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 7)}`;
}

export function PaymentDetailTab({ onChanged }: { onChanged: () => void }) {
  const { paymentId } = useParams<{ paymentId: string }>();
  const navigate = useNavigate();
  const { user } = useAuth();
  const canPay = canMutatePayments(user?.roles);

  const [payment, setPayment] = useState<PaymentDetailRecord | null>(null);
  const [simCaps, setSimCaps] = useState<SimulationCapabilities>({
    controlsEnabled: false,
    supportedScenarios: ['SUCCESS'],
  });
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const [confirmAction, setConfirmAction] = useState<'CAPTURE' | 'VOID' | 'CANCEL' | null>(null);
  const [retryScenario, setRetryScenario] = useState<SimulationScenario>('SUCCESS');

  const [refundOpen, setRefundOpen] = useState(false);
  const [refundConfirmation, setRefundConfirmation] = useState(false);
  const [refundAmount, setRefundAmount] = useState('');
  const [refundReason, setRefundReason] = useState('Customer requested partial/full refund');
  const [refundKey, setRefundKey] = useState(() => newIdemKey('ref-ui'));

  const load = useCallback(async () => {
    if (!paymentId) return;
    setLoading(true);
    setError(null);
    try {
      const [detailRes, simRes] = await Promise.all([
        fetchPaymentDetail(paymentId),
        fetchSimulationCapabilities(),
      ]);
      const p = detailRes.data ?? null;
      setPayment(p);
      if (p) {
        setRefundAmount(Number(p.refundableAmount).toFixed(2));
      }
      if (simRes.data) {
        setSimCaps(simRes.data);
      }
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Unable to load payment details.');
    } finally {
      setLoading(false);
    }
  }, [paymentId]);

  useEffect(() => {
    void load();
  }, [load]);

  const handleConfirmDialog = async () => {
    if (!payment || !confirmAction) return;
    setBusy(true);
    setActionError(null);
    try {
      let res;
      if (confirmAction === 'CAPTURE') {
        res = await captureAuthorizedPayment(payment.id, {
          idempotencyKey: newIdemKey('cap-ui'),
          simulationScenario: simCaps.controlsEnabled ? retryScenario : 'SUCCESS',
        });
      } else if (confirmAction === 'VOID') {
        res = await voidPayment(payment.id, 'Authorization voided by finance operator');
      } else {
        res = await cancelPayment(payment.id, 'Pending payment cancelled');
      }
      setPayment(res.data ?? null);
      setConfirmAction(null);
      onChanged();
    } catch (err) {
      setConfirmAction(null);
      setActionError(err instanceof ApiClientError ? err.message : 'Payment action failed.');
    } finally {
      setBusy(false);
    }
  };

  const handleRetry = async () => {
    if (!payment) return;
    setBusy(true);
    setActionError(null);
    try {
      const res = await retryPayment(
        payment.id,
        simCaps.controlsEnabled ? retryScenario : 'SUCCESS',
        'Recovered from payment detail workspace'
      );
      setPayment(res.data ?? null);
      onChanged();
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err.message : 'Payment retry failed.');
    } finally {
      setBusy(false);
    }
  };

  const handleRefundSubmit = async () => {
    if (!payment || !canPay) return;
    const numericAmt = Number(refundAmount);
    if (!Number.isFinite(numericAmt) || numericAmt <= 0) {
      setActionError('Enter a valid positive refund amount.');
      setRefundConfirmation(false);
      return;
    }
    setBusy(true);
    setActionError(null);
    try {
      await refundPayment(payment.id, {
        idempotencyKey: refundKey.trim(),
        amount: numericAmt,
        reason: refundReason.trim(),
      });
      setRefundOpen(false);
      setRefundKey(newIdemKey('ref-ui'));
      await load();
      onChanged();
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err.message : 'Refund failed.');
    } finally {
      setRefundConfirmation(false);
      setBusy(false);
    }
  };

  if (loading && !payment) {
    return <LoadingState title="Loading Payment Details..." description="Fetching transactions, refunds, and status timeline..." />;
  }
  if (error || !payment) {
    return <ErrorState title="Payment unavailable" message={error ?? 'Payment not found.'} onRetry={() => void load()} />;
  }

  const canCapture = canPay && payment.status === 'AUTHORIZED';
  const canVoid = canPay && payment.status === 'AUTHORIZED';
  const canCancel = canPay && payment.status === 'PENDING';
  const canRetry =
    canPay &&
    (payment.status === 'FAILED' ||
      payment.status === 'PENDING' ||
      payment.orderSyncStatus === 'CONFIRM_PENDING' ||
      payment.orderSyncStatus === 'COMPENSATION_PENDING' ||
      payment.orderSyncStatus === 'SYNC_FAILED');
  const canRefund = canPay && (payment.status === 'CAPTURED' || payment.status === 'PARTIALLY_REFUNDED') && Number(payment.refundableAmount) > 0;

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <button
          type="button"
          onClick={() => navigate('/payments')}
          className="inline-flex items-center gap-1.5 rounded-md border border-slate-300 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
        >
          <ArrowLeft className="h-3.5 w-3.5" />
          Back to Payments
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

          {canRetry && simCaps.controlsEnabled && (
            <select
              value={retryScenario}
              onChange={(e) => setRetryScenario(e.target.value as SimulationScenario)}
              className="rounded-md border border-slate-300 bg-white px-2.5 py-1.5 font-mono text-xs text-slate-700"
            >
              {simCaps.supportedScenarios.map((sc) => (
                <option key={sc} value={sc}>{sc}</option>
              ))}
            </select>
          )}

          {canCapture && (
            <button
              type="button"
              disabled={busy}
              onClick={() => setConfirmAction('CAPTURE')}
              className="inline-flex items-center gap-1.5 rounded-md bg-emerald-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-emerald-700 disabled:opacity-50"
            >
              <CheckCircle2 className="h-3.5 w-3.5" />
              Capture Payment
            </button>
          )}

          {canVoid && (
            <button
              type="button"
              disabled={busy}
              onClick={() => setConfirmAction('VOID')}
              className="inline-flex items-center gap-1.5 rounded-md border border-rose-300 bg-white px-3 py-1.5 text-xs font-medium text-rose-700 hover:bg-rose-50 disabled:opacity-50"
            >
              <Ban className="h-3.5 w-3.5" />
              Void Auth
            </button>
          )}

          {canCancel && (
            <button
              type="button"
              disabled={busy}
              onClick={() => setConfirmAction('CANCEL')}
              className="inline-flex items-center gap-1.5 rounded-md bg-rose-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-rose-700 disabled:opacity-50"
            >
              <Ban className="h-3.5 w-3.5" />
              Cancel Pending
            </button>
          )}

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

          {canRefund && (
            <button
              type="button"
              disabled={busy}
              onClick={() => setRefundOpen((o) => !o)}
              className="inline-flex items-center gap-1.5 rounded-md bg-amber-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-amber-700 disabled:opacity-50"
            >
              <Undo2 className="h-3.5 w-3.5" />
              Issue Refund
            </button>
          )}
        </div>
      </div>

      {actionError && (
        <div className="rounded-md border border-rose-200 bg-rose-50 px-3.5 py-2.5 text-xs text-rose-700">
          {actionError}
        </div>
      )}

      {payment.failureReason && (
        <div className="flex items-start gap-2.5 rounded-lg border border-rose-200 bg-rose-50 px-4 py-3 text-xs text-rose-800">
          <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-rose-600" />
          <div>
            <div className="font-semibold">Payment / Sync Diagnostic ({payment.failureCode || payment.orderSyncStatus})</div>
            <div className="mt-0.5">{payment.failureReason}</div>
          </div>
        </div>
      )}

      {refundOpen && canRefund && (
        <Card title="Issue Bounded Refund" subtitle={`Maximum refundable balance: ${payment.currency} ${Number(payment.refundableAmount).toFixed(2)}`}>
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-3 text-xs">
            <div>
              <label htmlFor="refund-amount" className="mb-1 block font-medium text-slate-700">Refund Amount ({payment.currency})</label>
              <input
                id="refund-amount"
                type="number"
                step="0.01"
                min="0.01"
                max={Number(payment.refundableAmount)}
                value={refundAmount}
                onChange={(e) => setRefundAmount(e.target.value)}
                className="w-full rounded border border-slate-300 px-2.5 py-1.5 font-mono"
              />
            </div>
            <div>
              <label className="mb-1 block font-medium text-slate-700">Idempotency Key</label>
              <input
                type="text"
                value={refundKey}
                onChange={(e) => setRefundKey(e.target.value)}
                className="w-full rounded border border-slate-300 px-2.5 py-1.5 font-mono"
              />
            </div>
            <div>
              <label htmlFor="refund-reason" className="mb-1 block font-medium text-slate-700">Refund Reason</label>
              <input
                id="refund-reason"
                type="text"
                value={refundReason}
                maxLength={500}
                onChange={(e) => setRefundReason(e.target.value)}
                className="w-full rounded border border-slate-300 px-2.5 py-1.5"
              />
            </div>
          </div>
          <div className="mt-3 flex justify-end gap-2">
            <button
              type="button"
              disabled={busy}
              onClick={() => setRefundOpen(false)}
              className="rounded border border-slate-300 px-3 py-1.5 text-xs text-slate-700 hover:bg-slate-50"
            >
              Close
            </button>
            <button
              type="button"
              disabled={busy}
              onClick={() => setRefundConfirmation(true)}
              className="rounded bg-amber-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-amber-700 disabled:opacity-50"
            >
              {busy ? 'Processing refund…' : 'Review refund'}
            </button>
          </div>
        </Card>
      )}

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
        <Card title={payment.paymentNumber} subtitle={`Payment ID: ${payment.id}`} action={<PaymentStatusBadge status={payment.status} />}>
          <dl className="space-y-2 text-xs">
            <div className="flex justify-between">
              <dt className="text-slate-500">Linked Order</dt>
              <dd>
                <Link to={`/orders/${payment.orderId}`} className="font-mono font-semibold text-blue-700 hover:underline">
                  {payment.orderNumber}
                </Link>
              </dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-slate-500">Order Sync Status</dt>
              <dd><PaymentStatusBadge status={payment.orderSyncStatus} /></dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-slate-500">Customer</dt>
              <dd className="text-slate-800">{payment.customerCode ?? payment.customerEmail ?? '—'}</dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-slate-500">Correlation ID</dt>
              <dd className="font-mono text-slate-700">{payment.correlationId ?? '—'}</dd>
            </div>
          </dl>
        </Card>

        <Card title="Monetary Ledger Summary" subtitle={`Simulated Gateway (${payment.providerName})`}>
          <dl className="space-y-2 text-xs">
            <div className="flex justify-between">
              <dt className="text-slate-500">Order Total</dt>
              <dd className="font-mono font-semibold text-slate-900">{payment.currency} {Number(payment.amount).toFixed(2)}</dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-slate-500">Authorized</dt>
              <dd className="font-mono text-slate-800">{payment.currency} {Number(payment.authorizedAmount).toFixed(2)}</dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-slate-500">Captured</dt>
              <dd className="font-mono font-semibold text-emerald-700">{payment.currency} {Number(payment.capturedAmount).toFixed(2)}</dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-slate-500">Refunded</dt>
              <dd className="font-mono text-amber-700">{payment.currency} {Number(payment.refundedAmount).toFixed(2)}</dd>
            </div>
            <div className="flex justify-between border-t border-slate-200 pt-2 font-semibold">
              <dt className="text-slate-900">Remaining Refundable</dt>
              <dd className="font-mono text-slate-900">{payment.currency} {Number(payment.refundableAmount).toFixed(2)}</dd>
            </div>
          </dl>
        </Card>

        <Card title="Non-Sensitive Instrument Refs" subtitle="Zero card numbers or secrets stored">
          <dl className="space-y-2 text-xs">
            <div className="flex justify-between">
              <dt className="text-slate-500">Method</dt>
              <dd className="font-mono text-slate-800">{payment.paymentMethodLabel}</dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-slate-500">Simulated Token Ref</dt>
              <dd className="font-mono text-slate-800">{payment.paymentTokenRef}</dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-slate-500">Auth Ref</dt>
              <dd className="font-mono text-slate-700">{payment.providerAuthorizationRef ?? '—'}</dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-slate-500">Capture Ref</dt>
              <dd className="font-mono text-slate-700">{payment.providerCaptureRef ?? '—'}</dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-slate-500">Scenario Mode</dt>
              <dd className="font-mono text-slate-700">{payment.simulationScenario}</dd>
            </div>
          </dl>
        </Card>
      </div>

      <Card title="Immutable Payment Transactions" subtitle="Append-only financial records for this payment.">
        <div className="overflow-x-auto">
          <table className="min-w-full divide-y divide-slate-200 text-left text-xs">
            <thead className="bg-slate-50 font-semibold uppercase tracking-wide text-slate-500">
              <tr>
                <th className="px-2.5 py-2">TX Ref</th>
                <th className="px-2.5 py-2">Type</th>
                <th className="px-2.5 py-2">Status</th>
                <th className="px-2.5 py-2 text-right">Amount</th>
                <th className="px-2.5 py-2">Provider Ref</th>
                <th className="px-2.5 py-2">Actor / Time</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200 bg-white">
              {payment.transactions.map((t) => (
                <tr key={t.id}>
                  <td className="px-2.5 py-2 font-mono font-semibold text-slate-900">{t.transactionReference}</td>
                  <td className="px-2.5 py-2"><PaymentStatusBadge status={t.transactionType} /></td>
                  <td className="px-2.5 py-2"><PaymentStatusBadge status={t.status} /></td>
                  <td className="px-2.5 py-2 text-right font-mono font-semibold">{t.currency} {Number(t.amount).toFixed(2)}</td>
                  <td className="px-2.5 py-2 font-mono text-slate-600">{t.providerTransactionRef ?? '—'}</td>
                  <td className="px-2.5 py-2 text-slate-600">
                    {t.actorEmail ?? 'SYSTEM'} · {new Date(t.occurredAt).toLocaleString()}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Card>

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <Card title="Payment Status Timeline" subtitle="Auditable payment state transitions.">
          <Timeline label="Payment status history">
            {payment.statusHistory.map((h) => (
              <TimelineEntry key={h.id}>
                <Clock className="mt-0.5 h-3.5 w-3.5 shrink-0 text-slate-400" />
                <div className="flex-1">
                  <div className="flex flex-wrap items-center gap-1.5">
                    {h.fromStatus && (
                      <>
                        <PaymentStatusBadge status={h.fromStatus} />
                        <span className="text-slate-400">→</span>
                      </>
                    )}
                    <PaymentStatusBadge status={h.toStatus} />
                    <span className="ml-auto text-[11px] text-slate-500">
                      {new Date(h.occurredAt).toLocaleString()}
                    </span>
                  </div>
                  {h.reason && <div className="mt-1 text-slate-700">{h.reason}</div>}
                  <div className="mt-0.5 text-[11px] text-slate-500">Actor: {h.actorEmail ?? h.actorUserId ?? 'SYSTEM'}</div>
                </div>
              </TimelineEntry>
            ))}
          </Timeline>
        </Card>

        <Card title="Persisted Operation Attempts & Refunds" subtitle="Pre-call operation intents and bounded retries.">
          <div className="space-y-3">
            {payment.attempts.map((a) => (
              <div key={a.id} className="rounded border border-slate-200 p-2.5 text-xs">
                <div className="flex items-center justify-between gap-2">
                  <span className="font-mono font-semibold text-slate-900">{a.operationType}</span>
                  <PaymentStatusBadge status={a.status} />
                </div>
                <div className="mt-1 font-mono text-[11px] text-slate-500">
                  Attempts: {a.attemptCount}/{a.maxAttempts} · Key: {a.providerRequestKey}
                </div>
                {a.errorMessage && (
                  <div className="mt-1 text-[11px] text-rose-600">{a.errorCode}: {a.errorMessage}</div>
                )}
              </div>
            ))}
          </div>
        </Card>
      </div>

      <ConfirmDialog
        open={confirmAction !== null}
        title={
          confirmAction === 'CAPTURE'
            ? `Capture ${payment.paymentNumber}`
            : confirmAction === 'VOID'
              ? `Void Authorization ${payment.paymentNumber}`
              : `Cancel Pending ${payment.paymentNumber}`
        }
        description={
          confirmAction === 'CAPTURE'
            ? `Capture ${payment.currency} ${Number(payment.amount).toFixed(2)} and confirm inventory reservations for ${payment.orderNumber}?`
            : confirmAction === 'VOID'
              ? `Void authorization and release payment lock on ${payment.orderNumber}?`
              : `Cancel pending payment attempt for ${payment.orderNumber}?`
        }
        confirmLabel={confirmAction === 'CAPTURE' ? 'Confirm Capture' : 'Confirm'}
        tone={confirmAction === 'CAPTURE' ? 'primary' : 'danger'}
        busy={busy}
        onCancel={() => setConfirmAction(null)}
        onConfirm={() => void handleConfirmDialog()}
      />
      <ConfirmDialog open={refundConfirmation && canRefund} title="Confirm refund" tone="danger"
        description={`Refund ${payment.currency} ${refundAmount} for ${payment.paymentNumber}?`}
        confirmLabel="Issue refund" busy={busy}
        onCancel={() => setRefundConfirmation(false)} onConfirm={() => void handleRefundSubmit()} />
    </div>
  );
}
