package com.orderflow.order.domain;

public enum OperationIntentStatus {
    PENDING,
    IN_PROGRESS,
    SUCCEEDED,
    FAILED_RETRYABLE,
    FAILED_TERMINAL,
    COMPENSATED
}
