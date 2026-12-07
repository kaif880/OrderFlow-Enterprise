package com.orderflow.order.service;

import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.events.EventTypes;
import com.orderflow.common.contract.events.MessagingTopology;
import com.orderflow.common.contract.events.OrderFlowEventEnvelope;
import com.orderflow.common.contract.events.SagaEventPayloads.InventoryCommandPayload;
import com.orderflow.common.contract.events.SagaEventPayloads.InventoryLineItem;
import com.orderflow.common.contract.events.SagaEventPayloads.InventoryLineResult;
import com.orderflow.common.contract.events.SagaEventPayloads.InventoryReplyPayload;
import com.orderflow.common.contract.events.SagaEventPayloads.NotificationEventPayload;
import com.orderflow.common.contract.events.SagaEventPayloads.PaymentCommandPayload;
import com.orderflow.common.contract.events.SagaEventPayloads.PaymentEventPayload;
import com.orderflow.common.messaging.OutboxEventRecorder;
import com.orderflow.common.resilience.DistributedJobLock;
import com.orderflow.order.config.OrderProperties;
import com.orderflow.order.domain.IncidentFailureCategory;
import com.orderflow.order.domain.IncidentSeverity;
import com.orderflow.order.domain.OperationIntentStatus;
import com.orderflow.order.domain.OperationIntentType;
import com.orderflow.order.domain.Order;
import com.orderflow.order.domain.OrderItem;
import com.orderflow.order.domain.OrderItemReservationStatus;
import com.orderflow.order.domain.OrderOperationIntent;
import com.orderflow.order.domain.OrderStatus;
import com.orderflow.order.domain.OrderStatusHistory;
import com.orderflow.order.domain.SagaCompensation;
import com.orderflow.order.domain.SagaCompensationStatus;
import com.orderflow.order.domain.SagaCompensationType;
import com.orderflow.order.domain.SagaExecutionStatus;
import com.orderflow.order.domain.SagaHistory;
import com.orderflow.order.domain.SagaInstance;
import com.orderflow.order.domain.SagaStep;
import com.orderflow.order.domain.SagaStepStatus;
import com.orderflow.order.domain.SagaType;
import com.orderflow.order.dto.OrderDtos.ActorContext;
import com.orderflow.order.repository.OrderItemRepository;
import com.orderflow.order.repository.OrderOperationIntentRepository;
import com.orderflow.order.repository.OrderRepository;
import com.orderflow.order.repository.OrderStatusHistoryRepository;
import com.orderflow.order.repository.SagaCompensationRepository;
import com.orderflow.order.repository.SagaHistoryRepository;
import com.orderflow.order.repository.SagaInstanceRepository;
import com.orderflow.order.repository.SagaStepRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.orderflow.common.metrics.CommittedMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Persistent Saga Orchestrator hosted in Order Service.
 * Drives asynchronous RabbitMQ choreography/orchestration across Inventory, Payment, and Notification services
 * via transactional Outbox + Inbox records, maintaining one authoritative workflow per order.
 */
@Service
public class OrderSagaCoordinator {

    private static final Logger log = LoggerFactory.getLogger(OrderSagaCoordinator.class);
    private static final ActorContext SAGA_ACTOR = new ActorContext("ORDER_SAGA", "order-saga@orderflow.local");

    private final OrderRepository orderRepository;
    private final OrderItemRepository itemRepository;
    private final OrderStatusHistoryRepository orderHistoryRepository;
    private final OrderOperationIntentRepository intentRepository;
    private final SagaInstanceRepository sagaRepository;
    private final SagaStepRepository stepRepository;
    private final SagaHistoryRepository sagaHistoryRepository;
    private final SagaCompensationRepository compensationRepository;
    private final ObjectProvider<OutboxEventRecorder> outboxRecorderProvider;
    private final OrderProperties orderProperties;
    private final ObjectProvider<IncidentManagementService> incidentServiceProvider;
    private final ObjectProvider<DistributedJobLock> jobLockProvider;
    private final TransactionTemplate txTemplate;
    private final Map<SagaExecutionStatus, Timer> outcomeTimers = new EnumMap<>(SagaExecutionStatus.class);

    public OrderSagaCoordinator(
            OrderRepository orderRepository,
            OrderItemRepository itemRepository,
            OrderStatusHistoryRepository orderHistoryRepository,
            OrderOperationIntentRepository intentRepository,
            SagaInstanceRepository sagaRepository,
            SagaStepRepository stepRepository,
            SagaHistoryRepository sagaHistoryRepository,
            SagaCompensationRepository compensationRepository,
            ObjectProvider<OutboxEventRecorder> outboxRecorderProvider,
            OrderProperties orderProperties
    ) {
        this(orderRepository, itemRepository, orderHistoryRepository, intentRepository,
                sagaRepository, stepRepository, sagaHistoryRepository, compensationRepository,
                outboxRecorderProvider, orderProperties, null, null, null, null);
    }

    @Autowired
    public OrderSagaCoordinator(
            OrderRepository orderRepository,
            OrderItemRepository itemRepository,
            OrderStatusHistoryRepository orderHistoryRepository,
            OrderOperationIntentRepository intentRepository,
            SagaInstanceRepository sagaRepository,
            SagaStepRepository stepRepository,
            SagaHistoryRepository sagaHistoryRepository,
            SagaCompensationRepository compensationRepository,
            ObjectProvider<OutboxEventRecorder> outboxRecorderProvider,
            OrderProperties orderProperties,
            ObjectProvider<IncidentManagementService> incidentServiceProvider,
            ObjectProvider<DistributedJobLock> jobLockProvider,
            ObjectProvider<PlatformTransactionManager> txManagerProvider,
            ObjectProvider<MeterRegistry> registry
    ) {
        this.orderRepository = orderRepository;
        this.itemRepository = itemRepository;
        this.orderHistoryRepository = orderHistoryRepository;
        this.intentRepository = intentRepository;
        this.sagaRepository = sagaRepository;
        this.stepRepository = stepRepository;
        this.sagaHistoryRepository = sagaHistoryRepository;
        this.compensationRepository = compensationRepository;
        this.outboxRecorderProvider = outboxRecorderProvider;
        this.orderProperties = orderProperties;
        this.incidentServiceProvider = incidentServiceProvider;
        this.jobLockProvider = jobLockProvider;
        PlatformTransactionManager txMgr = txManagerProvider != null ? txManagerProvider.getIfAvailable() : null;
        this.txTemplate = txMgr != null ? new TransactionTemplate(txMgr) : null;
        MeterRegistry metrics = registry != null ? registry.getIfAvailable() : null;
        if (metrics != null) {
            for (SagaExecutionStatus outcome : List.of(SagaExecutionStatus.COMPLETED, SagaExecutionStatus.COMPENSATED,
                    SagaExecutionStatus.FAILED, SagaExecutionStatus.MANUAL_INTERVENTION_REQUIRED)) {
                outcomeTimers.put(outcome, metrics.timer("orderflow.saga.execution", "outcome", outcome.name()));
            }
        }
    }

    @Transactional
    public UUID initiateReserveInventorySaga(UUID orderId, ActorContext actor, String correlationId) {
        Order order = orderRepository.findByIdForUpdate(orderId).orElseThrow();
        String corr = safeCorrelation(correlationId, order.getCorrelationId());
        SagaInstance saga = sagaRepository.findTopByOrderIdOrderByStartedAtDesc(orderId)
                .orElseGet(() -> sagaRepository.save(SagaInstance.start(
                        orderId, order.getOrderNumber(), SagaType.ORDER_FULFILLMENT,
                        order.getStatus().name(), "RESERVE_INVENTORY", corr
                )));

        transitionOrderIfAllowed(order, OrderStatus.INVENTORY_PENDING, "Asynchronous inventory reservation dispatched", actor, corr);

        String stepKey = "saga:" + orderId + ":reserve";
        if (stepRepository.findByIdempotencyKey(stepKey).isPresent()) {
            return saga.getId();
        }

        List<OrderItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(orderId);
        List<InventoryLineItem> linePayloads = items.stream()
                .map(i -> new InventoryLineItem(
                        i.getId(), i.getProductId(), i.getWarehouseId(), i.getSkuSnapshot(),
                        i.getQuantity(), i.getReservationIdempotencyKey(), i.getReservationId()
                ))
                .toList();

        SagaStep step = stepRepository.save(SagaStep.create(
                saga.getId(), "RESERVE_INVENTORY", 1, stepKey, null,
                SagaStepStatus.DISPATCHED, "items=" + linePayloads.size()
        ));

        InventoryCommandPayload payload = new InventoryCommandPayload(
                saga.getId(), order.getId(), order.getOrderNumber(), step.getId(),
                actor.userId(), actor.email(), linePayloads, "Reserve stock for order " + order.getOrderNumber()
        );
        UUID eventId = recordOutbox(
                EventTypes.ORDER_RESERVE_INVENTORY_REQUESTED,
                MessagingTopology.RK_INV_CMD_RESERVE,
                "ORDER",
                order.getId().toString(),
                saga.getId(),
                corr,
                null,
                payload
        );
        step.markDispatched(eventId);
        stepRepository.save(step);

        sagaHistoryRepository.save(SagaHistory.record(
                saga.getId(), "STARTED", "RESERVE_INVENTORY_DISPATCHED",
                eventId, EventTypes.ORDER_RESERVE_INVENTORY_REQUESTED,
                "Dispatched inventory reservation command", actor.email(), corr
        ));
        return saga.getId();
    }

    @Transactional
    public void handleInventoryReservationCompleted(OrderFlowEventEnvelope<InventoryReplyPayload> envelope) {
        InventoryReplyPayload reply = envelope.payload();
        Order order = orderRepository.findByIdForUpdate(reply.orderId()).orElse(null);
        SagaInstance saga = sagaRepository.findById(reply.sagaId()).orElse(null);
        if (order == null || saga == null) {
            return;
        }
        // Out-of-order guard: ignore if order was already cancelled, expired, or confirmed
        if (order.getStatus() == OrderStatus.CANCELLED || order.getStatus() == OrderStatus.CANCELLATION_PENDING
                || order.getStatus() == OrderStatus.CONFIRMED || order.getStatus() == OrderStatus.EXPIRED) {
            sagaHistoryRepository.save(SagaHistory.record(
                    saga.getId(), saga.getCurrentState(), saga.getCurrentState(),
                    envelope.eventId(), envelope.eventType(),
                    "Ignored out-of-order inventory.reservation.completed in order status " + order.getStatus(),
                    SAGA_ACTOR.email(), envelope.correlationId()
            ));
            return;
        }

        Map<UUID, InventoryLineResult> byItemId = reply.items().stream()
                .collect(Collectors.toMap(InventoryLineResult::orderItemId, Function.identity(), (a, b) -> b));
        List<OrderItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(order.getId());
        Instant earliestExpiry = null;
        for (OrderItem item : items) {
            InventoryLineResult res = byItemId.get(item.getId());
            if (res != null && res.reservationId() != null) {
                item.markReserved(res.reservationId(), res.expiresAt());
                if (res.expiresAt() != null && (earliestExpiry == null || res.expiresAt().isBefore(earliestExpiry))) {
                    earliestExpiry = res.expiresAt();
                }
            }
        }
        itemRepository.saveAll(items);
        if (earliestExpiry != null) {
            order.updateReservationExpiresAt(earliestExpiry);
        }

        List<OrderOperationIntent> intents = intentRepository.findByOrderIdOrderByCreatedAtAsc(order.getId());
        for (OrderOperationIntent intent : intents) {
            if (intent.getOperationType() == OperationIntentType.RESERVE_ITEM && intent.getStatus() != OperationIntentStatus.SUCCEEDED) {
                InventoryLineResult res = intent.getOrderItem() != null ? byItemId.get(intent.getOrderItem().getId()) : null;
                intent.markSucceeded(res != null ? res.reservationId() : null, 200);
            }
        }
        intentRepository.saveAll(intents);

        stepRepository.findByIdempotencyKey("saga:" + order.getId() + ":reserve")
                .ifPresent(s -> {
                    s.markSucceeded("reservedItems=" + reply.items().size());
                    stepRepository.save(s);
                });

        String prevState = saga.getCurrentState();
        transitionOrderIfAllowed(order, OrderStatus.INVENTORY_RESERVED, "All line reservations confirmed", SAGA_ACTOR, envelope.correlationId());
        transitionOrderIfAllowed(order, OrderStatus.AWAITING_PAYMENT, "Order ready for payment authorization/capture", SAGA_ACTOR, envelope.correlationId());
        saga.advance("AWAITING_PAYMENT", "PAYMENT_WAIT", SagaExecutionStatus.IN_PROGRESS, null);
        sagaRepository.save(saga);
        sagaHistoryRepository.save(SagaHistory.record(
                saga.getId(), prevState, "AWAITING_PAYMENT", envelope.eventId(), envelope.eventType(),
                "Inventory reserved cleanly; awaiting payment", SAGA_ACTOR.email(), envelope.correlationId()
        ));
    }

    @Transactional
    public void handleInventoryReservationRejected(OrderFlowEventEnvelope<InventoryReplyPayload> envelope) {
        InventoryReplyPayload reply = envelope.payload();
        Order order = orderRepository.findByIdForUpdate(reply.orderId()).orElse(null);
        SagaInstance saga = sagaRepository.findById(reply.sagaId()).orElse(null);
        if (order == null || saga == null) {
            return;
        }
        if (order.getStatus() == OrderStatus.CANCELLED || order.getStatus() == OrderStatus.CONFIRMED) {
            return;
        }

        Map<UUID, InventoryLineResult> byItemId = reply.items().stream()
                .collect(Collectors.toMap(InventoryLineResult::orderItemId, Function.identity(), (a, b) -> b));
        List<OrderItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(order.getId());
        for (OrderItem item : items) {
            InventoryLineResult res = byItemId.get(item.getId());
            if (res != null && "RELEASED".equalsIgnoreCase(res.status())) {
                item.markReleased();
            } else {
                item.markFailed(res != null && res.errorMessage() != null ? res.errorMessage() : reply.reason());
            }
        }
        itemRepository.saveAll(items);

        stepRepository.findByIdempotencyKey("saga:" + order.getId() + ":reserve")
                .ifPresent(s -> {
                    s.markFailed(reply.reason(), "rejected");
                    stepRepository.save(s);
                });

        String prevState = saga.getCurrentState();
        transitionOrderIfAllowed(order, OrderStatus.INVENTORY_FAILED, reply.reason(), SAGA_ACTOR, envelope.correlationId());
        advanceWithOutcome(saga, "INVENTORY_FAILED", "RESERVE_INVENTORY", SagaExecutionStatus.FAILED, reply.reason());
        sagaRepository.save(saga);
        sagaHistoryRepository.save(SagaHistory.record(
                saga.getId(), prevState, "INVENTORY_FAILED", envelope.eventId(), envelope.eventType(),
                reply.reason(), SAGA_ACTOR.email(), envelope.correlationId()
        ));
        emitNotification(order, saga.getId(), null, "SAGA_RECOVERY_ALERT",
                "Order " + order.getOrderNumber() + " inventory reservation failed",
                "Inventory reservation rejected for order " + order.getOrderNumber() + ": " + reply.reason(),
                "WARNING", envelope.correlationId(), envelope.eventId().toString());
    }

    @Transactional
    public void handlePaymentEvent(OrderFlowEventEnvelope<PaymentEventPayload> envelope) {
        PaymentEventPayload pay = envelope.payload();
        Order order = orderRepository.findByIdForUpdate(pay.orderId()).orElse(null);
        if (order == null) {
            return;
        }
        String corr = safeCorrelation(envelope.correlationId(), order.getCorrelationId());
        SagaInstance saga = ensureSagaForOrder(order, pay.sagaId(), corr);

        switch (envelope.eventType()) {
            case EventTypes.PAYMENT_AUTHORIZED -> {
                if (order.getStatus() == OrderStatus.AWAITING_PAYMENT || order.getStatus() == OrderStatus.PAYMENT_PENDING) {
                    order.syncPaymentSnapshot(pay.paymentId(), pay.paymentStatus(), null, null, Instant.now());
                    transitionOrderIfAllowed(order, OrderStatus.PAYMENT_AUTHORIZED,
                            "Payment authorized (" + pay.paymentNumber() + ")", SAGA_ACTOR, corr);
                    String prev = saga.getCurrentState();
                    saga.advance("PAYMENT_AUTHORIZED", "PAYMENT_AUTHORIZED", SagaExecutionStatus.IN_PROGRESS, null);
                    sagaRepository.save(saga);
                    sagaHistoryRepository.save(SagaHistory.record(
                            saga.getId(), prev, "PAYMENT_AUTHORIZED", envelope.eventId(), envelope.eventType(),
                            "Payment authorized (" + pay.paymentNumber() + ")", pay.actorEmail(), corr
                    ));
                }
            }
            case EventTypes.PAYMENT_FAILED -> {
                if (order.getStatus() == OrderStatus.AWAITING_PAYMENT || order.getStatus() == OrderStatus.PAYMENT_PENDING) {
                    order.syncPaymentSnapshot(pay.paymentId(), pay.paymentStatus(), null, null, Instant.now());
                    transitionOrderIfAllowed(order, OrderStatus.PAYMENT_FAILED,
                            pay.failureReason() != null ? pay.failureReason() : "Payment failed", SAGA_ACTOR, corr);
                    String prev = saga.getCurrentState();
                    saga.advance("PAYMENT_FAILED", "PAYMENT_FAILED", SagaExecutionStatus.IN_PROGRESS, pay.failureReason());
                    sagaRepository.save(saga);
                    sagaHistoryRepository.save(SagaHistory.record(
                            saga.getId(), prev, "PAYMENT_FAILED", envelope.eventId(), envelope.eventType(),
                            pay.failureReason(), pay.actorEmail(), corr
                    ));
                    emitNotification(order, saga.getId(), pay.paymentId(), "PAYMENT_FAILED",
                            "Payment failed for order " + order.getOrderNumber(),
                            "Payment " + pay.paymentNumber() + " failed: " + (pay.failureReason() != null ? pay.failureReason() : pay.failureCode()),
                            "ERROR", corr, envelope.eventId().toString());
                }
            }
            case EventTypes.PAYMENT_VOIDED -> {
                if (order.getStatus() == OrderStatus.PAYMENT_AUTHORIZED || order.getStatus() == OrderStatus.PAYMENT_PENDING) {
                    order.syncPaymentSnapshot(pay.paymentId(), pay.paymentStatus(), null, null, Instant.now());
                    transitionOrderIfAllowed(order, OrderStatus.AWAITING_PAYMENT,
                            "Payment voided (" + pay.paymentNumber() + "); order reopened", SAGA_ACTOR, corr);
                    String prev = saga.getCurrentState();
                    saga.advance("AWAITING_PAYMENT", "PAYMENT_WAIT", SagaExecutionStatus.IN_PROGRESS, null);
                    sagaRepository.save(saga);
                    sagaHistoryRepository.save(SagaHistory.record(
                            saga.getId(), prev, "AWAITING_PAYMENT", envelope.eventId(), envelope.eventType(),
                            "Payment voided; order reopened for payment", pay.actorEmail(), corr
                    ));
                }
            }
            case EventTypes.PAYMENT_CAPTURED -> onPaymentCaptured(order, saga, envelope, pay, corr);
            case EventTypes.PAYMENT_REFUNDED -> onPaymentRefunded(order, saga, envelope, pay, corr);
            case EventTypes.PAYMENT_REFUND_FAILED -> onPaymentRefundFailed(order, saga, envelope, pay, corr);
            default -> log.debug("Unhandled payment event type {} in Saga", envelope.eventType());
        }
    }

    private void onPaymentCaptured(
            Order order,
            SagaInstance saga,
            OrderFlowEventEnvelope<PaymentEventPayload> envelope,
            PaymentEventPayload pay,
            String corr
    ) {
        // Authoritative workflow guard: if order already CONFIRMED or step already dispatched, ignore duplicate trigger!
        String confirmKey = "saga:" + order.getId() + ":confirm";
        if (order.getStatus() == OrderStatus.CONFIRMED || stepRepository.findByIdempotencyKey(confirmKey).isPresent()) {
            sagaHistoryRepository.save(SagaHistory.record(
                    saga.getId(), saga.getCurrentState(), saga.getCurrentState(),
                    envelope.eventId(), envelope.eventType(),
                    "Idempotent guard: CONFIRM_INVENTORY already initiated/completed for order",
                    pay.actorEmail(), corr
            ));
            return;
        }

        if (order.getStatus() == OrderStatus.CANCELLED || order.getStatus() == OrderStatus.CANCELLATION_PENDING
                || order.getStatus() == OrderStatus.EXPIRED || order.getStatus() == OrderStatus.INVENTORY_FAILED) {
            // Order can no longer be fulfilled; immediately trigger compensating refund!
            order.syncPaymentSnapshot(pay.paymentId(), pay.paymentStatus(), pay.capturedAmount(), null, Instant.now());
            dispatchPaymentCompensationRefund(order, saga, pay.paymentId(), pay.amount(), pay.currency(),
                    order.getStatus() == OrderStatus.EXPIRED,
                    "Order already in " + order.getStatus() + " when payment captured", corr, envelope.eventId().toString());
            return;
        }

        order.syncPaymentSnapshot(pay.paymentId(), pay.paymentStatus(), pay.capturedAmount(), null, Instant.now());
        transitionOrderIfAllowed(order, OrderStatus.PAYMENT_CONFIRMING_INVENTORY,
                "Payment captured (" + pay.paymentNumber() + "); dispatching inventory confirmation", SAGA_ACTOR, corr);

        List<OrderItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(order.getId());
        List<InventoryLineItem> confirmItems = items.stream()
                .map(i -> new InventoryLineItem(
                        i.getId(), i.getProductId(), i.getWarehouseId(), i.getSkuSnapshot(),
                        i.getQuantity(), i.getReservationIdempotencyKey(), i.getReservationId()
                ))
                .toList();

        SagaStep step = stepRepository.save(SagaStep.create(
                saga.getId(), "CONFIRM_INVENTORY", 2, confirmKey, null,
                SagaStepStatus.DISPATCHED, "paymentId=" + pay.paymentId()
        ));
        UUID cmdId = recordOutbox(
                EventTypes.ORDER_CONFIRM_INVENTORY_REQUESTED,
                MessagingTopology.RK_INV_CMD_CONFIRM,
                "ORDER",
                order.getId().toString(),
                saga.getId(),
                corr,
                envelope.eventId().toString(),
                new InventoryCommandPayload(
                        saga.getId(), order.getId(), order.getOrderNumber(), step.getId(),
                        pay.actorUserId(), pay.actorEmail(), confirmItems,
                        "Confirm reserved inventory after capture " + pay.paymentNumber()
                )
        );
        step.markDispatched(cmdId);
        stepRepository.save(step);

        String prev = saga.getCurrentState();
        saga.advance("CONFIRMING_INVENTORY", "CONFIRM_INVENTORY", SagaExecutionStatus.IN_PROGRESS, null);
        sagaRepository.save(saga);
        sagaHistoryRepository.save(SagaHistory.record(
                saga.getId(), prev, "CONFIRMING_INVENTORY", cmdId, EventTypes.ORDER_CONFIRM_INVENTORY_REQUESTED,
                "Dispatched inventory confirmation after payment capture", pay.actorEmail(), corr
        ));
    }

    @Transactional
    public void handleInventoryConfirmationCompleted(OrderFlowEventEnvelope<InventoryReplyPayload> envelope) {
        InventoryReplyPayload reply = envelope.payload();
        Order order = orderRepository.findByIdForUpdate(reply.orderId()).orElse(null);
        SagaInstance saga = sagaRepository.findById(reply.sagaId()).orElse(null);
        if (order == null || saga == null) {
            return;
        }
        if (order.getStatus() == OrderStatus.CONFIRMED) {
            return;
        }
        if (order.getStatus() == OrderStatus.CANCELLED || order.getStatus() == OrderStatus.EXPIRED
                || order.getStatus() == OrderStatus.COMPENSATION_REQUIRED) {
            sagaHistoryRepository.save(SagaHistory.record(
                    saga.getId(), saga.getCurrentState(), saga.getCurrentState(),
                    envelope.eventId(), envelope.eventType(),
                    "Out-of-order inventory.confirmation.completed while order in " + order.getStatus(),
                    SAGA_ACTOR.email(), envelope.correlationId()
            ));
            return;
        }

        List<OrderItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(order.getId());
        for (OrderItem item : items) {
            item.markConfirmed();
        }
        itemRepository.saveAll(items);

        stepRepository.findByIdempotencyKey("saga:" + order.getId() + ":confirm")
                .ifPresent(s -> {
                    s.markSucceeded("allItemsConfirmed=" + items.size());
                    stepRepository.save(s);
                });

        String prev = saga.getCurrentState();
        transitionOrderIfAllowed(order, OrderStatus.CONFIRMED,
                "Inventory confirmed and payment settled", SAGA_ACTOR, envelope.correlationId());
        advanceWithOutcome(saga, "CONFIRMED", "COMPLETED", SagaExecutionStatus.COMPLETED, null);
        sagaRepository.save(saga);
        sagaHistoryRepository.save(SagaHistory.record(
                saga.getId(), prev, "CONFIRMED", envelope.eventId(), envelope.eventType(),
                "Order fulfilled and confirmed", SAGA_ACTOR.email(), envelope.correlationId()
        ));
        emitNotification(order, saga.getId(), order.getPaymentId(), "ORDER_CONFIRMED",
                "Order " + order.getOrderNumber() + " confirmed",
                "Order " + order.getOrderNumber() + " payment captured and inventory confirmed.",
                "INFO", envelope.correlationId(), envelope.eventId().toString());
    }

    @Transactional
    public void handleInventoryConfirmationFailed(OrderFlowEventEnvelope<InventoryReplyPayload> envelope) {
        InventoryReplyPayload reply = envelope.payload();
        Order order = orderRepository.findByIdForUpdate(reply.orderId()).orElse(null);
        SagaInstance saga = sagaRepository.findById(reply.sagaId()).orElse(null);
        if (order == null || saga == null) {
            return;
        }

        Map<UUID, InventoryLineResult> byItemId = reply.items().stream()
                .collect(Collectors.toMap(InventoryLineResult::orderItemId, Function.identity(), (a, b) -> b));
        List<OrderItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(order.getId());
        for (OrderItem item : items) {
            InventoryLineResult r = byItemId.get(item.getId());
            if (r != null && "REVERSED".equalsIgnoreCase(r.status())) {
                item.markReversed(reply.reason());
            } else {
                item.markFailed(r != null && r.errorMessage() != null ? r.errorMessage() : reply.reason());
            }
        }
        itemRepository.saveAll(items);

        stepRepository.findByIdempotencyKey("saga:" + order.getId() + ":confirm")
                .ifPresent(s -> {
                    s.markFailed(reply.reason(), "confirm_failed");
                    stepRepository.save(s);
                });

        String corr = safeCorrelation(envelope.correlationId(), order.getCorrelationId());
        transitionOrderIfAllowed(order, OrderStatus.COMPENSATION_REQUIRED, reply.reason(), SAGA_ACTOR, corr);

        if (order.getPaymentId() != null) {
            dispatchPaymentCompensationRefund(order, saga, order.getPaymentId(), order.getTotalAmount(),
                    order.getCurrency(), reply.expiredDetected(), reply.reason(), corr, envelope.eventId().toString());
        } else {
            String prev = saga.getCurrentState();
            advanceWithOutcome(saga, "COMPENSATION_FAILED", "COMPENSATION", SagaExecutionStatus.FAILED, reply.reason());
            sagaRepository.save(saga);
            sagaHistoryRepository.save(SagaHistory.record(
                    saga.getId(), prev, "FAILED", envelope.eventId(), envelope.eventType(),
                    reply.reason(), SAGA_ACTOR.email(), corr
            ));
        }
    }

    private void dispatchPaymentCompensationRefund(
            Order order,
            SagaInstance saga,
            UUID paymentId,
            java.math.BigDecimal amount,
            String currency,
            boolean expiredDuringConfirm,
            String reason,
            String corr,
            String causationId
    ) {
        String compKey = "saga:" + order.getId() + ":comp-refund";
        if (compensationRepository.findByIdempotencyKey(compKey).isPresent()) {
            return;
        }
        SagaCompensation comp = compensationRepository.save(SagaCompensation.create(
                saga.getId(), "REFUND_PAYMENT", SagaCompensationType.REFUND_PAYMENT,
                "payment-service", compKey, orderProperties.getInventory().getIntentMaxAttempts()
        ));
        UUID cmdId = recordOutbox(
                EventTypes.ORDER_REFUND_PAYMENT_REQUESTED,
                MessagingTopology.RK_PAY_CMD_REFUND,
                "ORDER",
                order.getId().toString(),
                saga.getId(),
                corr,
                causationId,
                new PaymentCommandPayload(
                        saga.getId(), order.getId(), order.getOrderNumber(), paymentId,
                        amount != null ? amount : order.getTotalAmount(),
                        currency != null ? currency : order.getCurrency(),
                        compKey, reason, true, expiredDuringConfirm, SAGA_ACTOR.userId(), SAGA_ACTOR.email()
                )
        );
        String prev = saga.getCurrentState();
        saga.advance("COMPENSATING_PAYMENT", "REFUND_PAYMENT", SagaExecutionStatus.COMPENSATING, reason);
        sagaRepository.save(saga);
        sagaHistoryRepository.save(SagaHistory.record(
                saga.getId(), prev, "COMPENSATING_PAYMENT", cmdId, EventTypes.ORDER_REFUND_PAYMENT_REQUESTED,
                "Triggered compensating payment refund: " + reason + " [compId=" + comp.getId() + "]", SAGA_ACTOR.email(), corr
        ));
    }

    private void onPaymentRefunded(
            Order order,
            SagaInstance saga,
            OrderFlowEventEnvelope<PaymentEventPayload> envelope,
            PaymentEventPayload pay,
            String corr
    ) {
        order.syncPaymentSnapshot(pay.paymentId(), pay.paymentStatus(), pay.capturedAmount(), pay.refundedAmount(), Instant.now());
        if (pay.compensationRefund() || order.getStatus() == OrderStatus.COMPENSATION_REQUIRED) {
            OrderStatus target = (saga.getFailureReason() != null && saga.getFailureReason().toLowerCase().contains("expired"))
                    ? OrderStatus.EXPIRED
                    : OrderStatus.CANCELLED;
            transitionOrderIfAllowed(order, target, "Compensating refund completed (" + pay.paymentNumber() + ")", SAGA_ACTOR, corr);
            compensationRepository.findByIdempotencyKey("saga:" + order.getId() + ":comp-refund")
                    .ifPresent(c -> {
                        c.markSucceeded();
                        compensationRepository.save(c);
                    });
            String prev = saga.getCurrentState();
            advanceWithOutcome(saga, target.name(), "COMPENSATED", SagaExecutionStatus.COMPENSATED, null);
            sagaRepository.save(saga);
            sagaHistoryRepository.save(SagaHistory.record(
                    saga.getId(), prev, "COMPENSATED", envelope.eventId(), envelope.eventType(),
                    "Compensating refund completed (" + pay.paymentNumber() + ")", pay.actorEmail(), corr
            ));
        } else {
            orderRepository.save(order);
        }
    }

    private void onPaymentRefundFailed(
            Order order,
            SagaInstance saga,
            OrderFlowEventEnvelope<PaymentEventPayload> envelope,
            PaymentEventPayload pay,
            String corr
    ) {
        if (!pay.compensationRefund() || saga.getStatus() == SagaExecutionStatus.COMPENSATED
                || saga.getStatus() == SagaExecutionStatus.COMPLETED) {
            return;
        }
        compensationRepository.findByIdempotencyKey("saga:" + order.getId() + ":comp-refund")
                .filter(c -> c.getStatus() == SagaCompensationStatus.DISPATCHED)
                .ifPresent(c -> {
                    c.recordDispatchFailure(pay.failureReason() != null ? pay.failureReason() : "Refund failed");
                    compensationRepository.save(c);
                    if (c.getStatus() == SagaCompensationStatus.FAILED_TERMINAL) {
                        escalateCompensationExhausted(order, saga, c);
                    }
                });
        sagaHistoryRepository.save(SagaHistory.record(
                saga.getId(), saga.getCurrentState(), saga.getCurrentState(),
                envelope.eventId(), envelope.eventType(),
                "Compensation refund failure recorded for retry: " + pay.failureReason(), pay.actorEmail(), corr
        ));
        emitNotification(order, saga.getId(), pay.paymentId(), "SAGA_RECOVERY_ALERT",
                "Compensation refund requires retry for " + order.getOrderNumber(),
                "Compensation refund failed for payment " + pay.paymentNumber() + ": " + pay.failureReason(),
                "CRITICAL", corr, envelope.eventId().toString());
    }

    @Transactional
    public void initiateCancelReleaseSaga(UUID orderId, String reason, ActorContext actor, String correlationId) {
        Order order = orderRepository.findByIdForUpdate(orderId).orElseThrow();
        if (!order.getStatus().isCancellable()) {
            throw new BusinessException(ErrorCode.CONFLICT, "Order cannot be cancelled in current status " + order.getStatus());
        }
        String corr = safeCorrelation(correlationId, order.getCorrelationId());
        SagaInstance saga = ensureSagaForOrder(order, null, corr);
        saga.switchType(SagaType.ORDER_CANCELLATION);

        transitionOrderIfAllowed(order, OrderStatus.CANCELLATION_PENDING, reason, actor, corr);
        List<OrderItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(orderId);
        List<InventoryLineItem> toRelease = items.stream()
                .filter(i -> i.getReservationId() != null && i.getReservationStatus() == OrderItemReservationStatus.RESERVED)
                .map(i -> new InventoryLineItem(
                        i.getId(), i.getProductId(), i.getWarehouseId(), i.getSkuSnapshot(),
                        i.getQuantity(), i.getReservationIdempotencyKey(), i.getReservationId()
                ))
                .toList();

        if (toRelease.isEmpty()) {
            transitionOrderIfAllowed(order, OrderStatus.CANCELLED, reason, actor, corr);
            String prev = saga.getCurrentState();
            advanceWithOutcome(saga, "CANCELLED", "CANCELLED", SagaExecutionStatus.COMPENSATED, reason);
            sagaRepository.save(saga);
            sagaHistoryRepository.save(SagaHistory.record(
                    saga.getId(), prev, "CANCELLED", null, "ORDER_CANCELLED_LOCAL",
                    reason, actor.email(), corr
            ));
            emitNotification(order, saga.getId(), order.getPaymentId(), "ORDER_CANCELLED",
                    "Order " + order.getOrderNumber() + " cancelled",
                    "Order " + order.getOrderNumber() + " cancelled: " + reason,
                    "INFO", corr, null);
            return;
        }

        String compKey = "saga:" + orderId + ":cancel-release";
        if (compensationRepository.findByIdempotencyKey(compKey).isEmpty()) {
            compensationRepository.save(SagaCompensation.create(
                    saga.getId(), "RELEASE_INVENTORY", SagaCompensationType.RELEASE_INVENTORY,
                    "inventory-service", compKey, orderProperties.getInventory().getIntentMaxAttempts()
            ));
            UUID cmdId = recordOutbox(
                    EventTypes.ORDER_RELEASE_INVENTORY_REQUESTED,
                    MessagingTopology.RK_INV_CMD_RELEASE,
                    "ORDER",
                    order.getId().toString(),
                    saga.getId(),
                    corr,
                    null,
                    new InventoryCommandPayload(
                            saga.getId(), order.getId(), order.getOrderNumber(), null,
                            actor.userId(), actor.email(), toRelease, reason
                    )
            );
            String prev = saga.getCurrentState();
            saga.advance("CANCELLATION_PENDING", "RELEASE_INVENTORY", SagaExecutionStatus.COMPENSATING, reason);
            sagaRepository.save(saga);
            sagaHistoryRepository.save(SagaHistory.record(
                    saga.getId(), prev, "CANCELLATION_PENDING", cmdId, EventTypes.ORDER_RELEASE_INVENTORY_REQUESTED,
                    "Dispatched inventory release for order cancellation", actor.email(), corr
            ));
        }
    }

    @Transactional
    public void handleInventoryReservationReleased(OrderFlowEventEnvelope<InventoryReplyPayload> envelope) {
        InventoryReplyPayload reply = envelope.payload();
        Order order = orderRepository.findByIdForUpdate(reply.orderId()).orElse(null);
        SagaInstance saga = sagaRepository.findById(reply.sagaId()).orElse(null);
        if (order == null || saga == null) {
            return;
        }
        List<OrderItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(order.getId());
        for (OrderItem item : items) {
            if (item.getReservationStatus() == OrderItemReservationStatus.RESERVED) {
                item.markReleased();
            }
        }
        itemRepository.saveAll(items);

        compensationRepository.findByIdempotencyKey("saga:" + order.getId() + ":cancel-release")
                .ifPresent(c -> {
                    c.markSucceeded();
                    compensationRepository.save(c);
                });

        String prev = saga.getCurrentState();
        transitionOrderIfAllowed(order, OrderStatus.CANCELLED,
                reply.reason() != null ? reply.reason() : "Inventory reservations released",
                SAGA_ACTOR, envelope.correlationId());
        advanceWithOutcome(saga, "CANCELLED", "CANCELLED", SagaExecutionStatus.COMPENSATED, null);
        sagaRepository.save(saga);
        sagaHistoryRepository.save(SagaHistory.record(
                saga.getId(), prev, "CANCELLED", envelope.eventId(), envelope.eventType(),
                "Order cancelled and inventory released", SAGA_ACTOR.email(), envelope.correlationId()
        ));
        emitNotification(order, saga.getId(), order.getPaymentId(), "ORDER_CANCELLED",
                "Order " + order.getOrderNumber() + " cancelled",
                "Order " + order.getOrderNumber() + " cancelled and stock reservations released.",
                "INFO", envelope.correlationId(), envelope.eventId().toString());
    }

    /**
     * Scheduled multi-instance-safe compensation retry and stuck-Saga escalation sweep.
     */
    @Scheduled(fixedDelayString = "${orderflow.order.reconciliation-interval-ms:30000}")
    public void scheduledCompensationAndStuckSagaSweep() {
        if (!orderProperties.isAsyncSagaEnabled()) {
            return;
        }
        Runnable sweep = () -> {
            if (txTemplate != null) {
                txTemplate.executeWithoutResult(status -> retryDueCompensations());
                txTemplate.executeWithoutResult(status -> detectAndEscalateStuckSagas());
            } else {
                retryDueCompensations();
                detectAndEscalateStuckSagas();
            }
        };
        DistributedJobLock lock = jobLockProvider != null ? jobLockProvider.getIfAvailable() : null;
        if (lock != null) {
            lock.executeWithOptionalLock("order-saga-recovery", Duration.ofSeconds(25), sweep);
        } else {
            sweep.run();
        }
    }

    /**
     * Never silently abandon failed compensations: retries due compensation steps cleanly
     * under deterministic Order -> Saga -> Compensation lock ordering and escalates exhausted
     * compensations to MANUAL_INTERVENTION_REQUIRED with an automated CRITICAL incident.
     */
    @Transactional
    public void retryDueCompensations() {
        if (!orderProperties.isAsyncSagaEnabled()) {
            return;
        }
        for (var candidate : compensationRepository.findDueCompensations(Instant.now())) {
            Order order = orderRepository.findByIdForUpdate(candidate.getOrderId()).orElse(null);
            if (order == null) continue;
            SagaCompensation comp = compensationRepository.findById(candidate.getId()).orElse(null);
            if (comp == null || !comp.isDue(Instant.now())) {
                continue;
            }
            SagaInstance saga = sagaRepository.findById(comp.getSagaId()).orElse(null);
            if (saga == null || saga.getStatus() == SagaExecutionStatus.COMPLETED || saga.getStatus() == SagaExecutionStatus.COMPENSATED) {
                continue;
            }
            if (comp.getAttemptCount() >= comp.getMaxAttempts()) {
                comp.recordDispatchFailure(comp.getLastError() == null ? "Compensation response timed out" : comp.getLastError());
                escalateCompensationExhausted(order, saga, comp);
                continue;
            }
            comp.markRetryDispatched();
            dispatchCompensationCommand(order, saga, comp, "Scheduled compensation retry", SAGA_ACTOR, saga.getCorrelationId());
        }
    }

    @Transactional
    public int detectAndEscalateStuckSagas() {
        if (!orderProperties.isAsyncSagaEnabled()) {
            return 0;
        }
        Instant cutoff = Instant.now().minusSeconds(Math.max(15L, orderProperties.getStuckSagaThresholdSeconds()));
        var staleCandidates = sagaRepository.findStaleSagas(
                List.of(SagaExecutionStatus.STARTED, SagaExecutionStatus.IN_PROGRESS, SagaExecutionStatus.COMPENSATING),
                cutoff
        );
        int escalated = 0;
        for (var candidate : staleCandidates) {
            Order order = orderRepository.findByIdForUpdate(candidate.getOrderId()).orElse(null);
            if (order == null) continue;
            SagaInstance saga = sagaRepository.findById(candidate.getId()).orElse(null);
            if (saga == null || !saga.getUpdatedAt().isBefore(cutoff)) {
                continue;
            }
            if (order.getStatus() == OrderStatus.AWAITING_PAYMENT || order.getStatus() == OrderStatus.PAYMENT_AUTHORIZED
                    || order.getStatus() == OrderStatus.PAYMENT_FAILED || order.getStatus().isTerminal()) {
                continue;
            }
            if (saga.getStatus() != SagaExecutionStatus.STARTED
                    && saga.getStatus() != SagaExecutionStatus.IN_PROGRESS
                    && saga.getStatus() != SagaExecutionStatus.COMPENSATING) {
                continue;
            }
            String prev = saga.getCurrentState();
            String msg = "Saga exceeded stuck threshold (" + orderProperties.getStuckSagaThresholdSeconds() + "s) at state " + prev;
            advanceWithOutcome(saga, "MANUAL_INTERVENTION_REQUIRED", saga.getCurrentStep(), SagaExecutionStatus.MANUAL_INTERVENTION_REQUIRED, msg);
            sagaRepository.save(saga);
            sagaHistoryRepository.save(SagaHistory.record(
                    saga.getId(), prev, "MANUAL_INTERVENTION_REQUIRED",
                    null, "STUCK_SAGA_ESCALATION", msg, SAGA_ACTOR.email(), saga.getCorrelationId()
            ));
            reportSagaIncident(
                    IncidentFailureCategory.STUCK_SAGA,
                    IncidentSeverity.CRITICAL,
                    "STUCK_SAGA:" + saga.getId(),
                    "Stuck Saga " + saga.getOrderNumber() + " requires intervention",
                    msg, saga.getCorrelationId(), saga.getId(), order.getId(), null, 0, msg
            );
            escalated++;
        }
        return escalated;
    }

    @Transactional
    public String manualRetryCompensation(UUID compensationId, String reason, ActorContext actor, String correlationId) {
        UUID orderId = compensationRepository.findOrderId(compensationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Compensation record not found"));
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Order not found"));
        SagaCompensation comp = compensationRepository.findById(compensationId).orElseThrow();
        SagaInstance saga = sagaRepository.findById(comp.getSagaId()).orElseThrow();

        if (comp.getStatus() == SagaCompensationStatus.SUCCEEDED
                || saga.getStatus() == SagaExecutionStatus.COMPLETED
                || saga.getStatus() == SagaExecutionStatus.COMPENSATED) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "Compensation retry rejected: workflow is already terminal (" + saga.getStatus() + " / " + comp.getStatus() + ")");
        }
        if (comp.getStatus() == SagaCompensationStatus.DISPATCHED && !comp.isDue(Instant.now())) {
            throw new BusinessException(ErrorCode.CONFLICT, "Compensation already dispatched and awaiting a response");
        }

        String prev = saga.getCurrentState();
        comp.markManualRetryDispatched(reason);
        compensationRepository.save(comp);
        saga.advance("COMPENSATING_MANUAL_RETRY", comp.getStepName(), SagaExecutionStatus.COMPENSATING, null);
        sagaRepository.save(saga);
        String corr = safeCorrelation(correlationId, saga.getCorrelationId());
        sagaHistoryRepository.save(SagaHistory.record(
                saga.getId(), prev, "COMPENSATING_MANUAL_RETRY",
                null, "MANUAL_COMPENSATION_RETRY",
                "Operator compensation retry: " + reason.trim(), actor.email(), corr
        ));
        dispatchCompensationCommand(order, saga, comp, reason, actor, corr);
        return comp.getStatus().name();
    }

    private void escalateCompensationExhausted(Order order, SagaInstance saga, SagaCompensation comp) {
        String prev = saga.getCurrentState();
        String msg = "Compensation " + comp.getCompensationType() + " exhausted " + comp.getMaxAttempts()
                + " attempts: " + comp.getLastError();
        if (saga.getStatus() != SagaExecutionStatus.COMPLETED && saga.getStatus() != SagaExecutionStatus.COMPENSATED) {
            advanceWithOutcome(saga, "MANUAL_INTERVENTION_REQUIRED", comp.getStepName(), SagaExecutionStatus.MANUAL_INTERVENTION_REQUIRED, msg);
            sagaRepository.save(saga);
            sagaHistoryRepository.save(SagaHistory.record(
                    saga.getId(), prev, "MANUAL_INTERVENTION_REQUIRED",
                    null, "COMPENSATION_EXHAUSTED", msg, SAGA_ACTOR.email(), saga.getCorrelationId()
            ));
        }
        reportSagaIncident(
                IncidentFailureCategory.COMPENSATION_EXHAUSTED,
                IncidentSeverity.CRITICAL,
                "COMP_EXHAUSTED:" + comp.getId(),
                "Compensation exhausted for Order " + order.getOrderNumber(),
                msg, saga.getCorrelationId(), saga.getId(), order.getId(), comp.getId(), comp.getAttemptCount(), msg
        );
    }

    private void dispatchCompensationCommand(
            Order order,
            SagaInstance saga,
            SagaCompensation comp,
            String reason,
            ActorContext actor,
            String corr
    ) {
        String key = comp.getIdempotencyKey() + ":retry:" + comp.getAttemptCount();
        if (comp.getCompensationType() == SagaCompensationType.REFUND_PAYMENT && order.getPaymentId() != null) {
            recordOutbox(
                    EventTypes.ORDER_REFUND_PAYMENT_REQUESTED,
                    MessagingTopology.RK_PAY_CMD_REFUND,
                    "ORDER", order.getId().toString(),
                    saga.getId(), corr, null,
                    new PaymentCommandPayload(
                            saga.getId(), order.getId(), order.getOrderNumber(), order.getPaymentId(),
                            order.getTotalAmount(), order.getCurrency(),
                            key, reason, true, order.getStatus() == OrderStatus.EXPIRED
                                    || (saga.getFailureReason() != null && saga.getFailureReason().toLowerCase(java.util.Locale.ROOT).contains("expired")),
                            actor.userId(), actor.email()
                    )
            );
        } else if (comp.getCompensationType() == SagaCompensationType.RELEASE_INVENTORY) {
            List<InventoryLineItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(order.getId()).stream()
                    .map(i -> new InventoryLineItem(
                            i.getId(), i.getProductId(), i.getWarehouseId(), i.getSkuSnapshot(),
                            i.getQuantity(), i.getReservationIdempotencyKey(), i.getReservationId()))
                    .toList();
            recordOutbox(
                    EventTypes.ORDER_RELEASE_INVENTORY_REQUESTED,
                    MessagingTopology.RK_INV_CMD_RELEASE,
                    "ORDER", order.getId().toString(),
                    saga.getId(), corr, null,
                    new InventoryCommandPayload(
                            saga.getId(), order.getId(), order.getOrderNumber(),
                            comp.getId(), actor.userId(), actor.email(), items, reason
                    )
            );
        } else if (comp.getCompensationType() == SagaCompensationType.REVERSE_INVENTORY_CONFIRMATION) {
            List<InventoryLineItem> items = itemRepository.findByOrderIdOrderByLineNumberAsc(order.getId()).stream()
                    .map(i -> new InventoryLineItem(
                            i.getId(), i.getProductId(), i.getWarehouseId(), i.getSkuSnapshot(),
                            i.getQuantity(), i.getReservationIdempotencyKey(), i.getReservationId()))
                    .toList();
            recordOutbox(
                    EventTypes.ORDER_REVERSE_CONFIRMATION_REQUESTED,
                    MessagingTopology.RK_INV_CMD_REVERSE_CONFIRM,
                    "ORDER", order.getId().toString(),
                    saga.getId(), corr, null,
                    new InventoryCommandPayload(
                            saga.getId(), order.getId(), order.getOrderNumber(),
                            comp.getId(), actor.userId(), actor.email(), items, reason
                    )
            );
        }
    }

    private void reportSagaIncident(
            IncidentFailureCategory category,
            IncidentSeverity severity,
            String dedupKey,
            String title,
            String summary,
            String correlationId,
            UUID sagaId,
            UUID orderId,
            UUID compensationId,
            int retryCount,
            String error
    ) {
        IncidentManagementService service = incidentServiceProvider != null ? incidentServiceProvider.getIfAvailable() : null;
        if (service == null) {
            return;
        }
        try {
            service.reportOrDeduplicate(
                    category, severity, "order-service", dedupKey, title, summary,
                    correlationId, sagaId, orderId, null, null, compensationId, retryCount, error
            );
        } catch (Exception ex) {
            log.warn("Non-fatal incident report failure [dedupKey={}]: {}", dedupKey, ex.getMessage());
        }
    }

    private SagaInstance ensureSagaForOrder(Order order, UUID candidateSagaId, String corr) {
        return sagaRepository.findTopByOrderIdOrderByStartedAtDesc(order.getId())
                .orElseGet(() -> sagaRepository.save(SagaInstance.start(
                        order.getId(), order.getOrderNumber(), SagaType.ORDER_FULFILLMENT,
                        order.getStatus().name(), "ORCHESTRATING", corr
                )));
    }

    private void advanceWithOutcome(SagaInstance saga, String state, String step, SagaExecutionStatus outcome, String reason) {
        SagaExecutionStatus previous = saga.getStatus();
        saga.advance(state, step, outcome, reason);
        Timer timer = outcomeTimers.get(outcome);
        if (timer != null && previous != outcome && saga.getStartedAt() != null) {
            Duration elapsed = Duration.between(saga.getStartedAt(), Instant.now());
            if (!elapsed.isNegative()) {
                CommittedMetrics.record(() -> timer.record(elapsed));
            }
        }
    }

    private void transitionOrderIfAllowed(Order order, OrderStatus target, String reason, ActorContext actor, String corr) {
        OrderStatus from = order.getStatus();
        if (from == target || !from.canTransitionTo(target)) {
            orderRepository.save(order);
            return;
        }
        order.transitionTo(target, reason);
        orderRepository.save(order);
        orderHistoryRepository.save(new OrderStatusHistory(
                order, from, target, reason, actor.userId(), actor.email(), corr
        ));
    }

    private void emitNotification(
            Order order,
            UUID sagaId,
            UUID paymentId,
            String notificationType,
            String subject,
            String message,
            String severity,
            String corr,
            String causationId
    ) {
        String recipientEmail = (order.getCustomer() != null && order.getCustomer().getEmail() != null)
                ? order.getCustomer().getEmail()
                : (order.getCreatedByEmail() != null ? order.getCreatedByEmail() : "ops@orderflow.local");
        recordOutbox(
                EventTypes.NOTIFICATION_ORDER_LIFECYCLE,
                MessagingTopology.RK_NOTIF_ORDER_EVENT,
                "ORDER",
                order.getId().toString(),
                sagaId,
                corr,
                causationId,
                new NotificationEventPayload(
                        sagaId, order.getId(), order.getOrderNumber(), paymentId,
                        notificationType, order.getCreatedByUserId(), recipientEmail,
                        subject, message, severity
                )
        );
    }

    private <T> UUID recordOutbox(
            String eventType,
            String routingKey,
            String aggregateType,
            String aggregateId,
            UUID sagaId,
            String corr,
            String causationId,
            T payload
    ) {
        OutboxEventRecorder recorder = outboxRecorderProvider.getIfAvailable();
        if (recorder == null) {
            return UUID.randomUUID();
        }
        OrderFlowEventEnvelope<T> env = recorder.newEnvelope(eventType, corr, causationId, sagaId, aggregateId, payload);
        recorder.record(MessagingTopology.EXCHANGE_EVENTS, routingKey, aggregateType, env);
        return env.eventId();
    }

    private static String safeCorrelation(String a, String b) {
        if (a != null && !a.isBlank()) return a;
        if (b != null && !b.isBlank()) return b;
        return UUID.randomUUID().toString();
    }
}
