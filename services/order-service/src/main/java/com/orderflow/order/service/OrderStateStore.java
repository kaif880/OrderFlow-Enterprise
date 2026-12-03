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
                throw new BusinessException(ErrorCode.CONFLICT, "Order cannot be cancelled in terminal status " + order.getStatus());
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
}
