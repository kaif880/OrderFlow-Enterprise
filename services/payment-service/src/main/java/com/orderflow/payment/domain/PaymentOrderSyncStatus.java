package com.orderflow.payment.domain;

public enum PaymentOrderSyncStatus {
    NONE,
    LOCKED,
    CONFIRM_PENDING,
    SYNCHRONIZED,
    COMPENSATION_PENDING,
    COMPENSATED,
    SYNC_FAILED
}
