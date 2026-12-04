package com.orderflow.common.messaging;

public enum InboxStatus {
    PROCESSING,
    PROCESSED,
    FAILED_RETRYABLE,
    DEAD_LETTERED
}
