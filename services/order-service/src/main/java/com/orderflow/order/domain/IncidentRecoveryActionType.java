package com.orderflow.order.domain;

public enum IncidentRecoveryActionType {
    REPLAY_OUTBOX,
    REPLAY_DLQ,
    RETRY_COMPENSATION
}
