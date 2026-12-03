package com.orderflow.order.service;

import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.order.client.InventoryClient.InventoryReservationSnapshot;
import com.orderflow.order.domain.Customer;
import com.orderflow.order.domain.OperationIntentStatus;
import com.orderflow.order.domain.OperationIntentType;
import com.orderflow.order.domain.Order;
import com.orderflow.order.domain.OrderIdempotencyKey;
import com.orderflow.order.domain.OrderItem;
import com.orderflow.order.domain.OrderItemReservationStatus;
import com.orderflow.order.domain.OrderOperationIntent;
import com.orderflow.order.domain.OrderStatus;
import com.orderflow.order.domain.OrderStatusHistory;
import com.orderflow.order.dto.OrderDtos.ActorContext;
import com.orderflow.order.dto.OrderDtos.OrderDetailResponse;
import com.orderflow.order.dto.OrderDtos.OrderPaymentContextResponse;
import com.orderflow.order.dto.OrderDtos.PaymentCaptureConfirmRequest;
import com.orderflow.order.dto.OrderDtos.PaymentLockRequest;
import com.orderflow.order.dto.OrderDtos.PaymentRefundSyncRequest;
import com.orderflow.order.dto.OrderDtos.PaymentStatusSyncRequest;
import com.orderflow.order.repository.CustomerRepository;
import com.orderflow.order.repository.OrderIdempotencyKeyRepository;
import com.orderflow.order.repository.OrderItemRepository;
import com.orderflow.order.repository.OrderOperationIntentRepository;
import com.orderflow.order.repository.OrderRepository;
import com.orderflow.order.repository.OrderStatusHistoryRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Short-lived transactional persistence boundary for Order Service state mutations.
 * No remote network calls are ever executed inside methods of this class.
 */
@Component
public class OrderStateStore {

    private static final DateTimeFormatter ORDER_NUM_DATE = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private final CustomerRepository customerRepository;
    private final OrderRepository orderRepository;
    private final OrderItemRepository itemRepository;
    private final OrderStatusHistoryRepository historyRepository;
    private final OrderIdempotencyKeyRepository idempotencyKeyRepository;
    private final OrderOperationIntentRepository intentRepository;

    public OrderStateStore(
            CustomerRepository customerRepository,
            OrderRepository orderRepository,
            OrderItemRepository itemRepository,
            OrderStatusHistoryRepository historyRepository,
            OrderIdempotencyKeyRepository idempotencyKeyRepository,
            OrderOperationIntentRepository intentRepository
    ) {
        this.customerRepository = customerRepository;
        this.orderRepository = orderRepository;
        this.itemRepository = itemRepository;
        this.historyRepository = historyRepository;
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.intentRepository = intentRepository;
    }

    public record ValidatedOrderLineSpec(
            UUID productId,
            UUID warehouseId,
            String warehouseCode,
            String sku,
            String productName,
            BigDecimal unitPrice,
            String currency,
            int quantity
    ) {
    }

    @Transactional(readOnly = true)
    public Optional<OrderIdempotencyKey> findIdempotencyKey(String key) {
        return idempotencyKeyRepository.findByIdempotencyKey(key);
    }

    @Transactional(readOnly = true)
    public OrderDetailResponse loadOrderDetail(UUID orderId) {
        Order order = orderRepository.findWithCustomerById(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order not found"));
        List<OrderItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(orderId);
        List<OrderStatusHistory> history = historyRepository.findByOrderIdOrderByOccurredAtAsc(orderId);
        List<OrderOperationIntent> intents = intentRepository.findByOrderIdOrderByCreatedAtAsc(orderId);
        return OrderMappers.toDetail(order, items, history, intents);
    }

    @Transactional(readOnly = true)
    public Customer requireActiveCustomer(UUID customerId) {
        Customer customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Customer not found"));
        if (!customer.isActive()) {
            throw new BusinessException(ErrorCode.CONFLICT, "Cannot create order for inactive customer " + customer.getCustomerCode());
        }
        return customer;
    }

    @Transactional
    public UUID persistNewOrderWithIntents(
            UUID customerId,
            UUID primaryWarehouseId,
            String primaryWarehouseCode,
            String currency,
            BigDecimal subtotal,
            BigDecimal tax,
            BigDecimal shipping,
            String notes,
            String orderIdempotencyKey,
            String requestHash,
            List<ValidatedOrderLineSpec> lines,
            int maxIntentAttempts,
            ActorContext actor,
            String correlationId
    ) {
        Customer customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Customer not found"));
        if (!customer.isActive()) {
            throw new BusinessException(ErrorCode.CONFLICT, "Customer is inactive");
        }

        UUID orderId = UUID.randomUUID();
        String orderNumber = "ORD-" + ORDER_NUM_DATE.format(Instant.now()) + "-"
                + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);

        Order order = new Order(
                orderId,
                orderNumber,
                customer,
                primaryWarehouseId,
                primaryWarehouseCode,
                currency,
                subtotal,
                tax,
                shipping,
                notes,
                actor.userId(),
                actor.email(),
                correlationId
        );
        orderRepository.save(order);
        historyRepository.save(new OrderStatusHistory(
                order, null, OrderStatus.CREATED, "Order persisted with server-side catalog and price snapshots",
                actor.userId(), actor.email(), correlationId
        ));

        OrderStatus prev = order.transitionTo(OrderStatus.INVENTORY_PENDING, "Persisting inventory reservation intents before remote allocation");
        orderRepository.save(order);
        historyRepository.save(new OrderStatusHistory(
                order, prev, OrderStatus.INVENTORY_PENDING, "Reservation orchestration initiated",
                actor.userId(), actor.email(), correlationId
        ));

        int lineNo = 1;
        for (ValidatedOrderLineSpec line : lines) {
            UUID itemId = UUID.randomUUID();
            String resKey = "ord:" + orderId + ":item:" + itemId + ":reserve";
            OrderItem item = new OrderItem(
                    itemId,
                    order,
                    lineNo++,
                    line.productId(),
                    line.warehouseId(),
                    line.warehouseCode(),
                    line.sku(),
                    line.productName(),
                    line.unitPrice(),
                    line.currency(),
                    line.quantity(),
                    resKey
            );
            itemRepository.save(item);

            OrderOperationIntent intent = new OrderOperationIntent(
                    order,
                    item,
                    OperationIntentType.RESERVE_ITEM,
                    resKey,
                    line.productId(),
                    line.warehouseId(),
                    null,
                    line.quantity(),
                    maxIntentAttempts,
                    correlationId
            );
            intentRepository.save(intent);
        }

        idempotencyKeyRepository.saveAndFlush(new OrderIdempotencyKey(
                orderIdempotencyKey, requestHash, order, actor.userId()
        ));
        return orderId;
    }

    @Transactional(readOnly = true)
    public List<OrderOperationIntent> loadOrderIntents(UUID orderId) {
        return intentRepository.findByOrderIdOrderByCreatedAtAsc(orderId);
    }

    @Transactional(readOnly = true)
    public List<OrderItem> loadOrderItems(UUID orderId) {
        return itemRepository.findByOrderIdOrderByLineNumberAsc(orderId);
    }

    @Transactional
    public OrderOperationIntent markIntentInProgress(UUID intentId, Instant leaseUntil) {
        OrderOperationIntent intent = intentRepository.findByIdForUpdate(intentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Operation intent not found"));
        intent.markInProgress(leaseUntil);
        return intentRepository.save(intent);
    }

    @Transactional
    public void recordReserveSucceeded(UUID intentId, UUID itemId, InventoryReservationSnapshot snapshot) {
        OrderOperationIntent intent = intentRepository.findByIdForUpdate(intentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Intent not found"));
        OrderItem item = itemRepository.findByIdForUpdate(itemId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order item not found"));

        if ("EXPIRED".equalsIgnoreCase(snapshot.status())) {
            item.markExpired();
            intent.markTerminalFailure(200, "RESERVATION_EXPIRED", "Inventory reservation already expired during recovery");
        } else if ("RELEASED".equalsIgnoreCase(snapshot.status())) {
            item.markReleased();
            intent.markCompensated(200);
        } else {
            item.markReserved(snapshot.id(), snapshot.expiresAt());
            intent.markSucceeded(snapshot.id(), 201);
        }
        itemRepository.save(item);
        intentRepository.save(intent);
    }

    @Transactional
    public void recordReserveTerminalFailure(UUID intentId, UUID itemId, Integer httpStatus, String errorCode, String message) {
        OrderOperationIntent intent = intentRepository.findByIdForUpdate(intentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Intent not found"));
        OrderItem item = itemRepository.findByIdForUpdate(itemId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order item not found"));
        intent.markTerminalFailure(httpStatus, errorCode, message);
        item.markFailed(message);
        intentRepository.save(intent);
        itemRepository.save(item);
    }

    @Transactional
    public boolean recordReserveRetryableFailure(
            UUID intentId,
            UUID itemId,
            Integer httpStatus,
            String errorCode,
            String message,
            long retryBackoffSeconds
    ) {
        OrderOperationIntent intent = intentRepository.findByIdForUpdate(intentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Intent not found"));
        OrderItem item = itemRepository.findByIdForUpdate(itemId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order item not found"));
        boolean exhausted = intent.getAttemptCount() >= intent.getMaxAttempts();
        if (exhausted) {
            intent.markTerminalFailure(httpStatus, errorCode, "Exhausted retries: " + message);
            item.markFailed(message);
        } else {
            Instant nextRetry = Instant.now().plusSeconds(Math.max(1L, retryBackoffSeconds * intent.getAttemptCount()));
            intent.markRetryableFailure(httpStatus, errorCode, message, nextRetry);
            item.markPendingRetry(message);
        }
        intentRepository.save(intent);
        itemRepository.save(item);
        return exhausted;
    }

    @Transactional
    public void finalizeOrderReservedAndAwaitingPayment(UUID orderId, ActorContext actor, String correlationId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order not found"));
        if (order.getStatus() == OrderStatus.AWAITING_PAYMENT
                || order.getStatus() == OrderStatus.CANCELLED
                || order.getStatus() == OrderStatus.CANCELLATION_PENDING
                || order.getStatus() == OrderStatus.EXPIRED) {
            return;
        }
        List<OrderItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(orderId);
        if (items.isEmpty() || items.stream().anyMatch(i -> i.getReservationStatus() != OrderItemReservationStatus.RESERVED)) {
            return;
        }
        Instant earliestExpiry = items.stream()
                .map(OrderItem::getReservationExpiresAt)
                .filter(Objects::nonNull)
                .min(Instant::compareTo)
                .orElse(null);
        order.updateReservationExpiresAt(earliestExpiry);

        if (order.getStatus() == OrderStatus.INVENTORY_PENDING) {
            OrderStatus prev1 = order.transitionTo(OrderStatus.INVENTORY_RESERVED, "All order line items reserved across target warehouses");
            historyRepository.save(new OrderStatusHistory(
                    order, prev1, OrderStatus.INVENTORY_RESERVED, "All line items reserved in inventory",
                    actor.userId(), actor.email(), correlationId
            ));
        }
        if (order.getStatus() == OrderStatus.INVENTORY_RESERVED) {
            OrderStatus prev2 = order.transitionTo(OrderStatus.AWAITING_PAYMENT, "Inventory allocated; ready for Phase 5 payment processing");
            historyRepository.save(new OrderStatusHistory(
                    order, prev2, OrderStatus.AWAITING_PAYMENT, "Order prepared for payment capture",
                    actor.userId(), actor.email(), correlationId
            ));
        }
        orderRepository.save(order);
    }

    /**
     * Persists compensating RELEASE_ITEM intents before any remote release network call.
     */
    @Transactional
    public List<UUID> prepareReleaseIntentsForReservedItems(
            UUID orderId,
            boolean markOrderCancellationPending,
            String reason,
            int maxAttempts,
            ActorContext actor,
            String correlationId
    ) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order not found"));

        if (markOrderCancellationPending && order.getStatus() != OrderStatus.CANCELLATION_PENDING) {
            if (!order.getStatus().isCancellable()) {
                throw new BusinessException(ErrorCode.CONFLICT, "Order cannot be cancelled in current status " + order.getStatus());
            }
            OrderStatus prev = order.transitionTo(OrderStatus.CANCELLATION_PENDING, reason);
            orderRepository.save(order);
            historyRepository.save(new OrderStatusHistory(
                    order, prev, OrderStatus.CANCELLATION_PENDING, reason, actor.userId(), actor.email(), correlationId
            ));
        }

        List<OrderItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(orderId);
        List<OrderOperationIntent> existingIntents = intentRepository.findByOrderIdOrderByCreatedAtAsc(orderId);

        List<UUID> releaseIntentIds = new ArrayList<>();
        for (OrderItem item : items) {
            if ((item.getReservationStatus() == OrderItemReservationStatus.RESERVED
                    || item.getReservationStatus() == OrderItemReservationStatus.RELEASE_PENDING)
                    && item.getReservationId() != null) {
                Optional<OrderOperationIntent> activeRelease = existingIntents.stream()
                        .filter(in -> in.getOperationType() == OperationIntentType.RELEASE_ITEM
                                && in.getOrderItem() != null
                                && in.getOrderItem().getId().equals(item.getId())
                                && (in.getStatus() == OperationIntentStatus.PENDING
                                || in.getStatus() == OperationIntentStatus.FAILED_RETRYABLE
                                || in.getStatus() == OperationIntentStatus.IN_PROGRESS))
                        .findFirst();
                if (activeRelease.isPresent()) {
                    releaseIntentIds.add(activeRelease.get().getId());
                } else {
                    item.markReleasePending();
                    itemRepository.save(item);
                    String relKey = "ord:" + orderId + ":item:" + item.getId() + ":release:" + UUID.randomUUID().toString().substring(0, 8);
                    OrderOperationIntent saved = intentRepository.save(new OrderOperationIntent(
                            order,
                            item,
                            OperationIntentType.RELEASE_ITEM,
                            relKey,
                            item.getProductId(),
                            item.getWarehouseId(),
                            item.getReservationId(),
                            item.getQuantity(),
                            maxAttempts,
                            correlationId
                    ));
                    releaseIntentIds.add(saved.getId());
                }
            }
        }
        return releaseIntentIds;
    }

    @Transactional
    public void recordReleaseCompensated(UUID intentId, UUID itemId, boolean expiredOnRemote) {
        OrderOperationIntent intent = intentRepository.findByIdForUpdate(intentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Intent not found"));
        OrderItem item = itemRepository.findByIdForUpdate(itemId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Item not found"));
        intent.markCompensated(200);
        if (expiredOnRemote) {
            item.markExpired();
        } else {
            item.markReleased();
        }
        intentRepository.save(intent);
        itemRepository.save(item);
    }

    @Transactional
    public void recordReleaseFailure(UUID intentId, Integer httpStatus, String errorCode, String message, long retryBackoffSeconds) {
        OrderOperationIntent intent = intentRepository.findByIdForUpdate(intentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Intent not found"));
        if (intent.getAttemptCount() >= intent.getMaxAttempts()) {
            intent.markTerminalFailure(httpStatus, errorCode, "Release retries exhausted: " + message);
        } else {
            intent.markRetryableFailure(
                    httpStatus,
                    errorCode,
                    message,
                    Instant.now().plusSeconds(Math.max(1L, retryBackoffSeconds * intent.getAttemptCount()))
            );
        }
        intentRepository.save(intent);
    }

    @Transactional
    public void markOrderInventoryFailed(UUID orderId, String failureReason, ActorContext actor, String correlationId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order not found"));
        if (order.getStatus() == OrderStatus.INVENTORY_FAILED || order.getStatus().isTerminal()) {
            return;
        }
        OrderStatus prev = order.transitionTo(OrderStatus.INVENTORY_FAILED, failureReason);
        orderRepository.save(order);
        historyRepository.save(new OrderStatusHistory(
                order, prev, OrderStatus.INVENTORY_FAILED, failureReason, actor.userId(), actor.email(), correlationId
        ));
    }

    @Transactional
    public void finalizeOrderCancelledIfNoReservedItems(UUID orderId, String reason, ActorContext actor, String correlationId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order not found"));
        if (order.getStatus() == OrderStatus.CANCELLED) {
            return;
        }
        List<OrderItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(orderId);
        boolean anyStillReserved = items.stream().anyMatch(i ->
                i.getReservationStatus() == OrderItemReservationStatus.RESERVED
                        || i.getReservationStatus() == OrderItemReservationStatus.RELEASE_PENDING);
        if (anyStillReserved) {
            return;
        }
        OrderStatus prev = order.transitionTo(OrderStatus.CANCELLED, reason);
        orderRepository.save(order);
        historyRepository.save(new OrderStatusHistory(
                order, prev, OrderStatus.CANCELLED, reason, actor.userId(), actor.email(), correlationId
        ));
    }

    @Transactional
    public void finalizeOrderExpiredIfNoReservedItems(UUID orderId, String reason, ActorContext actor, String correlationId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order not found"));
        if (order.getStatus() == OrderStatus.EXPIRED || order.getStatus() == OrderStatus.CANCELLED) {
            return;
        }
        List<OrderItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(orderId);
        boolean anyStillReserved = items.stream().anyMatch(i ->
                i.getReservationStatus() == OrderItemReservationStatus.RESERVED
                        || i.getReservationStatus() == OrderItemReservationStatus.RELEASE_PENDING);
        if (anyStillReserved) {
            return;
        }
        OrderStatus prev = order.transitionTo(OrderStatus.EXPIRED, reason);
        orderRepository.save(order);
        historyRepository.save(new OrderStatusHistory(
                order, prev, OrderStatus.EXPIRED, reason, actor.userId(), actor.email(), correlationId
        ));
    }

    @Transactional
    public void updateItemExpiredFromRemote(UUID itemId) {
        OrderItem item = itemRepository.findByIdForUpdate(itemId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Item not found"));
        item.markExpired();
        itemRepository.save(item);
    }

    @Transactional
    public void prepareFailedOrderForRetry(UUID orderId, int maxAttempts, ActorContext actor, String correlationId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order not found"));
        if (order.getStatus() != OrderStatus.INVENTORY_FAILED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Only INVENTORY_FAILED orders can restart allocation (current=" + order.getStatus() + ")");
        }
        OrderStatus prev = order.transitionTo(OrderStatus.INVENTORY_PENDING, "Manual order recovery retry initiated");
        orderRepository.save(order);
        historyRepository.save(new OrderStatusHistory(
                order, prev, OrderStatus.INVENTORY_PENDING, "Retrying inventory reservation after previous failure",
                actor.userId(), actor.email(), correlationId
        ));

        List<OrderItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(orderId);
        String suffix = ":retry-" + UUID.randomUUID().toString().substring(0, 8);
        for (OrderItem item : items) {
            if (item.getReservationStatus() != OrderItemReservationStatus.RESERVED) {
                String newKey = "ord:" + orderId + ":item:" + item.getId() + ":reserve" + suffix;
                item.resetForNewAttempt(newKey);
                itemRepository.save(item);
                intentRepository.save(new OrderOperationIntent(
                        order,
                        item,
                        OperationIntentType.RESERVE_ITEM,
                        newKey,
                        item.getProductId(),
                        item.getWarehouseId(),
                        null,
                        item.getQuantity(),
                        maxAttempts,
                        correlationId
                ));
            }
        }
    }

    @Transactional(readOnly = true)
    public OrderPaymentContextResponse getPaymentContext(UUID orderId) {
        Order order = orderRepository.findWithCustomerById(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order not found"));
        return toPaymentContext(order);
    }

    /**
     * Acquires a pessimistic row lock on Order to serialize payment initiation against concurrent cancellation.
     */
    @Transactional
    public OrderPaymentContextResponse lockOrderForPayment(
            UUID orderId,
            PaymentLockRequest request,
            ActorContext actor,
            String correlationId
    ) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order not found"));

        OrderStatus current = order.getStatus();
        if (current == OrderStatus.CANCELLED || current == OrderStatus.CANCELLATION_PENDING) {
            throw new BusinessException(ErrorCode.CONFLICT, "Order is already cancelled or cancellation is pending");
        }
        if (current == OrderStatus.EXPIRED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Order inventory reservations have expired; cannot initiate payment");
        }
        if (current == OrderStatus.CONFIRMED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Order is already confirmed and paid");
        }
        if (current == OrderStatus.PAYMENT_CONFIRMING_INVENTORY || current == OrderStatus.COMPENSATION_REQUIRED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Order payment already settled in state " + current);
        }
        if (current == OrderStatus.PAYMENT_PENDING) {
            if (order.getPaymentId() != null && !order.getPaymentId().equals(request.paymentId())) {
                throw new BusinessException(ErrorCode.CONFLICT, "Order already has an active payment attempt in progress");
            }
            order.syncPaymentSnapshot(request.paymentId(), request.paymentStatus(), null, null, Instant.now());
            orderRepository.save(order);
            return toPaymentContext(order);
        }

        if (current != OrderStatus.AWAITING_PAYMENT
                && current != OrderStatus.PAYMENT_FAILED
                && current != OrderStatus.PAYMENT_AUTHORIZED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Order cannot accept payment in state " + current);
        }

        Instant now = Instant.now();
        if (order.getReservationExpiresAt() != null && !order.getReservationExpiresAt().isAfter(now)) {
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "Order inventory reservations expired at " + order.getReservationExpiresAt() + "; cannot charge payment"
            );
        }

        List<OrderItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(orderId);
        if (items.isEmpty() || items.stream().anyMatch(i -> i.getReservationStatus() != OrderItemReservationStatus.RESERVED)) {
            throw new BusinessException(ErrorCode.CONFLICT, "Order line reservations are no longer active for payment");
        }

        OrderStatus prev = order.transitionTo(OrderStatus.PAYMENT_PENDING, "Payment lock acquired [" + request.paymentId() + "]");
        order.syncPaymentSnapshot(request.paymentId(), request.paymentStatus() != null ? request.paymentStatus() : "PENDING", null, null, now);
        orderRepository.save(order);
        historyRepository.save(new OrderStatusHistory(
                order, prev, OrderStatus.PAYMENT_PENDING,
                "Locked order for payment attempt " + request.paymentId(),
                actor.userId(), actor.email(), correlationId
        ));
        return toPaymentContext(order);
    }

    @Transactional
    public void markPaymentAuthorized(
            UUID orderId,
            PaymentStatusSyncRequest request,
            ActorContext actor,
            String correlationId
    ) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order not found"));
        order.syncPaymentSnapshot(request.paymentId(), request.paymentStatus(), null, null, Instant.now());
        if (order.getStatus() == OrderStatus.PAYMENT_PENDING || order.getStatus() == OrderStatus.AWAITING_PAYMENT) {
            OrderStatus prev = order.transitionTo(OrderStatus.PAYMENT_AUTHORIZED, request.reason());
            historyRepository.save(new OrderStatusHistory(
                    order, prev, OrderStatus.PAYMENT_AUTHORIZED,
                    request.reason() != null ? request.reason() : "Payment authorized pending capture",
                    actor.userId(), actor.email(), correlationId
            ));
        }
        orderRepository.save(order);
    }

    @Transactional
    public void markPaymentFailed(
            UUID orderId,
            PaymentStatusSyncRequest request,
            ActorContext actor,
            String correlationId
    ) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order not found"));
        order.syncPaymentSnapshot(request.paymentId(), request.paymentStatus(), null, null, Instant.now());
        if (order.getStatus() == OrderStatus.PAYMENT_PENDING || order.getStatus() == OrderStatus.PAYMENT_AUTHORIZED) {
            String reason = request.reason() != null && !request.reason().isBlank() ? request.reason() : "Payment failed";
            OrderStatus prev = order.transitionTo(OrderStatus.PAYMENT_FAILED, reason);
            historyRepository.save(new OrderStatusHistory(
                    order, prev, OrderStatus.PAYMENT_FAILED, reason,
                    actor.userId(), actor.email(), correlationId
            ));
        }
        orderRepository.save(order);
    }

    @Transactional
    public void releasePaymentLockToAwaitingPayment(
            UUID orderId,
            PaymentStatusSyncRequest request,
            ActorContext actor,
            String correlationId
    ) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order not found"));
        order.syncPaymentSnapshot(request.paymentId(), request.paymentStatus(), null, null, Instant.now());
        if (order.getStatus() == OrderStatus.PAYMENT_PENDING || order.getStatus() == OrderStatus.PAYMENT_AUTHORIZED) {
            String reason = request.reason() != null && !request.reason().isBlank() ? request.reason() : "Payment voided/cancelled";
            OrderStatus prev = order.transitionTo(OrderStatus.AWAITING_PAYMENT, reason);
            historyRepository.save(new OrderStatusHistory(
                    order, prev, OrderStatus.AWAITING_PAYMENT, reason,
                    actor.userId(), actor.email(), correlationId
            ));
        }
        orderRepository.save(order);
    }

    public record CaptureConfirmPrep(OrderStatus orderStatus, boolean readyToConfirm) {
    }

    @Transactional
    public CaptureConfirmPrep prepareCaptureConfirmationIntents(
            UUID orderId,
            PaymentCaptureConfirmRequest request,
            int maxAttempts,
            ActorContext actor,
            String correlationId
    ) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order not found"));

        if (!order.getCurrency().equalsIgnoreCase(request.currency())) {
            throw new BusinessException(ErrorCode.CONFLICT, "Captured currency mismatch against order currency " + order.getCurrency());
        }
        if (order.getTotalAmount().compareTo(request.capturedAmount()) != 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "Captured amount mismatch against authoritative order total " + order.getTotalAmount());
        }

        OrderStatus current = order.getStatus();
        if (current == OrderStatus.CONFIRMED) {
            order.syncPaymentSnapshot(request.paymentId(), "CAPTURED", request.capturedAmount(), null, Instant.now());
            orderRepository.save(order);
            return new CaptureConfirmPrep(OrderStatus.CONFIRMED, false);
        }
        if (current == OrderStatus.COMPENSATION_REQUIRED || current == OrderStatus.EXPIRED || current == OrderStatus.CANCELLED || current == OrderStatus.CANCELLATION_PENDING) {
            order.syncPaymentSnapshot(request.paymentId(), "CAPTURED", request.capturedAmount(), null, Instant.now());
            orderRepository.save(order);
            return new CaptureConfirmPrep(current, false);
        }

        order.syncPaymentSnapshot(request.paymentId(), "CAPTURED", request.capturedAmount(), null, Instant.now());
        if (current != OrderStatus.PAYMENT_CONFIRMING_INVENTORY) {
            if (current == OrderStatus.AWAITING_PAYMENT || current == OrderStatus.PAYMENT_FAILED || current == OrderStatus.PAYMENT_AUTHORIZED) {
                OrderStatus locked = order.transitionTo(OrderStatus.PAYMENT_PENDING, "Locking order for captured payment confirmation");
                historyRepository.save(new OrderStatusHistory(
                        order, locked, OrderStatus.PAYMENT_PENDING,
                        "Payment capture received [" + request.paymentId() + "]",
                        actor.userId(), actor.email(), correlationId
                ));
            }
            OrderStatus prev = order.transitionTo(OrderStatus.PAYMENT_CONFIRMING_INVENTORY, "Payment captured; confirming inventory reservations");
            historyRepository.save(new OrderStatusHistory(
                    order, prev, OrderStatus.PAYMENT_CONFIRMING_INVENTORY,
                    "Payment captured (" + request.providerTransactionRef() + "); confirming warehouse stock",
                    actor.userId(), actor.email(), correlationId
            ));
        }
        orderRepository.save(order);

        List<OrderItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(orderId);
        List<OrderOperationIntent> existingIntents = intentRepository.findByOrderIdOrderByCreatedAtAsc(orderId);

        for (OrderItem item : items) {
            if (item.getReservationStatus() == OrderItemReservationStatus.RESERVED && item.getReservationId() != null) {
                boolean hasOpenConfirm = existingIntents.stream().anyMatch(in ->
                        in.getOperationType() == OperationIntentType.CONFIRM_ITEM
                                && in.getOrderItem() != null
                                && in.getOrderItem().getId().equals(item.getId())
                                && (in.getStatus() == OperationIntentStatus.PENDING
                                || in.getStatus() == OperationIntentStatus.IN_PROGRESS
                                || in.getStatus() == OperationIntentStatus.FAILED_RETRYABLE));
                if (!hasOpenConfirm) {
                    String confirmKey = "ord:" + orderId + ":item:" + item.getId() + ":confirm:" + UUID.randomUUID().toString().substring(0, 8);
                    intentRepository.save(new OrderOperationIntent(
                            order,
                            item,
                            OperationIntentType.CONFIRM_ITEM,
                            confirmKey,
                            item.getProductId(),
                            item.getWarehouseId(),
                            item.getReservationId(),
                            item.getQuantity(),
                            maxAttempts,
                            correlationId
                    ));
                }
            }
        }
        return new CaptureConfirmPrep(OrderStatus.PAYMENT_CONFIRMING_INVENTORY, true);
    }

    @Transactional
    public void recordConfirmSucceeded(UUID intentId, UUID itemId) {
        OrderOperationIntent intent = intentRepository.findByIdForUpdate(intentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Intent not found"));
        OrderItem item = itemRepository.findByIdForUpdate(itemId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order item not found"));
        item.markConfirmed();
        intent.markSucceeded(item.getReservationId(), 200);
        itemRepository.save(item);
        intentRepository.save(intent);
    }

    @Transactional
    public boolean recordConfirmRetryableFailure(
            UUID intentId,
            UUID itemId,
            Integer httpStatus,
            String errorCode,
            String message,
            long retryBackoffSeconds
    ) {
        OrderOperationIntent intent = intentRepository.findByIdForUpdate(intentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Intent not found"));
        OrderItem item = itemRepository.findByIdForUpdate(itemId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order item not found"));
        boolean exhausted = intent.getAttemptCount() >= intent.getMaxAttempts();
        if (exhausted) {
            intent.markTerminalFailure(httpStatus, errorCode, "Confirm retries exhausted: " + message);
            item.markFailed(message);
        } else {
            intent.markRetryableFailure(
                    httpStatus, errorCode, message,
                    Instant.now().plusSeconds(Math.max(1L, retryBackoffSeconds * intent.getAttemptCount()))
            );
            item.markConfirmationFailure(message);
        }
        intentRepository.save(intent);
        itemRepository.save(item);
        return exhausted;
    }

    @Transactional
    public void recordConfirmTerminalFailure(
            UUID intentId,
            UUID itemId,
            boolean expired,
            Integer httpStatus,
            String errorCode,
            String message
    ) {
        OrderOperationIntent intent = intentRepository.findByIdForUpdate(intentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Intent not found"));
        OrderItem item = itemRepository.findByIdForUpdate(itemId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order item not found"));
        intent.markTerminalFailure(httpStatus, errorCode, message);
        if (expired) {
            item.markExpired();
        } else {
            item.markFailed(message);
        }
        intentRepository.save(intent);
        itemRepository.save(item);
    }

    @Transactional
    public boolean finalizeOrderConfirmedIfAllItemsConfirmed(UUID orderId, ActorContext actor, String correlationId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order not found"));
        if (order.getStatus() == OrderStatus.CONFIRMED) {
            return true;
        }
        if (order.getStatus() != OrderStatus.PAYMENT_CONFIRMING_INVENTORY) {
            return false;
        }
        if (!"CAPTURED".equalsIgnoreCase(order.getPaymentStatus()) || order.getPaidAmount().compareTo(order.getTotalAmount()) != 0) {
            return false;
        }
        List<OrderItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(orderId);
        if (items.isEmpty() || items.stream().anyMatch(i -> i.getReservationStatus() != OrderItemReservationStatus.CONFIRMED)) {
            return false;
        }
        OrderStatus prev = order.transitionTo(OrderStatus.CONFIRMED, "Payment captured and all inventory reservations confirmed");
        orderRepository.save(order);
        historyRepository.save(new OrderStatusHistory(
                order, prev, OrderStatus.CONFIRMED,
                "Order confirmed: payment captured and warehouse stock deducted",
                actor.userId(), actor.email(), correlationId
        ));
        return true;
    }

    public record ConfirmationCompensationPlan(List<UUID> reverseConfirmIntentIds, List<UUID> releaseIntentIds) {
    }

    @Transactional
    public ConfirmationCompensationPlan prepareCompensationReversalsAndEscalate(
            UUID orderId,
            String failureReason,
            int maxAttempts,
            ActorContext actor,
            String correlationId
    ) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order not found"));
        if (order.getStatus() == OrderStatus.PAYMENT_CONFIRMING_INVENTORY) {
            OrderStatus prev = order.transitionTo(OrderStatus.COMPENSATION_REQUIRED, failureReason);
            orderRepository.save(order);
            historyRepository.save(new OrderStatusHistory(
                    order, prev, OrderStatus.COMPENSATION_REQUIRED, failureReason,
                    actor.userId(), actor.email(), correlationId
            ));
        }

        List<OrderItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(orderId);
        List<OrderOperationIntent> existingIntents = intentRepository.findByOrderIdOrderByCreatedAtAsc(orderId);
        List<UUID> reverseIds = new ArrayList<>();
        List<UUID> releaseIds = new ArrayList<>();

        for (OrderItem item : items) {
            if (item.getReservationId() == null) {
                continue;
            }
            if (item.getReservationStatus() == OrderItemReservationStatus.CONFIRMED) {
                Optional<OrderOperationIntent> openRev = existingIntents.stream()
                        .filter(in -> in.getOperationType() == OperationIntentType.REVERSE_CONFIRMATION
                                && in.getOrderItem() != null
                                && in.getOrderItem().getId().equals(item.getId())
                                && in.getStatus() != OperationIntentStatus.FAILED_TERMINAL
                                && in.getStatus() != OperationIntentStatus.COMPENSATED)
                        .findFirst();
                if (openRev.isPresent()) {
                    reverseIds.add(openRev.get().getId());
                } else {
                    String revKey = "ord:" + orderId + ":item:" + item.getId() + ":revconf:" + UUID.randomUUID().toString().substring(0, 8);
                    OrderOperationIntent saved = intentRepository.save(new OrderOperationIntent(
                            order,
                            item,
                            OperationIntentType.REVERSE_CONFIRMATION,
                            revKey,
                            item.getProductId(),
                            item.getWarehouseId(),
                            item.getReservationId(),
                            item.getQuantity(),
                            maxAttempts,
                            correlationId
                    ));
                    reverseIds.add(saved.getId());
                }
            } else if (item.getReservationStatus() == OrderItemReservationStatus.RESERVED
                    || item.getReservationStatus() == OrderItemReservationStatus.RELEASE_PENDING) {
                Optional<OrderOperationIntent> openRel = existingIntents.stream()
                        .filter(in -> in.getOperationType() == OperationIntentType.RELEASE_ITEM
                                && in.getOrderItem() != null
                                && in.getOrderItem().getId().equals(item.getId())
                                && in.getStatus() != OperationIntentStatus.FAILED_TERMINAL
                                && in.getStatus() != OperationIntentStatus.COMPENSATED)
                        .findFirst();
                if (openRel.isPresent()) {
                    releaseIds.add(openRel.get().getId());
                } else {
                    item.markReleasePending();
                    itemRepository.save(item);
                    String relKey = "ord:" + orderId + ":item:" + item.getId() + ":release:" + UUID.randomUUID().toString().substring(0, 8);
                    OrderOperationIntent saved = intentRepository.save(new OrderOperationIntent(
                            order,
                            item,
                            OperationIntentType.RELEASE_ITEM,
                            relKey,
                            item.getProductId(),
                            item.getWarehouseId(),
                            item.getReservationId(),
                            item.getQuantity(),
                            maxAttempts,
                            correlationId
                    ));
                    releaseIds.add(saved.getId());
                }
            }
        }
        return new ConfirmationCompensationPlan(reverseIds, releaseIds);
    }

    @Transactional
    public void recordReverseConfirmationCompensated(UUID intentId, UUID itemId, String reason) {
        OrderOperationIntent intent = intentRepository.findByIdForUpdate(intentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Intent not found"));
        OrderItem item = itemRepository.findByIdForUpdate(itemId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order item not found"));
        intent.markCompensated(200);
        item.markReversed(reason);
        intentRepository.save(intent);
        itemRepository.save(item);
    }

    @Transactional
    public void completeCompensatedOrder(
            UUID orderId,
            PaymentRefundSyncRequest request,
            ActorContext actor,
            String correlationId
    ) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order not found"));
        order.syncPaymentSnapshot(request.paymentId(), request.paymentStatus(), null, request.refundedAmount(), Instant.now());

        if (order.getStatus() == OrderStatus.CANCELLED || order.getStatus() == OrderStatus.EXPIRED) {
            orderRepository.save(order);
            return;
        }

        if (order.getStatus() == OrderStatus.COMPENSATION_REQUIRED) {
            OrderStatus target = request.expiredDuringConfirmation() ? OrderStatus.EXPIRED : OrderStatus.CANCELLED;
            String reason = request.reason() != null && !request.reason().isBlank()
                    ? request.reason()
                    : "Compensating refund and inventory reversal completed";
            OrderStatus prev = order.transitionTo(target, reason);
            historyRepository.save(new OrderStatusHistory(
                    order, prev, target, reason, actor.userId(), actor.email(), correlationId
            ));
        }
        orderRepository.save(order);
    }

    @Transactional
    public void syncConfirmedOrderRefund(UUID orderId, PaymentRefundSyncRequest request) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order not found"));
        order.syncPaymentSnapshot(request.paymentId(), request.paymentStatus(), null, request.refundedAmount(), Instant.now());
        orderRepository.save(order);
    }

    private static OrderPaymentContextResponse toPaymentContext(Order order) {
        return new OrderPaymentContextResponse(
                order.getId(),
                order.getOrderNumber(),
                order.getCustomer().getId(),
                order.getCustomer().getCustomerCode(),
                order.getCustomer().getFullName(),
                order.getCustomer().getEmail(),
                order.getStatus(),
                order.getCurrency(),
                order.getSubtotalAmount(),
                order.getTaxAmount(),
                order.getShippingAmount(),
                order.getTotalAmount(),
                order.getReservationExpiresAt(),
                order.getPaymentId(),
                order.getPaymentStatus(),
                order.getPaidAmount(),
                order.getRefundedAmount()
        );
    }
}
