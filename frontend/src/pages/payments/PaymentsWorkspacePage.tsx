import { useCallback, useEffect, useState } from 'react';
import { AlertTriangle, CheckCircle2, Clock, CreditCard, RefreshCw, Undo2 } from 'lucide-react';
import { Route, Routes } from 'react-router-dom';
import { PaymentSubNav } from '../../components/payments/PaymentSubNav';
import { MetricCard } from '../../components/ui/MetricCard';
import { PageHeader } from '../../components/ui/PageHeader';
import { canMutatePayments } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import { fetchPaymentSummary, runPaymentReconciliation } from '../../services/paymentApi';
import { ApiClientError } from '../../services/platformApi';
import type { PaymentMetricsSummary } from '../../types/payment';
import { PaymentDetailTab } from './PaymentDetailTab';
import { PaymentRefundsTab } from './PaymentRefundsTab';
import { PaymentsListTab } from './PaymentsListTab';
import { PaymentsRecoveryTab } from './PaymentsRecoveryTab';
import { PaymentTransactionsTab } from './PaymentTransactionsTab';
import { ProcessPaymentTab } from './ProcessPaymentTab';

export function PaymentsWorkspacePage() {
  const { user } = useAuth();
  const canPay = canMutatePayments(user?.roles);

  const [summary, setSummary] = useState<PaymentMetricsSummary | null>(null);
  const [summaryError, setSummaryError] = useState<string | null>(null);
  const [loadingSummary, setLoadingSummary] = useState(true);
  const [reconcileNotice, setReconcileNotice] = useState<string | null>(null);
  const [reconciling, setReconciling] = useState(false);

  const loadSummary = useCallback(async () => {
    setLoadingSummary(true);
    setSummaryError(null);
    try {
      const res = await fetchPaymentSummary();
      setSummary(res.data ?? null);
    } catch (err) {
      setSummaryError(err instanceof ApiClientError ? err.message : 'Unable to load payment summary.');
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
      const res = await runPaymentReconciliation();
      const d = res.data;
      setReconcileNotice(
        `Payment reconciliation finished: attempts=${d?.attemptsProcessed ?? 0}, orderSyncs=${d?.orderSyncsProcessed ?? 0}.`
      );
      await loadSummary();
    } catch (err) {
      setSummaryError(err instanceof ApiClientError ? err.message : 'Payment reconciliation failed.');
    } finally {
      setReconciling(false);
    }
  };

  const fmt = (val?: number | null) => val == null ? '—' : String(val);

  return (
    <div>
      <PageHeader
        title="Payments"
        description="Review authorizations, captures, refunds, and order settlement."
        breadcrumbs={[{ label: 'Operations' }, { label: 'Payments' }]}

        actions={
          <div className="flex items-center gap-2">
            {canPay && (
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
              disabled={loadingSummary}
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
          label="Total Payments"
          value={fmt(summary?.totalPayments)}
          detail={summary ? `${summary.capturedPaymentsCount} captured` : 'Simulated gateway'}
          icon={CreditCard}
          tone="default"
        />
        <MetricCard
          label="Captured payments"
          value={fmt(summary?.capturedPaymentsCount)}
          detail="Records currently in captured status"
          icon={CheckCircle2}
          tone="success"
        />
        <MetricCard
          label="Pending / Authorized"
          value={fmt(summary ? summary.pendingPaymentsCount + summary.authorizedPaymentsCount : undefined)}
          detail="Open payment records"
          icon={Clock}
          tone="default"
        />
        <MetricCard
          label="Failed Payments"
          value={fmt(summary?.failedPaymentsCount)}
          detail="Declined or timed out"
          icon={AlertTriangle}
          tone={(summary?.failedPaymentsCount ?? 0) > 0 ? 'warning' : 'default'}
        />
        <MetricCard
          label="Refund records"
          value={fmt(summary?.totalRefundCount)}
          detail="Partial, full, and compensating refunds"
          icon={Undo2}
          tone="default"
        />
        <MetricCard
          label="Recoverable Intents"
          value={fmt(summary?.recoverableAttemptCount)}
          detail="Retry & sync queue"
          icon={RefreshCw}
          tone={(summary?.recoverableAttemptCount ?? 0) > 0 ? 'warning' : 'default'}
        />
      </div>

      <PaymentSubNav />

      <Routes>
        <Route index element={<PaymentsListTab />} />
        <Route path="new" element={<ProcessPaymentTab onChanged={() => void loadSummary()} />} />
        <Route path="transactions" element={<PaymentTransactionsTab />} />
        <Route path="refunds" element={<PaymentRefundsTab />} />
        <Route path="recovery" element={<PaymentsRecoveryTab onChanged={() => void loadSummary()} />} />
        <Route path=":paymentId" element={<PaymentDetailTab onChanged={() => void loadSummary()} />} />
      </Routes>
    </div>
  );
}
