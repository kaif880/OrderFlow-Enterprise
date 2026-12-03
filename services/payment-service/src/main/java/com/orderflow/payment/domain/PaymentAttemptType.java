package com.orderflow.payment.domain;

public enum PaymentAttemptType {
    AUTHORIZE,
    AUTHORIZE_AND_CAPTURE,
    CAPTURE,
    VOID,
    CANCEL,
    REFUND,
    ORDER_CONFIRM,
    COMPENSATING_REFUND
}
