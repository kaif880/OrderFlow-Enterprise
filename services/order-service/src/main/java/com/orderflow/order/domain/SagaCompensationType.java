package com.orderflow.order.domain;

public enum SagaCompensationType {
    RELEASE_INVENTORY,
    REVERSE_INVENTORY_CONFIRMATION,
    REFUND_PAYMENT,
    VOID_PAYMENT
}
