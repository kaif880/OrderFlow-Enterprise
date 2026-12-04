package com.orderflow.order.domain;

public enum SagaCompensationStatus {
    PENDING,
    DISPATCHED,
    SUCCEEDED,
    FAILED_RETRYABLE,
    FAILED_TERMINAL
}
