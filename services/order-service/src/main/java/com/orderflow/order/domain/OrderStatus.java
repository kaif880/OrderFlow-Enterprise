package com.orderflow.order.domain;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Explicit Order Lifecycle State Machine covering inventory reservation,
 * payment locking/processing, inventory confirmation, and compensation recovery.
 */
public enum OrderStatus {
    CREATED,
    INVENTORY_PENDING,
    INVENTORY_RESERVED,
    INVENTORY_FAILED,
    AWAITING_PAYMENT,
    PAYMENT_PENDING,
    PAYMENT_AUTHORIZED,
    PAYMENT_FAILED,
    PAYMENT_CONFIRMING_INVENTORY,
    CONFIRMED,
    COMPENSATION_REQUIRED,
    CANCELLATION_PENDING,
    CANCELLED,
    EXPIRED;

    private static final Map<OrderStatus, Set<OrderStatus>> ALLOWED_TRANSITIONS = buildTransitions();

    private static Map<OrderStatus, Set<OrderStatus>> buildTransitions() {
        Map<OrderStatus, Set<OrderStatus>> map = new EnumMap<>(OrderStatus.class);
        map.put(CREATED, EnumSet.of(INVENTORY_PENDING, CANCELLED));
        map.put(INVENTORY_PENDING, EnumSet.of(INVENTORY_RESERVED, INVENTORY_FAILED, CANCELLATION_PENDING, CANCELLED, EXPIRED));
        map.put(INVENTORY_RESERVED, EnumSet.of(AWAITING_PAYMENT, CANCELLATION_PENDING, CANCELLED, EXPIRED));
        map.put(INVENTORY_FAILED, EnumSet.of(INVENTORY_PENDING, CANCELLED));
        map.put(AWAITING_PAYMENT, EnumSet.of(PAYMENT_PENDING, PAYMENT_AUTHORIZED, PAYMENT_CONFIRMING_INVENTORY, CANCELLATION_PENDING, CANCELLED, EXPIRED));
        map.put(PAYMENT_PENDING, EnumSet.of(PAYMENT_AUTHORIZED, PAYMENT_FAILED, PAYMENT_CONFIRMING_INVENTORY, AWAITING_PAYMENT, EXPIRED));
        map.put(PAYMENT_AUTHORIZED, EnumSet.of(PAYMENT_PENDING, PAYMENT_CONFIRMING_INVENTORY, AWAITING_PAYMENT, PAYMENT_FAILED, EXPIRED));
        map.put(PAYMENT_FAILED, EnumSet.of(PAYMENT_PENDING, PAYMENT_CONFIRMING_INVENTORY, CANCELLATION_PENDING, CANCELLED, EXPIRED));
        map.put(PAYMENT_CONFIRMING_INVENTORY, EnumSet.of(CONFIRMED, COMPENSATION_REQUIRED));
        map.put(CONFIRMED, EnumSet.noneOf(OrderStatus.class));
        map.put(COMPENSATION_REQUIRED, EnumSet.of(CANCELLED, EXPIRED));
        map.put(CANCELLATION_PENDING, EnumSet.of(CANCELLED));
        map.put(CANCELLED, EnumSet.noneOf(OrderStatus.class));
        map.put(EXPIRED, EnumSet.noneOf(OrderStatus.class));
        return Map.copyOf(map);
    }

    public boolean canTransitionTo(OrderStatus target) {
        if (target == null) {
            return false;
        }
        return ALLOWED_TRANSITIONS.getOrDefault(this, Set.of()).contains(target);
    }

    public boolean isTerminal() {
        return this == CONFIRMED || this == CANCELLED || this == EXPIRED;
    }

    public boolean isCancellable() {
        return this == CREATED
                || this == INVENTORY_PENDING
                || this == INVENTORY_RESERVED
                || this == INVENTORY_FAILED
                || this == AWAITING_PAYMENT
                || this == PAYMENT_FAILED
                || this == CANCELLATION_PENDING;
    }
}
