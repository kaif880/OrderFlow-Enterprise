package com.orderflow.order.domain;

public enum SagaExecutionStatus {
    STARTED,
    IN_PROGRESS,
    COMPENSATING,
    COMPLETED,
    COMPENSATED,
    FAILED,
    MANUAL_INTERVENTION_REQUIRED
}
