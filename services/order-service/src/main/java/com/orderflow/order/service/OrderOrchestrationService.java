package com.orderflow.order.service;

import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.order.client.InventoryClient;
import com.orderflow.order.client.InventoryClient.InventoryReservationSnapshot;
import com.orderflow.order.client.InventoryClient.ProductSnapshot;
import com.orderflow.order.client.InventoryClient.WarehouseSnapshot;
import com.orderflow.order.client.InventoryClientException;
import com.orderflow.order.client.PaymentLookupClient;
import com.orderflow.order.client.PaymentLookupClient.OrderPaymentSnapshot;
import com.orderflow.order.config.OrderProperties;
import com.orderflow.order.domain.OperationIntentStatus;
import com.orderflow.order.domain.OperationIntentType;
import com.orderflow.order.domain.Order;
import com.orderflow.order.domain.OrderIdempotencyKey;
import com.orderflow.order.domain.OrderItem;
import com.orderflow.order.domain.OrderItemReservationStatus;
import com.orderflow.order.domain.OrderOperationIntent;
import com.orderflow.order.domain.OrderStatus;
import com.orderflow.order.dto.OrderDtos.ActorContext;
import com.orderflow.order.dto.OrderDtos.CreateOrderRequest;
import com.orderflow.order.dto.OrderDtos.OrderDetailResponse;
import com.orderflow.order.dto.OrderDtos.OrderItemRequest;
import com.orderflow.order.dto.OrderDtos.OrderMetricsSummaryResponse;
import com.orderflow.order.dto.OrderDtos.OrderPaymentContextResponse;
import com.orderflow.order.dto.OrderDtos.OrderSummaryItem;
import com.orderflow.order.dto.OrderDtos.PaymentCaptureConfirmRequest;
import com.orderflow.order.dto.OrderDtos.PaymentCaptureConfirmResponse;
import com.orderflow.order.dto.OrderDtos.PaymentLockRequest;
import com.orderflow.order.dto.OrderDtos.PaymentRefundSyncRequest;
import com.orderflow.order.dto.OrderDtos.PaymentStatusSyncRequest;
import com.orderflow.order.dto.OrderDtos.ReconciliationSweepResponse;
import com.orderflow.order.repository.CustomerRepository;
import com.orderflow.order.repository.OrderItemRepository;
import com.orderflow.order.repository.OrderOperationIntentRepository;
import com.orderflow.order.repository.OrderRepository;
import com.orderflow.order.service.OrderStateStore.ValidatedOrderLineSpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Coordinates order lifecycle, server-side catalog/price validation, intent-backed
 * inventory reservations, compensation releases, cancellations, and reconciliation.
 * Never holds database locks across remote HTTP calls.
 */
@Service
public class OrderOrchestrationService {

    private static final Logger log = LoggerFactory.getLogger(OrderOrchestrationService.class);
    private static final Set<String> ORDER_SORT_FIELDS = Set.of("createdAt", "updatedAt", "orderNumber", "totalAmount", "status");
    private static final ActorContext RECONCILER_ACTOR = new ActorContext("SYSTEM", "order-reconciler@orderflow.local");

    private final OrderStateStore stateStore;
    private final InventoryClient inventoryClient;
    private final PaymentLookupClient paymentLookupClient;
    private final OrderProperties orderProperties;
    private final OrderRepository orderRepository;
    private final OrderItemRepository itemRepository;
    private final CustomerRepository customerRepository;
    private final OrderOperationIntentRepository intentRepository;

    @Autowired(required = false)
    private OrderSagaCoordinator sagaCoordinator;

    public OrderOrchestrationService(
            OrderStateStore stateStore,
            InventoryClient inventoryClient,
            PaymentLookupClient paymentLookupClient,
            OrderProperties orderProperties,
            OrderRepository orderRepository,
            OrderItemRepository itemRepository,
            CustomerRepository customerRepository,
            OrderOperationIntentRepository intentRepository
    ) {
        this.stateStore = stateStore;
        this.inventoryClient = inventoryClient;
        this.paymentLookupClient = paymentLookupClient;
        this.orderProperties = orderProperties;
        this.orderRepository = orderRepository;
        this.itemRepository = itemRepository;
        this.customerRepository = customerRepository;
        this.intentRepository = intentRepository;
    }

    public OrderDetailResponse createOrder(CreateOrderRequest request, ActorContext actor) {
        String idempotencyKey = request.idempotencyKey().trim();
        String requestHash = computeCreateOrderHash(request);

        Optional<OrderIdempotencyKey> existingKeyOpt = stateStore.findIdempotencyKey(idempotencyKey);
        if (existingKeyOpt.isPresent()) {
            OrderIdempotencyKey existing = existingKeyOpt.get();
            if (!existing.getRequestHash().equals(requestHash)) {
                throw new BusinessException(ErrorCode.CONFLICT, "Idempotency key already used with different order payload");
            }
            return stateStore.loadOrderDetail(existing.getOrder().getId());
        }

        // Local customer check & duplicate line validation
        stateStore.requireActiveCustomer(request.customerId());
        validateNoDuplicateLines(request);

        // Remote server-side validation outside any DB transaction/lock
        Map<UUID, WarehouseSnapshot> warehouses = new HashMap<>();
        Map<UUID, ProductSnapshot> products = new HashMap<>();

        WarehouseSnapshot primaryWh = loadActiveWarehouse(request.warehouseId(), warehouses);
        String expectedCurrency = null;
        BigDecimal subtotal = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        List<ValidatedOrderLineSpec> validatedLines = new ArrayList<>();

        for (OrderItemRequest itemReq : request.items()) {
            UUID lineWhId = itemReq.warehouseId() != null ? itemReq.warehouseId() : request.warehouseId();
            WarehouseSnapshot lineWh = loadActiveWarehouse(lineWhId, warehouses);
            ProductSnapshot prod = loadActiveProduct(itemReq.productId(), products);

            if (prod.unitPrice() == null || prod.unitPrice().signum() < 0) {
                throw new BusinessException(ErrorCode.CONFLICT, "Invalid unit price for SKU " + prod.sku());
            }
            if (expectedCurrency == null) {
                expectedCurrency = prod.currency();
            } else if (!expectedCurrency.equalsIgnoreCase(prod.currency())) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "All items in an order must share currency " + expectedCurrency);
            }

            BigDecimal normalizedUnitPrice = prod.unitPrice().setScale(4, RoundingMode.HALF_UP);
            BigDecimal lineTotal = normalizedUnitPrice.multiply(BigDecimal.valueOf(itemReq.quantity())).setScale(4, RoundingMode.HALF_UP);
            subtotal = subtotal.add(lineTotal).setScale(4, RoundingMode.HALF_UP);

            validatedLines.add(new ValidatedOrderLineSpec(
                    prod.id(),
                    lineWh.id(),
                    lineWh.code(),
                    prod.sku(),
                    prod.name(),
                    normalizedUnitPrice,
                    prod.currency(),
                    itemReq.quantity()
            ));
        }

        BigDecimal taxAmount = subtotal.multiply(safeRate(orderProperties.getTaxRate())).setScale(4, RoundingMode.HALF_UP);
        BigDecimal shippingAmount = subtotal.signum() > 0 ? safeRate(orderProperties.getShippingFee()) : BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        String correlationId = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);

        UUID orderId;
        try {
            orderId = stateStore.persistNewOrderWithIntents(
                    request.customerId(),
                    primaryWh.id(),
                    primaryWh.code(),
                    expectedCurrency,
                    subtotal,
                    taxAmount,
                    shippingAmount,
                    request.notes() != null && !request.notes().isBlank() ? request.notes().trim() : null,
                    idempotencyKey,
                    requestHash,
                    validatedLines,
                    orderProperties.getInventory().getIntentMaxAttempts(),
                    actor,
                    correlationId
            );
        } catch (DataIntegrityViolationException ex) {
            OrderIdempotencyKey winner = stateStore.findIdempotencyKey(idempotencyKey).orElseThrow(() -> ex);
            if (!winner.getRequestHash().equals(requestHash)) {
                throw new BusinessException(ErrorCode.CONFLICT, "Idempotency key already used with different order payload");
            }
            return stateStore.loadOrderDetail(winner.getOrder().getId());
        }

        if (orderProperties.isAsyncSagaEnabled() && sagaCoordinator != null) {
            sagaCoordinator.initiateReserveInventorySaga(orderId, actor, correlationId);
            return stateStore.loadOrderDetail(orderId);
        }

        orchestratePendingReserveIntents(orderId, actor, correlationId);
        return stateStore.loadOrderDetail(orderId);
    }

    public OrderDetailResponse cancelOrder(UUID orderId, String reason, ActorContext actor) {
        String effectiveReason = (reason != null && !reason.isBlank()) ? reason.trim() : "Order cancelled by operator";
        String correlationId = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);

        OrderDetailResponse preCheck = stateStore.loadOrderDetail(orderId);
        if (!preCheck.status().isCancellable()) {
            throw new BusinessException(ErrorCode.CONFLICT, "Order cannot be cancelled in current status " + preCheck.status());
        }

        if (orderProperties.isAsyncSagaEnabled() && sagaCoordinator != null) {
            sagaCoordinator.initiateCancelReleaseSaga(orderId, effectiveReason, actor, correlationId);
            return stateStore.loadOrderDetail(orderId);
        }

        // If any in-flight RESERVE_ITEM intent might have actually succeeded before timeout/crash,
        // probe by-key before transitioning so no orphaned inventory reservation leaks!
        reconcileUnresolvedReserveIntentsBeforeCancel(orderId);

        List<UUID> releaseIntentIds = stateStore.prepareReleaseIntentsForReservedItems(
                orderId,
                true,
                effectiveReason,
                orderProperties.getInventory().getIntentMaxAttempts(),
                actor,
                correlationId
        );

        executeReleaseIntentList(orderId, releaseIntentIds, effectiveReason);
        stateStore.finalizeOrderCancelledIfNoReservedItems(orderId, effectiveReason, actor, correlationId);
        return stateStore.loadOrderDetail(orderId);
    }

    public OrderDetailResponse retryOrder(UUID orderId, ActorContext actor) {
        String correlationId = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);
        OrderDetailResponse current = stateStore.loadOrderDetail(orderId);
        OrderStatus status = current.status();

        if (status == OrderStatus.INVENTORY_FAILED) {
            stateStore.prepareFailedOrderForRetry(
                    orderId,
                    orderProperties.getInventory().getIntentMaxAttempts(),
                    actor,
                    correlationId
            );
            orchestratePendingReserveIntents(orderId, actor, correlationId);
        } else if (status == OrderStatus.INVENTORY_PENDING) {
            orchestratePendingReserveIntents(orderId, actor, correlationId);
        } else if (status == OrderStatus.PAYMENT_CONFIRMING_INVENTORY) {
            executeConfirmIntents(orderId, current.orderNumber(), actor, correlationId);
        } else if (status == OrderStatus.COMPENSATION_REQUIRED) {
            reconcileCompensationRequiredOrder(orderId, current.failureReason(), actor, correlationId);
        } else if (status == OrderStatus.CANCELLATION_PENDING) {
            String reason = current.cancellationReason() != null ? current.cancellationReason() : "Retry pending cancellation release";
            List<UUID> releaseIntentIds = stateStore.prepareReleaseIntentsForReservedItems(
                    orderId, false, reason, orderProperties.getInventory().getIntentMaxAttempts(), actor, correlationId);
            executeReleaseIntentList(orderId, releaseIntentIds, reason);
            stateStore.finalizeOrderCancelledIfNoReservedItems(orderId, reason, actor, correlationId);
        } else {
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "Order cannot be retried in status " + status
            );
        }
        return stateStore.loadOrderDetail(orderId);
    }

    public OrderPaymentContextResponse getPaymentContext(UUID orderId) {
        return stateStore.getPaymentContext(orderId);
    }

    public OrderPaymentContextResponse lockOrderForPayment(UUID orderId, PaymentLockRequest request, ActorContext actor) {
        return stateStore.lockOrderForPayment(orderId, request, actor, MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY));
    }

    public OrderDetailResponse markPaymentAuthorized(UUID orderId, PaymentStatusSyncRequest request, ActorContext actor) {
        stateStore.markPaymentAuthorized(orderId, request, actor, MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY));
        return stateStore.loadOrderDetail(orderId);
    }

    public OrderDetailResponse markPaymentFailed(UUID orderId, PaymentStatusSyncRequest request, ActorContext actor) {
        stateStore.markPaymentFailed(orderId, request, actor, MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY));
        return stateStore.loadOrderDetail(orderId);
    }

    public OrderDetailResponse releasePaymentLock(UUID orderId, PaymentStatusSyncRequest request, ActorContext actor) {
        stateStore.releasePaymentLockToAwaitingPayment(orderId, request, actor, MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY));
        return stateStore.loadOrderDetail(orderId);
    }

    public PaymentCaptureConfirmResponse confirmOrderAfterPayment(
            UUID orderId,
            PaymentCaptureConfirmRequest request,
            ActorContext actor
    ) {
        String correlationId = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);
        OrderStateStore.CaptureConfirmPrep prep = stateStore.prepareCaptureConfirmationIntents(
                orderId,
                request,
                orderProperties.getInventory().getIntentMaxAttempts(),
                actor,
                correlationId
        );
        OrderDetailResponse detail = stateStore.loadOrderDetail(orderId);
        if (!prep.readyToConfirm()) {
            if (prep.orderStatus() == OrderStatus.CONFIRMED) {
                return new PaymentCaptureConfirmResponse(orderId, detail.orderNumber(), OrderStatus.CONFIRMED, "CONFIRMED", false, null);
            }
            boolean expired = prep.orderStatus() == OrderStatus.EXPIRED;
            return new PaymentCaptureConfirmResponse(
                    orderId, detail.orderNumber(), prep.orderStatus(), "COMPENSATION_REQUIRED",
                    expired, "Order state (" + prep.orderStatus() + ") no longer allows fulfillment; payment refund required"
            );
        }
        return executeConfirmIntents(orderId, detail.orderNumber(), actor, correlationId);
    }

    public OrderDetailResponse completeCompensatedOrder(UUID orderId, PaymentRefundSyncRequest request, ActorContext actor) {
        stateStore.completeCompensatedOrder(orderId, request, actor, MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY));
        return stateStore.loadOrderDetail(orderId);
    }

    public OrderDetailResponse syncConfirmedOrderRefund(UUID orderId, PaymentRefundSyncRequest request) {
        stateStore.syncConfirmedOrderRefund(orderId, request);
        return stateStore.loadOrderDetail(orderId);
    }

    public ReconciliationSweepResponse reconcilePendingAndExpiredOrders() {
        Instant now = Instant.now();
        int intentsProcessed = 0;
        Set<UUID> touchedOrders = new HashSet<>();

        List<UUID> inFlightOrderIds = orderRepository.findInFlightOrderIds(PageRequest.of(0, 50));
        for (UUID orderId : inFlightOrderIds) {
            OrderDetailResponse order = stateStore.loadOrderDetail(orderId);
            if (order.status() == OrderStatus.INVENTORY_PENDING) {
                intentsProcessed += orchestratePendingReserveIntents(orderId, RECONCILER_ACTOR, order.correlationId());
                touchedOrders.add(orderId);
            } else if (order.status() == OrderStatus.CANCELLATION_PENDING) {
                String reason = order.cancellationReason() != null ? order.cancellationReason() : "Reconciler release retry";
                List<UUID> relIds = stateStore.prepareReleaseIntentsForReservedItems(
                        orderId, false, reason, orderProperties.getInventory().getIntentMaxAttempts(), RECONCILER_ACTOR, order.correlationId());
                intentsProcessed += executeReleaseIntentList(orderId, relIds, reason);
                stateStore.finalizeOrderCancelledIfNoReservedItems(orderId, reason, RECONCILER_ACTOR, order.correlationId());
                touchedOrders.add(orderId);
            } else if (order.status() == OrderStatus.PAYMENT_CONFIRMING_INVENTORY) {
                PaymentCaptureConfirmResponse res = executeConfirmIntents(orderId, order.orderNumber(), RECONCILER_ACTOR, order.correlationId());
                if ("COMPENSATION_REQUIRED".equals(res.outcome()) && order.paymentId() != null) {
                    paymentLookupClient.requestCompensationRefund(order.paymentId(), res.reason(), res.expiredDuringConfirmation());
                }
                intentsProcessed++;
                touchedOrders.add(orderId);
            } else if (order.status() == OrderStatus.COMPENSATION_REQUIRED) {
                reconcileCompensationRequiredOrder(orderId, order.failureReason(), RECONCILER_ACTOR, order.correlationId());
                intentsProcessed++;
                touchedOrders.add(orderId);
            } else if (order.status() == OrderStatus.PAYMENT_PENDING
                    && order.updatedAt() != null
                    && !order.updatedAt().plusSeconds(orderProperties.getPaymentPendingStaleSeconds()).isAfter(now)) {
                reconcileStalePaymentPendingOrder(order);
                touchedOrders.add(orderId);
            }
        }

        // Handle any standalone retryable RELEASE_ITEM intents (e.g. failed partial compensation on INVENTORY_FAILED orders)
        List<UUID> dueIntentIds = intentRepository.findDueIntentIds(now, PageRequest.of(0, 50));
        for (UUID intentId : dueIntentIds) {
            OrderOperationIntent intent = intentRepository.findById(intentId).orElse(null);
            if (intent != null && intent.getOperationType() == OperationIntentType.RELEASE_ITEM) {
                int processed = executeReleaseIntentList(intent.getOrder().getId(), List.of(intentId), "Compensation release reconciliation");
                intentsProcessed += processed;
                touchedOrders.add(intent.getOrder().getId());
            }
        }

        int expiredClosed = 0;
        List<UUID> dueExpiredOrders = orderRepository.findDueExpiredOrderIds(now, PageRequest.of(0, 50));
        for (UUID orderId : dueExpiredOrders) {
            if (reconcileExpiredOrder(orderId)) {
                expiredClosed++;
            }
        }

        if (intentsProcessed > 0 || expiredClosed > 0) {
            log.info("Order reconciliation sweep completed [intentsProcessed={}, ordersReconciled={}, expiredClosed={}]",
                    intentsProcessed, touchedOrders.size(), expiredClosed);
        }
        return new ReconciliationSweepResponse(intentsProcessed, touchedOrders.size(), expiredClosed, now);
    }

    public PageResponse<OrderSummaryItem> listOrders(
            OrderStatus status,
            UUID customerId,
            UUID warehouseId,
            String search,
            boolean failedOnly,
            int page,
            int size,
            String sortBy,
            String sortDir
    ) {
        Pageable pageable = OrderMappers.buildPageable(page, size, sortBy, sortDir, ORDER_SORT_FIELDS, "createdAt");
        Page<Order> result = orderRepository.search(
                status,
                customerId,
                warehouseId,
                OrderMappers.normalizeLikePattern(search),
                failedOnly,
                pageable
        );
        return OrderMappers.toPage(result, o -> {
            int count = itemRepository.findByOrderIdOrderByLineNumberAsc(o.getId()).size();
            return OrderMappers.toSummary(o, count);
        });
    }

    public OrderDetailResponse getOrder(UUID orderId) {
        return stateStore.loadOrderDetail(orderId);
    }

    public OrderMetricsSummaryResponse getSummary() {
        long total = orderRepository.count();
        long awaitingPayment = orderRepository.countByStatus(OrderStatus.AWAITING_PAYMENT);
        long paymentPending = orderRepository.countByStatus(OrderStatus.PAYMENT_PENDING)
                + orderRepository.countByStatus(OrderStatus.PAYMENT_AUTHORIZED)
                + orderRepository.countByStatus(OrderStatus.PAYMENT_CONFIRMING_INVENTORY);
        long confirmed = orderRepository.countByStatus(OrderStatus.CONFIRMED);
        long compensationRequired = orderRepository.countByStatus(OrderStatus.COMPENSATION_REQUIRED)
                + orderRepository.countByStatus(OrderStatus.PAYMENT_FAILED);
        long pending = orderRepository.countByStatus(OrderStatus.INVENTORY_PENDING);
        long failed = orderRepository.countByStatus(OrderStatus.INVENTORY_FAILED);
        long cancelPending = orderRepository.countByStatus(OrderStatus.CANCELLATION_PENDING);
        long cancelled = orderRepository.countByStatus(OrderStatus.CANCELLED);
        long expired = orderRepository.countByStatus(OrderStatus.EXPIRED);
        long activeCustomers = customerRepository.count((root, q, cb) -> cb.equal(root.get("active"), true));
        long recoverableIntents = intentRepository.countByStatusIn(List.of(
                OperationIntentStatus.PENDING,
                OperationIntentStatus.IN_PROGRESS,
                OperationIntentStatus.FAILED_RETRYABLE
        ));
        BigDecimal awaitingValue = orderRepository.sumTotalAmountByStatus(OrderStatus.AWAITING_PAYMENT);

        return new OrderMetricsSummaryResponse(
                total,
                awaitingPayment,
                paymentPending,
                confirmed,
                compensationRequired,
                pending,
                failed,
                cancelPending,
                cancelled,
                expired,
                activeCustomers,
                recoverableIntents,
                awaitingValue != null ? awaitingValue : BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP)
        );
    }

    private int orchestratePendingReserveIntents(UUID orderId, ActorContext actor, String correlationId) {
        List<OrderOperationIntent> allIntents = stateStore.loadOrderIntents(orderId);
        List<OrderOperationIntent> pendingReserveIntents = allIntents.stream()
                .filter(in -> in.getOperationType() == OperationIntentType.RESERVE_ITEM
                        && (in.getStatus() == OperationIntentStatus.PENDING
                        || in.getStatus() == OperationIntentStatus.FAILED_RETRYABLE
                        || in.getStatus() == OperationIntentStatus.IN_PROGRESS))
                .toList();

        OrderDetailResponse snapshot = stateStore.loadOrderDetail(orderId);
        String orderNumber = snapshot.orderNumber();
        int processed = 0;

        for (OrderOperationIntent intent : pendingReserveIntents) {
            if (intent.getStatus() == OperationIntentStatus.FAILED_RETRYABLE
                    && intent.getAttemptCount() >= intent.getMaxAttempts()) {
                compensateAndFailOrder(
                        orderId,
                        "Exhausted bounded retries reserving SKU / item " + intent.getTargetProductId(),
                        actor,
                        correlationId
                );
                return processed;
            }

            UUID itemId = intent.getOrderItem() != null ? intent.getOrderItem().getId() : null;
            if (itemId == null) {
                continue;
            }
            processed++;

            // If restarting or retrying an already-attempted intent, first probe Inventory by key for lost HTTP responses!
            if (intent.getAttemptCount() > 0) {
                try {
                    Optional<InventoryReservationSnapshot> recovered = inventoryClient.findReservationByKey(intent.getIdempotencyKey());
                    if (recovered.isPresent()) {
                        stateStore.recordReserveSucceeded(intent.getId(), itemId, recovered.get());
                        continue;
                    }
                } catch (InventoryClientException probeEx) {
                    if (probeEx.isRetryable()) {
                        boolean exhausted = stateStore.recordReserveRetryableFailure(
                                intent.getId(), itemId, probeEx.getHttpStatus(),
                                probeEx.getErrorCode().name(), probeEx.getMessage(),
                                orderProperties.getInventory().getIntentRetryBackoffSeconds()
                        );
                        if (exhausted) {
                            compensateAndFailOrder(orderId, probeEx.getMessage(), actor, correlationId);
                        }
                        return processed;
                    }
                }
            }

            stateStore.markIntentInProgress(intent.getId(), Instant.now().plusSeconds(30));

            try {
                InventoryReservationSnapshot reserved = inventoryClient.reserveStock(
                        intent.getTargetProductId(),
                        intent.getTargetWarehouseId(),
                        intent.getRequestedQuantity(),
                        intent.getIdempotencyKey(),
                        orderNumber,
                        orderProperties.getReservationTtlMinutes()
                );
                stateStore.recordReserveSucceeded(intent.getId(), itemId, reserved);
            } catch (InventoryClientException ex) {
                if (!ex.isRetryable()) {
                    stateStore.recordReserveTerminalFailure(
                            intent.getId(),
                            itemId,
                            ex.getHttpStatus(),
                            ex.getErrorCode().name(),
                            ex.getMessage()
                    );
                    compensateAndFailOrder(orderId, ex.getMessage(), actor, correlationId);
                    return processed;
                }

                boolean exhausted = stateStore.recordReserveRetryableFailure(
                        intent.getId(),
                        itemId,
                        ex.getHttpStatus(),
                        ex.getErrorCode().name(),
                        ex.getMessage(),
                        orderProperties.getInventory().getIntentRetryBackoffSeconds()
                );
                if (exhausted) {
                    compensateAndFailOrder(orderId, "Inventory service unavailable after bounded retries: " + ex.getMessage(), actor, correlationId);
                }
                return processed;
            }
        }

        stateStore.finalizeOrderReservedAndAwaitingPayment(orderId, actor, correlationId);
        return processed;
    }

    private void compensateAndFailOrder(UUID orderId, String failureReason, ActorContext actor, String correlationId) {
        List<UUID> releaseIntentIds = stateStore.prepareReleaseIntentsForReservedItems(
                orderId,
                false,
                "Compensating release after failure: " + failureReason,
                orderProperties.getInventory().getIntentMaxAttempts(),
                actor,
                correlationId
        );
        executeReleaseIntentList(orderId, releaseIntentIds, "Compensating release: " + failureReason);
        stateStore.markOrderInventoryFailed(orderId, failureReason, actor, correlationId);
    }

    private int executeReleaseIntentList(UUID orderId, List<UUID> releaseIntentIds, String reason) {
        int processed = 0;
        for (UUID releaseIntentId : releaseIntentIds) {
            OrderOperationIntent intent = intentRepository.findById(releaseIntentId).orElse(null);
            if (intent == null || intent.getStatus() == OperationIntentStatus.COMPENSATED || intent.getOrderItem() == null) {
                continue;
            }
            UUID itemId = intent.getOrderItem().getId();
            UUID resId = intent.getTargetReservationId();
            if (resId == null) {
                continue;
            }
            processed++;
            stateStore.markIntentInProgress(releaseIntentId, Instant.now().plusSeconds(30));

            try {
                InventoryReservationSnapshot remote = inventoryClient.releaseReservation(resId, reason);
                boolean expiredOnRemote = "EXPIRED".equalsIgnoreCase(remote.status());
                stateStore.recordReleaseCompensated(releaseIntentId, itemId, expiredOnRemote);
            } catch (InventoryClientException ex) {
                log.warn("Release compensation intent failed [orderId={}, reservationId={}]: {}", orderId, resId, ex.getMessage());
                stateStore.recordReleaseFailure(
                        releaseIntentId,
                        ex.getHttpStatus(),
                        ex.getErrorCode().name(),
                        ex.getMessage(),
                        orderProperties.getInventory().getIntentRetryBackoffSeconds()
                );
            }
        }
        return processed;
    }

    private void reconcileUnresolvedReserveIntentsBeforeCancel(UUID orderId) {
        List<OrderOperationIntent> intents = stateStore.loadOrderIntents(orderId);
        for (OrderOperationIntent intent : intents) {
            if (intent.getOperationType() == OperationIntentType.RESERVE_ITEM
                    && intent.getAttemptCount() > 0
                    && intent.getOrderItem() != null
                    && (intent.getStatus() == OperationIntentStatus.IN_PROGRESS
                    || intent.getStatus() == OperationIntentStatus.FAILED_RETRYABLE)) {
                try {
                    Optional<InventoryReservationSnapshot> remote = inventoryClient.findReservationByKey(intent.getIdempotencyKey());
                    if (remote.isPresent()) {
                        stateStore.recordReserveSucceeded(intent.getId(), intent.getOrderItem().getId(), remote.get());
                    }
                } catch (InventoryClientException ex) {
                    log.debug("Pre-cancel reservation probe skipped [key={}]: {}", intent.getIdempotencyKey(), ex.getMessage());
                }
            }
        }
    }

    private boolean reconcileExpiredOrder(UUID orderId) {
        List<OrderItem> items = stateStore.loadOrderItems(orderId);
        boolean anyExpired = false;
        Instant now = Instant.now();

        for (OrderItem item : items) {
            if (item.getReservationStatus() == OrderItemReservationStatus.EXPIRED) {
                anyExpired = true;
            } else if (item.getReservationStatus() == OrderItemReservationStatus.RESERVED && item.getReservationId() != null) {
                try {
                    Optional<InventoryReservationSnapshot> remoteOpt = inventoryClient.getReservation(item.getReservationId());
                    if (remoteOpt.isPresent() && "EXPIRED".equalsIgnoreCase(remoteOpt.get().status())) {
                        stateStore.updateItemExpiredFromRemote(item.getId());
                        anyExpired = true;
                    } else if (remoteOpt.isPresent() && "RELEASED".equalsIgnoreCase(remoteOpt.get().status())) {
                        // Also reflects terminal disappearance on inventory side
                        stateStore.updateItemExpiredFromRemote(item.getId());
                        anyExpired = true;
                    } else if (item.getReservationExpiresAt() != null && !item.getReservationExpiresAt().isAfter(now)) {
                        anyExpired = true;
                    }
                } catch (InventoryClientException ex) {
                    log.debug("Unable to check remote expiry for reservation {}: {}", item.getReservationId(), ex.getMessage());
                }
            }
        }

        if (!anyExpired) {
            return false;
        }

        OrderDetailResponse detail = stateStore.loadOrderDetail(orderId);
        List<UUID> relIds = stateStore.prepareReleaseIntentsForReservedItems(
                orderId,
                false,
                "Release remaining reservations on expired order",
                orderProperties.getInventory().getIntentMaxAttempts(),
                RECONCILER_ACTOR,
                detail.correlationId()
        );
        executeReleaseIntentList(orderId, relIds, "Order reservation expired reconciliation");
        stateStore.finalizeOrderExpiredIfNoReservedItems(
                orderId,
                "Inventory reservation TTL expired",
                RECONCILER_ACTOR,
                detail.correlationId()
        );
        return true;
    }

    private PaymentCaptureConfirmResponse executeConfirmIntents(
            UUID orderId,
            String orderNumber,
            ActorContext actor,
            String correlationId
    ) {
        List<OrderOperationIntent> allIntents = stateStore.loadOrderIntents(orderId);
        List<OrderOperationIntent> confirmIntents = allIntents.stream()
                .filter(in -> in.getOperationType() == OperationIntentType.CONFIRM_ITEM
                        && (in.getStatus() == OperationIntentStatus.PENDING
                        || in.getStatus() == OperationIntentStatus.FAILED_RETRYABLE
                        || in.getStatus() == OperationIntentStatus.IN_PROGRESS))
                .toList();

        for (OrderOperationIntent intent : confirmIntents) {
            if (intent.getStatus() == OperationIntentStatus.FAILED_RETRYABLE
                    && intent.getAttemptCount() >= intent.getMaxAttempts()) {
                return escalateAndCompensateConfirmation(
                        orderId,
                        orderNumber,
                        "Exhausted bounded retries confirming inventory reservation " + intent.getTargetReservationId(),
                        false,
                        actor,
                        correlationId
                );
            }

            UUID itemId = intent.getOrderItem() != null ? intent.getOrderItem().getId() : null;
            UUID resId = intent.getTargetReservationId();
            if (itemId == null || resId == null) {
                continue;
            }

            if (intent.getAttemptCount() > 0) {
                try {
                    Optional<InventoryReservationSnapshot> remote = inventoryClient.getReservation(resId);
                    if (remote.isPresent()) {
                        String st = remote.get().status();
                        if ("CONFIRMED".equalsIgnoreCase(st)) {
                            stateStore.recordConfirmSucceeded(intent.getId(), itemId);
                            continue;
                        }
                        if ("EXPIRED".equalsIgnoreCase(st) || "RELEASED".equalsIgnoreCase(st)) {
                            boolean expired = "EXPIRED".equalsIgnoreCase(st);
                            stateStore.recordConfirmTerminalFailure(
                                    intent.getId(), itemId, expired, 409, "CONFLICT",
                                    "Reservation " + resId + " already " + st + " before confirmation"
                            );
                            return escalateAndCompensateConfirmation(
                                    orderId, orderNumber,
                                    "Reservation " + resId + " already " + st + " during payment processing",
                                    expired, actor, correlationId
                            );
                        }
                    }
                } catch (InventoryClientException probeEx) {
                    if (probeEx.isRetryable()) {
                        boolean exhausted = stateStore.recordConfirmRetryableFailure(
                                intent.getId(), itemId, probeEx.getHttpStatus(),
                                probeEx.getErrorCode().name(), probeEx.getMessage(),
                                orderProperties.getInventory().getIntentRetryBackoffSeconds()
                        );
                        if (exhausted) {
                            return escalateAndCompensateConfirmation(
                                    orderId, orderNumber, probeEx.getMessage(), false, actor, correlationId
                            );
                        }
                        return new PaymentCaptureConfirmResponse(
                                orderId, orderNumber, OrderStatus.PAYMENT_CONFIRMING_INVENTORY,
                                "RETRY_PENDING", false, probeEx.getMessage()
                        );
                    }
                }
            }

            stateStore.markIntentInProgress(intent.getId(), Instant.now().plusSeconds(30));

            try {
                inventoryClient.confirmReservation(resId, "Payment captured for order " + orderNumber);
                stateStore.recordConfirmSucceeded(intent.getId(), itemId);
            } catch (InventoryClientException ex) {
                if (!ex.isRetryable()) {
                    boolean expired = ex.getMessage() != null && ex.getMessage().toLowerCase().contains("expired");
                    stateStore.recordConfirmTerminalFailure(
                            intent.getId(), itemId, expired, ex.getHttpStatus(), ex.getErrorCode().name(), ex.getMessage()
                    );
                    return escalateAndCompensateConfirmation(
                            orderId, orderNumber, ex.getMessage(), expired, actor, correlationId
                    );
                }

                boolean exhausted = stateStore.recordConfirmRetryableFailure(
                        intent.getId(), itemId, ex.getHttpStatus(), ex.getErrorCode().name(), ex.getMessage(),
                        orderProperties.getInventory().getIntentRetryBackoffSeconds()
                );
                if (exhausted) {
                    return escalateAndCompensateConfirmation(
                            orderId, orderNumber,
                            "Inventory confirmation retries exhausted: " + ex.getMessage(),
                            false, actor, correlationId
                    );
                }
                return new PaymentCaptureConfirmResponse(
                        orderId, orderNumber, OrderStatus.PAYMENT_CONFIRMING_INVENTORY,
                        "RETRY_PENDING", false, ex.getMessage()
                );
            }
        }

        boolean confirmed = stateStore.finalizeOrderConfirmedIfAllItemsConfirmed(orderId, actor, correlationId);
        if (confirmed) {
            return new PaymentCaptureConfirmResponse(orderId, orderNumber, OrderStatus.CONFIRMED, "CONFIRMED", false, null);
        }

        OrderDetailResponse refreshed = stateStore.loadOrderDetail(orderId);
        boolean hasExpiredOrFailedItem = refreshed.items().stream().anyMatch(i ->
                i.reservationStatus() == OrderItemReservationStatus.EXPIRED
                        || i.reservationStatus() == OrderItemReservationStatus.FAILED
                        || i.reservationStatus() == OrderItemReservationStatus.RELEASED);
        if (hasExpiredOrFailedItem) {
            boolean anyExpired = refreshed.items().stream().anyMatch(i -> i.reservationStatus() == OrderItemReservationStatus.EXPIRED);
            return escalateAndCompensateConfirmation(
                    orderId, orderNumber,
                    "Order line inventory no longer reserved before final confirmation",
                    anyExpired, actor, correlationId
            );
        }

        return new PaymentCaptureConfirmResponse(
                orderId, orderNumber, refreshed.status(), "RETRY_PENDING", false,
                "Inventory confirmation incomplete; recovery retry queued"
        );
    }

    private PaymentCaptureConfirmResponse escalateAndCompensateConfirmation(
            UUID orderId,
            String orderNumber,
            String failureReason,
            boolean expiredDuringConfirm,
            ActorContext actor,
            String correlationId
    ) {
        OrderStateStore.ConfirmationCompensationPlan plan = stateStore.prepareCompensationReversalsAndEscalate(
                orderId, failureReason, orderProperties.getInventory().getIntentMaxAttempts(), actor, correlationId
        );
        executeReverseConfirmIntentList(orderId, plan.reverseConfirmIntentIds(), "Compensating partial confirmation: " + failureReason);
        executeReleaseIntentList(orderId, plan.releaseIntentIds(), "Releasing remaining holds: " + failureReason);

        return new PaymentCaptureConfirmResponse(
                orderId, orderNumber, OrderStatus.COMPENSATION_REQUIRED,
                "COMPENSATION_REQUIRED", expiredDuringConfirm, failureReason
        );
    }

    private void executeReverseConfirmIntentList(UUID orderId, List<UUID> reverseIntentIds, String reason) {
        for (UUID intentId : reverseIntentIds) {
            OrderOperationIntent intent = intentRepository.findById(intentId).orElse(null);
            if (intent == null || intent.getStatus() == OperationIntentStatus.COMPENSATED || intent.getOrderItem() == null) {
                continue;
            }
            UUID itemId = intent.getOrderItem().getId();
            UUID resId = intent.getTargetReservationId();
            if (resId == null) {
                continue;
            }
            stateStore.markIntentInProgress(intentId, Instant.now().plusSeconds(30));
            try {
                inventoryClient.reverseConfirmation(resId, reason);
                stateStore.recordReverseConfirmationCompensated(intentId, itemId, reason);
            } catch (InventoryClientException ex) {
                log.warn("Confirmation reversal intent failed [orderId={}, reservationId={}]: {}", orderId, resId, ex.getMessage());
                stateStore.recordReleaseFailure(
                        intentId, ex.getHttpStatus(), ex.getErrorCode().name(), ex.getMessage(),
                        orderProperties.getInventory().getIntentRetryBackoffSeconds()
                );
            }
        }
    }

    private void reconcileCompensationRequiredOrder(UUID orderId, String failureReason, ActorContext actor, String correlationId) {
        String reason = failureReason != null ? failureReason : "Compensation recovery sweep";
        OrderStateStore.ConfirmationCompensationPlan plan = stateStore.prepareCompensationReversalsAndEscalate(
                orderId, reason, orderProperties.getInventory().getIntentMaxAttempts(), actor, correlationId
        );
        executeReverseConfirmIntentList(orderId, plan.reverseConfirmIntentIds(), "Retry confirmation reversal: " + reason);
        executeReleaseIntentList(orderId, plan.releaseIntentIds(), "Retry release hold: " + reason);

        OrderDetailResponse current = stateStore.loadOrderDetail(orderId);
        if (current.paymentId() != null) {
            boolean anyExpired = current.items().stream().anyMatch(i -> i.reservationStatus() == OrderItemReservationStatus.EXPIRED);
            Optional<OrderPaymentSnapshot> payOpt = paymentLookupClient.findLatestPaymentForOrder(orderId);
            if (payOpt.isPresent()) {
                OrderPaymentSnapshot pay = payOpt.get();
                if ("REFUNDED".equalsIgnoreCase(pay.status())) {
                    stateStore.completeCompensatedOrder(
                            orderId,
                            new PaymentRefundSyncRequest(pay.paymentId(), pay.status(), pay.refundedAmount(), true, anyExpired, reason, actor.userId(), actor.email()),
                            actor, correlationId
                    );
                } else if ("CAPTURED".equalsIgnoreCase(pay.status()) || "PARTIALLY_REFUNDED".equalsIgnoreCase(pay.status())) {
                    paymentLookupClient.requestCompensationRefund(pay.paymentId(), reason, anyExpired);
                }
            }
        }
    }

    private void reconcileStalePaymentPendingOrder(OrderDetailResponse order) {
        Optional<OrderPaymentSnapshot> payOpt = paymentLookupClient.findLatestPaymentForOrder(order.id());
        if (payOpt.isEmpty()) {
            stateStore.releasePaymentLockToAwaitingPayment(
                    order.id(),
                    new PaymentStatusSyncRequest(
                            order.paymentId() != null ? order.paymentId() : UUID.randomUUID(),
                            "CANCELLED",
                            "Released stale payment lock with no persisted payment",
                            RECONCILER_ACTOR.userId(),
                            RECONCILER_ACTOR.email()
                    ),
                    RECONCILER_ACTOR,
                    order.correlationId()
            );
            return;
        }
        OrderPaymentSnapshot pay = payOpt.get();
        if ("CAPTURED".equalsIgnoreCase(pay.status())) {
            PaymentCaptureConfirmResponse confirmRes = confirmOrderAfterPayment(
                    order.id(),
                    new PaymentCaptureConfirmRequest(
                            pay.paymentId(), pay.capturedAmount(), pay.currency(),
                            pay.status(), pay.providerCaptureRef(),
                            RECONCILER_ACTOR.userId(), RECONCILER_ACTOR.email()
                    ),
                    RECONCILER_ACTOR
            );
            if ("COMPENSATION_REQUIRED".equals(confirmRes.outcome())) {
                paymentLookupClient.requestCompensationRefund(pay.paymentId(), confirmRes.reason(), confirmRes.expiredDuringConfirmation());
            }
        } else if ("AUTHORIZED".equalsIgnoreCase(pay.status())) {
            markPaymentAuthorized(order.id(), new PaymentStatusSyncRequest(
                    pay.paymentId(), pay.status(), "Recovered AUTHORIZED status from Payment Service",
                    RECONCILER_ACTOR.userId(), RECONCILER_ACTOR.email()), RECONCILER_ACTOR);
        } else if ("FAILED".equalsIgnoreCase(pay.status())) {
            markPaymentFailed(order.id(), new PaymentStatusSyncRequest(
                    pay.paymentId(), pay.status(),
                    pay.failureReason() != null ? pay.failureReason() : "Recovered FAILED status from Payment Service",
                    RECONCILER_ACTOR.userId(), RECONCILER_ACTOR.email()), RECONCILER_ACTOR);
        } else if ("CANCELLED".equalsIgnoreCase(pay.status()) || "VOIDED".equalsIgnoreCase(pay.status())) {
            releasePaymentLock(order.id(), new PaymentStatusSyncRequest(
                    pay.paymentId(), pay.status(), "Recovered cancelled/voided lock from Payment Service",
                    RECONCILER_ACTOR.userId(), RECONCILER_ACTOR.email()), RECONCILER_ACTOR);
        }
    }

    private WarehouseSnapshot loadActiveWarehouse(UUID warehouseId, Map<UUID, WarehouseSnapshot> cache) {
        WarehouseSnapshot wh = cache.get(warehouseId);
        if (wh == null) {
            try {
                wh = inventoryClient.getWarehouse(warehouseId);
            } catch (InventoryClientException ex) {
                throw new BusinessException(ex.getErrorCode(), ex.getMessage());
            }
            cache.put(warehouseId, wh);
        }
        if (!"ACTIVE".equalsIgnoreCase(wh.status())) {
            throw new BusinessException(ErrorCode.CONFLICT, "Target warehouse is not active: " + wh.code() + " (" + wh.status() + ")");
        }
        return wh;
    }

    private ProductSnapshot loadActiveProduct(UUID productId, Map<UUID, ProductSnapshot> cache) {
        ProductSnapshot prod = cache.get(productId);
        if (prod == null) {
            try {
                prod = inventoryClient.getProduct(productId);
            } catch (InventoryClientException ex) {
                throw new BusinessException(ex.getErrorCode(), ex.getMessage());
            }
            cache.put(productId, prod);
        }
        if (!prod.active()) {
            throw new BusinessException(ErrorCode.CONFLICT, "Product is inactive in catalog: " + prod.sku());
        }
        return prod;
    }

    private static void validateNoDuplicateLines(CreateOrderRequest request) {
        Set<String> seenPairs = new HashSet<>();
        for (OrderItemRequest item : request.items()) {
            UUID wh = item.warehouseId() != null ? item.warehouseId() : request.warehouseId();
            String pair = item.productId() + ":" + wh;
            if (!seenPairs.add(pair)) {
                throw new BusinessException(
                        ErrorCode.VALIDATION_ERROR,
                        "Duplicate product/warehouse line item in order request; combine quantities into one line"
                );
            }
        }
    }

    private static BigDecimal safeRate(BigDecimal rate) {
        if (rate == null || rate.signum() < 0) {
            return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        }
        return rate.setScale(4, RoundingMode.HALF_UP);
    }

    private static String computeCreateOrderHash(CreateOrderRequest req) {
        StringBuilder sb = new StringBuilder();
        sb.append(req.customerId()).append('|')
                .append(req.warehouseId()).append('|')
                .append(req.notes() != null ? req.notes().trim() : "");
        req.items().stream()
                .map(i -> i.productId() + "@" + (i.warehouseId() != null ? i.warehouseId() : req.warehouseId()) + "x" + i.quantity())
                .sorted()
                .forEach(line -> sb.append('|').append(line));
        return OrderMappers.sha256Hex(sb.toString());
    }
}
