package com.orderflow.common.contract.events;

/**
 * Versioned domain & orchestration event type identifiers.
 */
public final class EventTypes {

    private EventTypes() {
    }

    public static final int SCHEMA_VERSION_V1 = 1;

    // Order -> Inventory commands
    public static final String ORDER_RESERVE_INVENTORY_REQUESTED = "order.inventory.reserve.requested";
    public static final String ORDER_CONFIRM_INVENTORY_REQUESTED = "order.inventory.confirm.requested";
    public static final String ORDER_RELEASE_INVENTORY_REQUESTED = "order.inventory.release.requested";
    public static final String ORDER_REVERSE_CONFIRMATION_REQUESTED = "order.inventory.reverse-confirmation.requested";

    // Inventory -> Order replies
    public static final String INVENTORY_RESERVATION_COMPLETED = "inventory.reservation.completed";
    public static final String INVENTORY_RESERVATION_REJECTED = "inventory.reservation.rejected";
    public static final String INVENTORY_CONFIRMATION_COMPLETED = "inventory.confirmation.completed";
    public static final String INVENTORY_CONFIRMATION_FAILED = "inventory.confirmation.failed";
    public static final String INVENTORY_RESERVATION_RELEASED = "inventory.reservation.released";
    public static final String INVENTORY_CONFIRMATION_REVERSED = "inventory.confirmation.reversed";

    // Order -> Payment commands
    public static final String ORDER_AUTHORIZE_PAYMENT_REQUESTED = "order.payment.authorize.requested";
    public static final String ORDER_CAPTURE_PAYMENT_REQUESTED = "order.payment.capture.requested";
    public static final String ORDER_VOID_PAYMENT_REQUESTED = "order.payment.void.requested";
    public static final String ORDER_REFUND_PAYMENT_REQUESTED = "order.payment.refund.requested";

    // Payment -> Order / Notification events
    public static final String PAYMENT_AUTHORIZED = "payment.authorized";
    public static final String PAYMENT_CAPTURED = "payment.captured";
    public static final String PAYMENT_FAILED = "payment.failed";
    public static final String PAYMENT_VOIDED = "payment.voided";
    public static final String PAYMENT_REFUNDED = "payment.refunded";
    public static final String PAYMENT_REFUND_FAILED = "payment.refund.failed";

    // Order -> Notification events
    public static final String NOTIFICATION_ORDER_LIFECYCLE = "notification.order.lifecycle";

    // Cross-service system incidents
    public static final String SYSTEM_INCIDENT_REPORTED = "system.incident.reported";
}
