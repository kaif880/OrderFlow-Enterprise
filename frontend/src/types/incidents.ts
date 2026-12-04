export type IncidentSeverity = 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL';
export type IncidentStatus = 'OPEN' | 'ACKNOWLEDGED' | 'RESOLVED';
export type IncidentFailureCategory =
  | 'CIRCUIT_BREAKER_OPEN'
  | 'BROKER_OUTAGE'
  | 'DLQ_POISON_EVENT'
  | 'OUTBOX_EXHAUSTED'
  | 'COMPENSATION_EXHAUSTED'
  | 'STUCK_SAGA'
  | 'CONCURRENCY_ANOMALY'
  | 'REDIS_DEGRADED'
  | 'DOWNSTREAM_TIMEOUT';

export type IncidentActionType =
  | 'DETECTED'
  | 'REOCCURRED'
  | 'ACKNOWLEDGED'
  | 'NOTE_ADDED'
  | 'RECOVER_OUTBOX_REPLAY'
  | 'RECOVER_DLQ_REPLAY'
  | 'RECOVER_COMPENSATION_RETRY'
  | 'RESOLVED';

export type IncidentRecoveryActionType = 'REPLAY_OUTBOX' | 'REPLAY_DLQ' | 'RETRY_COMPENSATION';

export interface IncidentSummary {
  openCount: number;
  acknowledgedCount: number;
  resolvedCount: number;
  criticalOpenCount: number;
  highOpenCount: number;
  totalCount: number;
  manualInterventionSagas: number;
  pendingOutboxCount: number;
  failedOutboxCount: number;
  deadLetterInboxCount: number;
  pendingCompensationCount: number;
}

export interface IncidentItem {
  id: string;
  incidentCode: string;
  title: string;
  severity: IncidentSeverity;
  status: IncidentStatus;
  failureCategory: IncidentFailureCategory;
  affectedService: string;
  correlationId?: string | null;
  sagaId?: string | null;
  orderId?: string | null;
  outboxEventId?: string | null;
  inboxEventId?: string | null;
  compensationId?: string | null;
  summary: string;
  lastError?: string | null;
  occurrenceCount: number;
  retryCount: number;
  firstSeenAt: string;
  lastSeenAt: string;
  acknowledgedBy?: string | null;
  acknowledgedAt?: string | null;
  resolvedBy?: string | null;
  resolvedAt?: string | null;
  resolutionSummary?: string | null;
}

export interface IncidentActionItem {
  id: string;
  actionType: IncidentActionType;
  actorUserId?: string | null;
  actorEmail: string;
  notes?: string | null;
  outcome: string;
  correlationId?: string | null;
  createdAt: string;
}

export interface IncidentDetailResponse {
  incident: IncidentItem;
  actions: IncidentActionItem[];
}

export interface IncidentRecoverResponse {
  incidentId: string;
  actionType: IncidentRecoveryActionType;
  targetId: string;
  status: string;
  message: string;
  executedAt: string;
}
