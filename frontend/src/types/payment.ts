export type PaymentStatus =
  | 'PENDING'
  | 'AUTHORIZED'
  | 'CAPTURED'
  | 'FAILED'
  | 'CANCELLED'
  | 'VOIDED'
  | 'PARTIALLY_REFUNDED'
  | 'REFUNDED';

export type PaymentOrderSyncStatus =
  | 'NONE'
  | 'LOCKED'
  | 'CONFIRM_PENDING'
  | 'SYNCHRONIZED'
  | 'COMPENSATION_PENDING'
  | 'COMPENSATED'
  | 'SYNC_FAILED';

export type SimulationScenario =
  | 'SUCCESS'
  | 'INSUFFICIENT_FUNDS'
  | 'DECLINED'
  | 'TIMEOUT'
  | 'TEMPORARY_FAILURE'
  | 'LOST_RESPONSE'
  | 'DUPLICATE_REQUEST';

export type PaymentAttemptType =
  | 'AUTHORIZE'
  | 'AUTHORIZE_AND_CAPTURE'
  | 'CAPTURE'
  | 'VOID'
  | 'CANCEL'
  | 'REFUND'
  | 'ORDER_CONFIRM'
  | 'COMPENSATING_REFUND';

export type PaymentAttemptStatus =
  | 'PENDING'
  | 'IN_PROGRESS'
  | 'SUCCEEDED'
  | 'FAILED_RETRYABLE'
  | 'FAILED_TERMINAL'
  | 'COMPENSATED';

export type PaymentTransactionType =
  | 'AUTHORIZATION'
  | 'CAPTURE'
  | 'VOID'
  | 'CANCELLATION'
  | 'REFUND'
  | 'COMPENSATION_REFUND';

export type PaymentTransactionStatus = 'SUCCEEDED' | 'FAILED';

export type RefundStatus = 'PENDING' | 'PROCESSING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED';
export type RefundType = 'PARTIAL' | 'FULL' | 'COMPENSATION';

export interface CreatePaymentPayload {
  orderId: string;
  idempotencyKey: string;
  paymentMethod: string;
  paymentTokenRef: string;
  captureImmediately: boolean;
  simulationScenario?: SimulationScenario;
}

export interface CapturePaymentPayload {
  idempotencyKey?: string;
  simulationScenario?: SimulationScenario;
  reason?: string;
}

export interface CreateRefundPayload {
  idempotencyKey: string;
  amount: number;
  reason: string;
  simulationScenario?: SimulationScenario;
}

export interface PaymentAttemptRecord {
  id: string;
  refundId?: string | null;
  operationType: PaymentAttemptType;
  status: PaymentAttemptStatus;
  idempotencyKey: string;
  providerRequestKey: string;
  simulationScenario?: SimulationScenario | null;
  requestedAmount: number;
  attemptCount: number;
  maxAttempts: number;
  nextRetryAt?: string | null;
  providerResponseCode?: string | null;
  providerTransactionRef?: string | null;
  errorCode?: string | null;
  errorMessage?: string | null;
  createdAt: string;
  updatedAt: string;
  completedAt?: string | null;
}

export interface PaymentTransactionRecord {
  id: string;
  transactionReference: string;
  paymentId: string;
  paymentNumber: string;
  orderId: string;
  orderNumber: string;
  refundId?: string | null;
  transactionType: PaymentTransactionType;
  status: PaymentTransactionStatus;
  amount: number;
  currency: string;
  idempotencyKey: string;
  providerTransactionRef?: string | null;
  providerResponseCode?: string | null;
  failureReason?: string | null;
  actorUserId?: string | null;
  actorEmail?: string | null;
  correlationId?: string | null;
  occurredAt: string;
}

export interface RefundRecord {
  id: string;
  refundNumber: string;
  paymentId: string;
  paymentNumber: string;
  orderId: string;
  orderNumber: string;
  idempotencyKey: string;
  status: RefundStatus;
  refundType: RefundType;
  amount: number;
  currency: string;
  reason: string;
  providerRefundRef?: string | null;
  failureCode?: string | null;
  failureReason?: string | null;
  requestedByEmail?: string | null;
  correlationId?: string | null;
  createdAt: string;
  updatedAt: string;
  completedAt?: string | null;
}

export interface PaymentStatusHistoryRecord {
  id: string;
  fromStatus?: PaymentStatus | null;
  toStatus: PaymentStatus;
  reason?: string | null;
  actorUserId?: string | null;
  actorEmail?: string | null;
  correlationId?: string | null;
  occurredAt: string;
}

export interface PaymentSummaryRow {
  id: string;
  paymentNumber: string;
  orderId: string;
  orderNumber: string;
  customerId: string;
  customerCode?: string | null;
  customerEmail?: string | null;
  status: PaymentStatus;
  orderSyncStatus: PaymentOrderSyncStatus;
  currency: string;
  amount: number;
  authorizedAmount: number;
  capturedAmount: number;
  refundedAmount: number;
  refundableAmount: number;
  paymentMethodLabel: string;
  paymentTokenRef: string;
  simulationScenario: SimulationScenario;
  failureCode?: string | null;
  failureReason?: string | null;
  createdByEmail?: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface PaymentDetailRecord {
  id: string;
  paymentNumber: string;
  orderId: string;
  orderNumber: string;
  customerId: string;
  customerCode?: string | null;
  customerEmail?: string | null;
  status: PaymentStatus;
  orderSyncStatus: PaymentOrderSyncStatus;
  currency: string;
  amount: number;
  authorizedAmount: number;
  capturedAmount: number;
  refundedAmount: number;
  refundableAmount: number;
  paymentMethodLabel: string;
  paymentTokenRef: string;
  providerName: string;
  providerAuthorizationRef?: string | null;
  providerCaptureRef?: string | null;
  simulationScenario: SimulationScenario;
  failureCode?: string | null;
  failureReason?: string | null;
  createdByUserId?: string | null;
  createdByEmail?: string | null;
  correlationId?: string | null;
  authorizedAt?: string | null;
  capturedAt?: string | null;
  createdAt: string;
  updatedAt: string;
  attempts: PaymentAttemptRecord[];
  transactions: PaymentTransactionRecord[];
  refunds: RefundRecord[];
  statusHistory: PaymentStatusHistoryRecord[];
}

export interface PaymentMetricsSummary {
  totalPayments: number;
  pendingPaymentsCount: number;
  authorizedPaymentsCount: number;
  capturedPaymentsCount: number;
  failedPaymentsCount: number;
  partiallyRefundedCount: number;
  refundedCount: number;
  voidedOrCancelledCount: number;
  totalRefundCount: number;
  recoverableAttemptCount: number;
  totalCapturedAmount: number;
  totalRefundedAmount: number;
  netCapturedAmount: number;
  pendingOrAuthorizedAmount: number;
}

export interface PaymentReconciliationResult {
  attemptsProcessed: number;
  orderSyncsProcessed: number;
  sweptAt: string;
}

export interface SimulationCapabilities {
  controlsEnabled: boolean;
  supportedScenarios: SimulationScenario[];
}
