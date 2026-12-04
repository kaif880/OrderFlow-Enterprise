-- Phase 7: Advanced Concurrency, Reliability & Persistent Incident Management (Order Service)

ALTER TABLE saga_instances DROP CONSTRAINT IF EXISTS chk_saga_status;
ALTER TABLE saga_instances ADD CONSTRAINT chk_saga_status CHECK (
    status IN ('STARTED', 'IN_PROGRESS', 'COMPENSATING', 'COMPLETED', 'COMPENSATED', 'FAILED', 'MANUAL_INTERVENTION_REQUIRED')
);

CREATE TABLE IF NOT EXISTS incidents (
    id UUID PRIMARY KEY,
    incident_code VARCHAR(40) NOT NULL,
    title VARCHAR(200) NOT NULL,
    severity VARCHAR(16) NOT NULL,
    status VARCHAR(24) NOT NULL,
    failure_category VARCHAR(48) NOT NULL,
    affected_service VARCHAR(64) NOT NULL,
    dedup_key VARCHAR(255) NOT NULL,
    correlation_id VARCHAR(128),
    saga_id UUID,
    order_id UUID,
    outbox_event_id UUID,
    inbox_event_id UUID,
    compensation_id UUID,
    summary VARCHAR(1000) NOT NULL,
    last_error VARCHAR(2000),
    occurrence_count INTEGER NOT NULL DEFAULT 1,
    retry_count INTEGER NOT NULL DEFAULT 0,
    first_seen_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    acknowledged_by VARCHAR(160),
    acknowledged_at TIMESTAMPTZ,
    resolved_by VARCHAR(160),
    resolved_at TIMESTAMPTZ,
    resolution_summary VARCHAR(1000),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_incident_code UNIQUE (incident_code),
    CONSTRAINT chk_incident_severity CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    CONSTRAINT chk_incident_status CHECK (status IN ('OPEN', 'ACKNOWLEDGED', 'RESOLVED')),
    CONSTRAINT chk_incident_category CHECK (failure_category IN (
        'CIRCUIT_BREAKER_OPEN', 'BROKER_OUTAGE', 'DLQ_POISON_EVENT', 'OUTBOX_EXHAUSTED',
        'COMPENSATION_EXHAUSTED', 'STUCK_SAGA', 'CONCURRENCY_ANOMALY', 'REDIS_DEGRADED', 'DOWNSTREAM_TIMEOUT'
    ))
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_incidents_active_dedup
    ON incidents (dedup_key)
    WHERE status IN ('OPEN', 'ACKNOWLEDGED');

CREATE INDEX IF NOT EXISTS idx_incidents_status_severity ON incidents (status, severity, last_seen_at DESC);
CREATE INDEX IF NOT EXISTS idx_incidents_service ON incidents (affected_service, last_seen_at DESC);
CREATE INDEX IF NOT EXISTS idx_incidents_saga ON incidents (saga_id, last_seen_at DESC);

CREATE TABLE IF NOT EXISTS incident_actions (
    id UUID PRIMARY KEY,
    incident_id UUID NOT NULL,
    action_type VARCHAR(32) NOT NULL,
    actor_user_id VARCHAR(128),
    actor_email VARCHAR(160) NOT NULL,
    notes VARCHAR(1000),
    outcome VARCHAR(32) NOT NULL,
    correlation_id VARCHAR(128),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_incident_actions_incident FOREIGN KEY (incident_id) REFERENCES incidents (id),
    CONSTRAINT chk_incident_action_type CHECK (action_type IN (
        'DETECTED', 'REOCCURRED', 'ACKNOWLEDGED', 'NOTE_ADDED',
        'RECOVER_OUTBOX_REPLAY', 'RECOVER_DLQ_REPLAY', 'RECOVER_COMPENSATION_RETRY', 'RESOLVED'
    )),
    CONSTRAINT chk_incident_action_outcome CHECK (outcome IN ('RECORDED', 'SUCCEEDED', 'REJECTED'))
);

CREATE INDEX IF NOT EXISTS idx_incident_actions_inc ON incident_actions (incident_id, created_at ASC);
