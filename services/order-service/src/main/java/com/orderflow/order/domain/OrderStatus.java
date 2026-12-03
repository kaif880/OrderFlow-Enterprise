package com.orderflow.order.domain;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Explicit Phase 4 Order Lifecycle State Machine.
 * Payment capture and fulfillment states are intentionally deferred to Phases 5+.
 */
public enum OrderStatus {
    CREATED,
    INVENTORY_PENDING,
    INVENTORY_RESERVED,
    INVENTORY_FAILED,
    AWAITING_PAYMENT,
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
        map.put(AWAITING_PAYMENT, EnumSet.of(CANCELLATION_PENDING, CANCELLED, EXPIRED));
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
        return this == CANCELLED || this == EXPIRED;
    }

    public boolean isCancellable() {
        return !isTerminal();
    }
}
