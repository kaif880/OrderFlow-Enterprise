package com.orderflow.order.domain;

public enum OrderItemReservationStatus {
    PENDING,
    RESERVED,
    RELEASE_PENDING,
    RELEASED,
    CONFIRMED,
    REVERSED,
    FAILED,
    EXPIRED
}
