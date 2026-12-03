package com.orderflow.order.domain;

public enum OperationIntentType {
    RESERVE_ITEM,
    RELEASE_ITEM,
    RECONCILE_EXPIRY,
    CONFIRM_ITEM,
    REVERSE_CONFIRMATION
}
