package com.orderflow.payment.domain;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Explicit Payment Lifecycle State Machine preventing invalid transitions.
 */
public enum PaymentStatus {
    PENDING,
    AUTHORIZED,
    CAPTURED,
    FAILED,
    CANCELLED,
    VOIDED,
    PARTIALLY_REFUNDED,
    REFUNDED;

    private static final Map<PaymentStatus, Set<PaymentStatus>> ALLOWED_TRANSITIONS = buildTransitions();

    private static Map<PaymentStatus, Set<PaymentStatus>> buildTransitions() {
        Map<PaymentStatus, Set<PaymentStatus>> map = new EnumMap<>(PaymentStatus.class);
        map.put(PENDING, EnumSet.of(AUTHORIZED, CAPTURED, FAILED, CANCELLED));
        map.put(AUTHORIZED, EnumSet.of(CAPTURED, VOIDED, FAILED));
        map.put(CAPTURED, EnumSet.of(PARTIALLY_REFUNDED, REFUNDED));
        map.put(FAILED, EnumSet.of(PENDING));
        map.put(CANCELLED, EnumSet.noneOf(PaymentStatus.class));
        map.put(VOIDED, EnumSet.noneOf(PaymentStatus.class));
        map.put(PARTIALLY_REFUNDED, EnumSet.of(PARTIALLY_REFUNDED, REFUNDED));
        map.put(REFUNDED, EnumSet.noneOf(PaymentStatus.class));
        return Map.copyOf(map);
    }

    public boolean canTransitionTo(PaymentStatus target) {
        if (target == null) {
            return false;
        }
        return ALLOWED_TRANSITIONS.getOrDefault(this, Set.of()).contains(target);
    }

    public boolean isTerminal() {
        return this == CANCELLED || this == VOIDED || this == REFUNDED;
    }

    public boolean isRefundable() {
        return this == CAPTURED || this == PARTIALLY_REFUNDED;
    }
}
