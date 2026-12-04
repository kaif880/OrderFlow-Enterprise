package com.orderflow.common.contract.events;

/**
 * Canonical RabbitMQ durable exchange, queue, dead-letter, and routing constants
 * shared across Order, Inventory, Payment, and Notification services.
 */
public final class MessagingTopology {

    private MessagingTopology() {
    }

    public static final String EXCHANGE_EVENTS = "orderflow.events.exchange";
    public static final String EXCHANGE_DLX = "orderflow.dlx.exchange";

    public static final String QUEUE_ORDER_SAGA = "orderflow.order.saga.queue";
    public static final String DLQ_ORDER_SAGA = "orderflow.order.saga.dlq";

    public static final String QUEUE_INVENTORY_COMMAND = "orderflow.inventory.command.queue";
    public static final String DLQ_INVENTORY_COMMAND = "orderflow.inventory.command.dlq";

    public static final String QUEUE_PAYMENT_COMMAND = "orderflow.payment.command.queue";
    public static final String DLQ_PAYMENT_COMMAND = "orderflow.payment.command.dlq";

    public static final String QUEUE_NOTIFICATION_EVENT = "orderflow.notification.event.queue";
    public static final String DLQ_NOTIFICATION_EVENT = "orderflow.notification.event.dlq";

    // Inventory commands & replies
    public static final String RK_INV_CMD_RESERVE = "order.command.inventory.reserve";
    public static final String RK_INV_CMD_CONFIRM = "order.command.inventory.confirm";
    public static final String RK_INV_CMD_RELEASE = "order.command.inventory.release";
    public static final String RK_INV_CMD_REVERSE_CONFIRM = "order.command.inventory.reverse-confirmation";

    public static final String RK_INV_REPLY_RESERVED = "inventory.reply.reserved";
    public static final String RK_INV_REPLY_REJECTED = "inventory.reply.rejected";
    public static final String RK_INV_REPLY_CONFIRMED = "inventory.reply.confirmed";
    public static final String RK_INV_REPLY_CONFIRM_FAILED = "inventory.reply.confirm-failed";
    public static final String RK_INV_REPLY_RELEASED = "inventory.reply.released";
    public static final String RK_INV_REPLY_REVERSED = "inventory.reply.reversed";

    // Payment commands & lifecycle events
    public static final String RK_PAY_CMD_AUTHORIZE = "order.command.payment.authorize";
    public static final String RK_PAY_CMD_CAPTURE = "order.command.payment.capture";
    public static final String RK_PAY_CMD_VOID = "order.command.payment.void";
    public static final String RK_PAY_CMD_REFUND = "order.command.payment.refund";

    public static final String RK_PAY_EVENT_AUTHORIZED = "payment.event.authorized";
    public static final String RK_PAY_EVENT_CAPTURED = "payment.event.captured";
    public static final String RK_PAY_EVENT_FAILED = "payment.event.failed";
    public static final String RK_PAY_EVENT_VOIDED = "payment.event.voided";
    public static final String RK_PAY_EVENT_REFUNDED = "payment.event.refunded";
    public static final String RK_PAY_EVENT_REFUND_FAILED = "payment.event.refund-failed";

    // Notification events
    public static final String RK_NOTIF_ORDER_EVENT = "notification.order.event";
    public static final String RK_INCIDENT_REPORTED = "incident.system.reported";

    // Binding patterns
    public static final String BIND_ALL_INVENTORY_COMMANDS = "order.command.inventory.*";
    public static final String BIND_ALL_PAYMENT_COMMANDS = "order.command.payment.*";
    public static final String BIND_ALL_INVENTORY_REPLIES = "inventory.reply.*";
    public static final String BIND_ALL_PAYMENT_EVENTS = "payment.event.*";
    public static final String BIND_ALL_NOTIFICATIONS = "notification.#";
    public static final String BIND_ALL_INCIDENTS = "incident.#";

    // AMQP Message Headers
    public static final String HEADER_RETRY_COUNT = "x-orderflow-retry-count";
    public static final String HEADER_EVENT_ID = "x-orderflow-event-id";
    public static final String HEADER_EVENT_TYPE = "x-orderflow-event-type";
    public static final String HEADER_SCHEMA_VERSION = "x-orderflow-schema-version";
    public static final String HEADER_CORRELATION_ID = "x-orderflow-correlation-id";
    public static final String HEADER_SAGA_ID = "x-orderflow-saga-id";
}
