package com.orderflow.order.domain;

public enum SagaStepStatus {
    PENDING,
    DISPATCHED,
    SUCCEEDED,
    FAILED,
    COMPENSATING,
    COMPENSATED,
    SKIPPED
}
