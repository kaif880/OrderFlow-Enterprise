export type SagaExecutionStatus =
  | 'STARTED'
  | 'IN_PROGRESS'
  | 'COMPENSATING'
  | 'COMPLETED'
  | 'COMPENSATED'
  | 'FAILED'
  | 'MANUAL_INTERVENTION_REQUIRED';
export type OutboxStatus = 'PENDING' | 'IN_PROGRESS' | 'PUBLISHED' | 'FAILED_RETRYABLE' | 'FAILED_TERMINAL';
export type InboxStatus = 'PROCESSING' | 'PROCESSED' | 'FAILED_RETRYABLE' | 'DEAD_LETTERED';
export type NotificationType = 'ORDER_CONFIRMED' | 'PAYMENT_FAILED' | 'ORDER_CANCELLED' | 'PAYMENT_REFUNDED' | 'SAGA_RECOVERY_ALERT';

export interface EventMonitorSummary {
  totalSagas: number;
  activeSagas: number;
  completedSagas: number;
  compensatingSagas: number;
  compensatedSagas: number;
  failedSagas: number;
  pendingOutboxEvents: number;
  failedOutboxEvents: number;
  deadLetteredInboxEvents: number;
  pendingCompensations: number;
}

export interface SagaSummaryItem {
  id: string;
  orderId: string;
  orderNumber: string;
  sagaType: string;
  currentState: string;
  status: SagaExecutionStatus;
  currentStep?: string | null;
  failureReason?: string | null;
  correlationId: string;
  startedAt: string;
  completedAt?: string | null;
  updatedAt: string;
}

export interface SagaStepItem {
  id: string;
  stepName: string;
  stepOrder: number;
  commandEventId?: string | null;
  idempotencyKey: string;
  status: string;
  errorMessage?: string | null;
  attemptCount: number;
  startedAt: string;
  completedAt?: string | null;
}

export interface SagaHistoryItem {
  id: string;
  fromState?: string | null;
  toState: string;
  eventId?: string | null;
  eventType?: string | null;
  reason?: string | null;
  actorEmail?: string | null;
  correlationId?: string | null;
  occurredAt: string;
}

export interface SagaCompensationItem {
  id: string;
  stepName: string;
  compensationType: string;
  targetService: string;
  idempotencyKey: string;
  status: string;
  attemptCount: number;
  maxAttempts: number;
  nextRetryAt?: string | null;
  lastError?: string | null;
  createdAt: string;
  completedAt?: string | null;
}

export interface OutboxEventItem {
  id: string;
  eventId: string;
  eventType: string;
  schemaVersion: number;
  exchangeName: string;
  routingKey: string;
  sagaId?: string | null;
  aggregateId: string;
  correlationId: string;
  status: OutboxStatus;
  attemptCount: number;
  maxAttempts: number;
  nextRetryAt?: string | null;
  lastError?: string | null;
  createdAt: string;
  publishedAt?: string | null;
}

export interface InboxEventItem {
  id: string;
  eventId: string;
  eventType: string;
  consumerName: string;
  sagaId?: string | null;
  aggregateId?: string | null;
  correlationId: string;
  status: InboxStatus;
  attemptCount: number;
  maxAttempts: number;
  lastError?: string | null;
  receivedAt: string;
  processedAt?: string | null;
}

export interface SagaDetailResponse {
  saga: SagaSummaryItem;
  steps: SagaStepItem[];
  history: SagaHistoryItem[];
  compensations: SagaCompensationItem[];
  outboxEvents: OutboxEventItem[];
  inboxEvents: InboxEventItem[];
}

export interface ReplayActionResponse {
  recordId: string;
  eventId: string;
  targetStatus: string;
  message: string;
  replayedAt: string;
}

export interface NotificationSummary {
  totalNotifications: number;
  deliveredCount: number;
  unreadCount: number;
}

export interface NotificationItem {
  id: string;
  notificationNumber: string;
  eventId: string;
  sagaId?: string | null;
  orderId: string;
  orderNumber: string;
  paymentId?: string | null;
  recipientEmail: string;
  notificationType: NotificationType;
  channel: string;
  status: string;
  severity: string;
  subject: string;
  messageBody: string;
  correlationId: string;
  deliveredAt?: string | null;
  readAt?: string | null;
  createdAt: string;
}
