import { StatusBadge } from '../ui/StatusBadge';

const PAYMENT_STATUS_CONFIG: Record<string, { variant: 'UP' | 'ACTIVE' | 'DEGRADED' | 'DOWN' | 'UNKNOWN' | 'PLANNED'; label: string }> = {
  PENDING: { variant: 'DEGRADED', label: 'PENDING' },
  AUTHORIZED: { variant: 'ACTIVE', label: 'AUTHORIZED' },
  CAPTURED: { variant: 'UP', label: 'CAPTURED' },
  FAILED: { variant: 'DOWN', label: 'FAILED' },
  CANCELLED: { variant: 'UNKNOWN', label: 'CANCELLED' },
  VOIDED: { variant: 'UNKNOWN', label: 'VOIDED' },
  PARTIALLY_REFUNDED: { variant: 'DEGRADED', label: 'PARTIALLY REFUNDED' },
  REFUNDED: { variant: 'ACTIVE', label: 'REFUNDED' },
  NONE: { variant: 'UNKNOWN', label: 'NONE' },
  LOCKED: { variant: 'ACTIVE', label: 'ORDER LOCKED' },
  CONFIRM_PENDING: { variant: 'DEGRADED', label: 'CONFIRM PENDING' },
  SYNCHRONIZED: { variant: 'UP', label: 'SYNCHRONIZED' },
  COMPENSATION_PENDING: { variant: 'DOWN', label: 'COMPENSATING' },
  COMPENSATED: { variant: 'ACTIVE', label: 'COMPENSATED' },
  SYNC_FAILED: { variant: 'DOWN', label: 'SYNC FAILED' },
  SUCCEEDED: { variant: 'UP', label: 'SUCCEEDED' },
  IN_PROGRESS: { variant: 'ACTIVE', label: 'IN PROGRESS' },
  FAILED_RETRYABLE: { variant: 'DEGRADED', label: 'RETRYABLE' },
  FAILED_TERMINAL: { variant: 'DOWN', label: 'TERMINAL FAIL' },
  PROCESSING: { variant: 'ACTIVE', label: 'PROCESSING' },
  PARTIAL: { variant: 'DEGRADED', label: 'PARTIAL' },
  FULL: { variant: 'ACTIVE', label: 'FULL' },
  COMPENSATION: { variant: 'DOWN', label: 'COMPENSATION' },
  AUTHORIZATION: { variant: 'ACTIVE', label: 'AUTHORIZATION' },
  CAPTURE: { variant: 'UP', label: 'CAPTURE' },
  VOID: { variant: 'UNKNOWN', label: 'VOID' },
  CANCELLATION: { variant: 'UNKNOWN', label: 'CANCELLATION' },
  REFUND: { variant: 'DEGRADED', label: 'REFUND' },
  COMPENSATION_REFUND: { variant: 'DOWN', label: 'COMP REFUND' },
};

export function PaymentStatusBadge({ status }: { status?: string | null }) {
  if (!status) {
    return <StatusBadge status="UNKNOWN" label="NONE" />;
  }
  const cfg = PAYMENT_STATUS_CONFIG[status] ?? { variant: 'UNKNOWN' as const, label: status };
  return <StatusBadge status={cfg.variant} label={cfg.label} />;
}
