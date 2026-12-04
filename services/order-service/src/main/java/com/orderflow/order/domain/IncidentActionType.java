package com.orderflow.order.domain;

public enum IncidentActionType {
    DETECTED,
    REOCCURRED,
    ACKNOWLEDGED,
    NOTE_ADDED,
    RECOVER_OUTBOX_REPLAY,
    RECOVER_DLQ_REPLAY,
    RECOVER_COMPENSATION_RETRY,
    RESOLVED
}
