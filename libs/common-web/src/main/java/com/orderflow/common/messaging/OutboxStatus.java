package com.orderflow.common.messaging;

public enum OutboxStatus {
    PENDING,
    IN_PROGRESS,
    PUBLISHED,
    FAILED_RETRYABLE,
    FAILED_TERMINAL
}
