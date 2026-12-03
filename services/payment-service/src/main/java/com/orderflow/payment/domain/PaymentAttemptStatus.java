package com.orderflow.payment.domain;

public enum PaymentAttemptStatus {
    PENDING,
    IN_PROGRESS,
    SUCCEEDED,
    FAILED_RETRYABLE,
    FAILED_TERMINAL,
    COMPENSATED
}
