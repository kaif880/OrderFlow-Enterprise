package com.orderflow.notification.domain;

public enum NotificationType {
    ORDER_CONFIRMED,
    PAYMENT_FAILED,
    ORDER_CANCELLED,
    PAYMENT_REFUNDED,
    SAGA_RECOVERY_ALERT
}
