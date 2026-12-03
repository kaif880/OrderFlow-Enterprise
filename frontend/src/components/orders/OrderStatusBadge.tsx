import { StatusBadge } from '../ui/StatusBadge';

const STATUS_CONFIG: Record<string, { variant: 'UP' | 'ACTIVE' | 'DEGRADED' | 'DOWN' | 'UNKNOWN' | 'PLANNED'; label: string }> = {
  CREATED: { variant: 'PLANNED', label: 'CREATED' },
  INVENTORY_PENDING: { variant: 'DEGRADED', label: 'INVENTORY PENDING' },
  INVENTORY_RESERVED: { variant: 'ACTIVE', label: 'INVENTORY RESERVED' },
  INVENTORY_FAILED: { variant: 'DOWN', label: 'INVENTORY FAILED' },
  AWAITING_PAYMENT: { variant: 'UP', label: 'AWAITING PAYMENT' },
  PAYMENT_PENDING: { variant: 'ACTIVE', label: 'PAYMENT PENDING' },
  PAYMENT_AUTHORIZED: { variant: 'ACTIVE', label: 'PAYMENT AUTHORIZED' },
  PAYMENT_FAILED: { variant: 'DOWN', label: 'PAYMENT FAILED' },
  PAYMENT_CONFIRMING_INVENTORY: { variant: 'DEGRADED', label: 'CONFIRMING INVENTORY' },
  CONFIRMED: { variant: 'UP', label: 'CONFIRMED' },
  COMPENSATION_REQUIRED: { variant: 'DOWN', label: 'COMPENSATION REQUIRED' },
  CANCELLATION_PENDING: { variant: 'DEGRADED', label: 'CANCELLATION PENDING' },
  CANCELLED: { variant: 'UNKNOWN', label: 'CANCELLED' },
  EXPIRED: { variant: 'DOWN', label: 'EXPIRED' },
  PENDING: { variant: 'PLANNED', label: 'PENDING' },
  IN_PROGRESS: { variant: 'ACTIVE', label: 'IN PROGRESS' },
  RESERVED: { variant: 'UP', label: 'RESERVED' },
  CONFIRMED_RES: { variant: 'UP', label: 'CONFIRMED' },
  REVERSED: { variant: 'DEGRADED', label: 'REVERSED' },
  RELEASE_PENDING: { variant: 'DEGRADED', label: 'RELEASE PENDING' },
  RELEASED: { variant: 'UNKNOWN', label: 'RELEASED' },
  FAILED: { variant: 'DOWN', label: 'FAILED' },
  SUCCEEDED: { variant: 'UP', label: 'SUCCEEDED' },
  COMPENSATED: { variant: 'ACTIVE', label: 'COMPENSATED' },
  FAILED_RETRYABLE: { variant: 'DEGRADED', label: 'RETRYABLE' },
  FAILED_TERMINAL: { variant: 'DOWN', label: 'TERMINAL FAIL' },
};

export function OrderStatusBadge({ status }: { status?: string | null }) {
  if (!status) {
    return <StatusBadge status="UNKNOWN" label="NONE" />;
  }
  const cfg = STATUS_CONFIG[status] ?? { variant: 'UNKNOWN' as const, label: status };
  return <StatusBadge status={cfg.variant} label={cfg.label} />;
}
