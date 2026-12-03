package com.orderflow.inventory.domain;

public enum MovementType {
    RECEIVE,
    ADJUSTMENT_IN,
    ADJUSTMENT_OUT,
    TRANSFER_OUT,
    TRANSFER_IN,
    RESERVE,
    CONFIRM,
    RELEASE,
    EXPIRE,
    CONFIRM_REVERSAL
}
