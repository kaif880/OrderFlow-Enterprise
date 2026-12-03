package com.orderflow.payment.domain;

public enum PaymentTransactionType {
    AUTHORIZATION,
    CAPTURE,
    VOID,
    CANCELLATION,
    REFUND,
    COMPENSATION_REFUND
}
