package com.orderflow.payment.domain;

public enum PaymentIdempotencyScope {
    CREATE_PAYMENT,
    CAPTURE_PAYMENT,
    REFUND_PAYMENT
}
