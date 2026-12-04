package com.orderflow.inventory.messaging;

import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.events.EventTypes;
import com.orderflow.common.contract.events.MessagingTopology;
import com.orderflow.common.contract.events.OrderFlowEventEnvelope;
import com.orderflow.common.contract.events.SagaEventPayloads.InventoryCommandPayload;
import com.orderflow.common.contract.events.SagaEventPayloads.InventoryLineItem;
import com.orderflow.common.contract.events.SagaEventPayloads.InventoryLineResult;
import com.orderflow.common.contract.events.SagaEventPayloads.InventoryReplyPayload;
import com.orderflow.common.messaging.InboxMessageProcessor;
import com.orderflow.common.messaging.OutboxEventRecorder;
import com.orderflow.inventory.domain.ReservationStatus;
import com.orderflow.inventory.dto.InventoryDtos.ActorContext;
import com.orderflow.inventory.dto.InventoryDtos.ReservationResponse;
import com.orderflow.inventory.dto.InventoryDtos.ReserveStockRequest;
import com.orderflow.inventory.port.InventoryReservationPort;
import com.rabbitmq.client.Channel;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

@Component
@ConditionalOnProperty(name = "orderflow.messaging.enabled", havingValue = "true")
public class InventoryCommandListener {

    private static final String CONSUMER_NAME = "inventory-command-consumer";

    private final InboxMessageProcessor inboxProcessor;
    private final InventoryReservationPort reservationPort;
    private final OutboxEventRecorder outboxRecorder;
    private final TransactionTemplate requiresNewTx;

    public InventoryCommandListener(
            InboxMessageProcessor inboxProcessor,
            InventoryReservationPort reservationPort,
            OutboxEventRecorder outboxRecorder,
            PlatformTransactionManager transactionManager
    ) {
        this.inboxProcessor = inboxProcessor;
        this.reservationPort = reservationPort;
        this.outboxRecorder = outboxRecorder;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    private <T> T inNewTx(Supplier<T> work) {
        return requiresNewTx.execute(status -> work.get());
    }

    @RabbitListener(queues = MessagingTopology.QUEUE_INVENTORY_COMMAND, containerFactory = "rabbitListenerContainerFactory")
    public void onCommand(Message message, Channel channel) throws IOException {
        inboxProcessor.process(message, channel, CONSUMER_NAME, InventoryCommandPayload.class, envelope -> {
            switch (envelope.eventType()) {
                case EventTypes.ORDER_RESERVE_INVENTORY_REQUESTED -> handleReserve(envelope);
                case EventTypes.ORDER_CONFIRM_INVENTORY_REQUESTED -> handleConfirm(envelope);
                case EventTypes.ORDER_RELEASE_INVENTORY_REQUESTED -> handleRelease(envelope);
                case EventTypes.ORDER_REVERSE_CONFIRMATION_REQUESTED -> handleReverseConfirmation(envelope);
                default -> {
                    // Ignore unknown command types safely
                }
            }
        });
    }

    private void handleReserve(OrderFlowEventEnvelope<InventoryCommandPayload> envelope) {
        InventoryCommandPayload cmd = envelope.payload();
        ActorContext actor = actor(cmd);
        List<InventoryLineResult> results = new ArrayList<>();
        List<UUID> succeededIds = new ArrayList<>();

        for (InventoryLineItem item : cmd.items()) {
            try {
                ReservationResponse res = inNewTx(() -> reservationPort.reserve(
                        new ReserveStockRequest(item.productId(), item.warehouseId(), item.quantity(),
                                item.idempotencyKey(), cmd.orderNumber(), null),
                        actor
                ));
                succeededIds.add(res.id());
                results.add(new InventoryLineResult(
                        item.orderItemId(), res.id(), item.idempotencyKey(),
                        res.status().name(), res.expiresAt(), null
                ));
            } catch (BusinessException ex) {
                // Rollback any already reserved lines in this order batch
                for (UUID rid : succeededIds) {
                    releaseIdempotently(rid, "Saga rollback on partial reserve failure", actor);
                }
                List<InventoryLineResult> rollbackResults = new ArrayList<>();
                for (InventoryLineResult ok : results) {
                    rollbackResults.add(new InventoryLineResult(
                            ok.orderItemId(), ok.reservationId(), ok.idempotencyKey(),
                            "RELEASED", ok.expiresAt(), null
                    ));
                }
                rollbackResults.add(new InventoryLineResult(
                        item.orderItemId(), null, item.idempotencyKey(),
                        "FAILED", null, ex.getMessage()
                ));
                recordReply(
                        EventTypes.INVENTORY_RESERVATION_REJECTED,
                        MessagingTopology.RK_INV_REPLY_REJECTED,
                        envelope,
                        new InventoryReplyPayload(
                                cmd.sagaId(), cmd.orderId(), cmd.orderNumber(), cmd.stepId(),
                                "REJECTED", false, ex.getMessage(), rollbackResults
                        )
                );
                return;
            }
        }

        recordReply(
                EventTypes.INVENTORY_RESERVATION_COMPLETED,
                MessagingTopology.RK_INV_REPLY_RESERVED,
                envelope,
                new InventoryReplyPayload(
                        cmd.sagaId(), cmd.orderId(), cmd.orderNumber(), cmd.stepId(),
                        "RESERVED", false, null, results
                )
        );
    }

    private void handleConfirm(OrderFlowEventEnvelope<InventoryCommandPayload> envelope) {
        InventoryCommandPayload cmd = envelope.payload();
        ActorContext actor = actor(cmd);
        List<InventoryLineResult> results = new ArrayList<>();
        List<UUID> confirmedIds = new ArrayList<>();

        for (InventoryLineItem item : cmd.items()) {
            UUID resId = item.reservationId();
            if (resId == null) {
                resId = reservationPort.getReservationByIdempotencyKey(item.idempotencyKey()).id();
            }
            try {
                final UUID targetResId = resId;
                ReservationResponse confirmed = confirmIdempotently(targetResId, cmd.reason(), actor);
                confirmedIds.add(confirmed.id());
                results.add(new InventoryLineResult(
                        item.orderItemId(), confirmed.id(), item.idempotencyKey(),
                        confirmed.status().name(), confirmed.expiresAt(), null
                ));
            } catch (BusinessException ex) {
                boolean expired = ex.getMessage() != null && ex.getMessage().toLowerCase().contains("expired");
                for (UUID cid : confirmedIds) {
                    reverseConfirmationIdempotently(cid, "Saga reversal on partial confirmation failure", actor);
                }
                List<InventoryLineResult> failedResults = new ArrayList<>();
                for (InventoryLineResult ok : results) {
                    failedResults.add(new InventoryLineResult(
                            ok.orderItemId(), ok.reservationId(), ok.idempotencyKey(),
                            "REVERSED", ok.expiresAt(), null
                    ));
                }
                failedResults.add(new InventoryLineResult(
                        item.orderItemId(), resId, item.idempotencyKey(),
                        "FAILED", null, ex.getMessage()
                ));
                recordReply(
                        EventTypes.INVENTORY_CONFIRMATION_FAILED,
                        MessagingTopology.RK_INV_REPLY_CONFIRM_FAILED,
                        envelope,
                        new InventoryReplyPayload(
                                cmd.sagaId(), cmd.orderId(), cmd.orderNumber(), cmd.stepId(),
                                "CONFIRMATION_FAILED", expired, ex.getMessage(), failedResults
                        )
                );
                return;
            }
        }

        recordReply(
                EventTypes.INVENTORY_CONFIRMATION_COMPLETED,
                MessagingTopology.RK_INV_REPLY_CONFIRMED,
                envelope,
                new InventoryReplyPayload(
                        cmd.sagaId(), cmd.orderId(), cmd.orderNumber(), cmd.stepId(),
                        "CONFIRMED", false, null, results
                )
        );
    }

    private void handleRelease(OrderFlowEventEnvelope<InventoryCommandPayload> envelope) {
        InventoryCommandPayload cmd = envelope.payload();
        ActorContext actor = actor(cmd);
        List<InventoryLineResult> results = new ArrayList<>();
        for (InventoryLineItem item : cmd.items()) {
            UUID resId = item.reservationId();
            if (resId == null) {
                resId = reservationPort.getReservationByIdempotencyKey(item.idempotencyKey()).id();
            }
            ReservationResponse rel = releaseIdempotently(resId, cmd.reason(), actor);
            results.add(new InventoryLineResult(
                    item.orderItemId(), rel.id(), item.idempotencyKey(),
                    rel.status().name(), rel.expiresAt(), null
            ));
        }
        recordReply(
                EventTypes.INVENTORY_RESERVATION_RELEASED,
                MessagingTopology.RK_INV_REPLY_RELEASED,
                envelope,
                new InventoryReplyPayload(
                        cmd.sagaId(), cmd.orderId(), cmd.orderNumber(), cmd.stepId(),
                        "RELEASED", false, cmd.reason(), results
                )
        );
    }

    private void handleReverseConfirmation(OrderFlowEventEnvelope<InventoryCommandPayload> envelope) {
        InventoryCommandPayload cmd = envelope.payload();
        ActorContext actor = actor(cmd);
        List<InventoryLineResult> results = new ArrayList<>();
        for (InventoryLineItem item : cmd.items()) {
            UUID resId = item.reservationId();
            if (resId == null) {
                resId = reservationPort.getReservationByIdempotencyKey(item.idempotencyKey()).id();
            }
            final UUID targetResId = resId;
            ReservationResponse rev = reverseConfirmationIdempotently(targetResId, cmd.reason(), actor);
            results.add(new InventoryLineResult(
                    item.orderItemId(), rev.id(), item.idempotencyKey(),
                    rev.status().name(), rev.expiresAt(), null
            ));
        }
        recordReply(
                EventTypes.INVENTORY_CONFIRMATION_REVERSED,
                MessagingTopology.RK_INV_REPLY_REVERSED,
                envelope,
                new InventoryReplyPayload(
                        cmd.sagaId(), cmd.orderId(), cmd.orderNumber(), cmd.stepId(),
                        "REVERSED", false, cmd.reason(), results
                )
        );
    }

    private ReservationResponse confirmIdempotently(UUID reservationId, String reason, ActorContext actor) {
        try {
            return inNewTx(() -> reservationPort.confirm(reservationId, reason, actor));
        } catch (BusinessException ex) {
            if (ex.getErrorCode() == ErrorCode.CONFLICT) {
                ReservationResponse existing = reservationPort.getReservation(reservationId);
                if (existing.status() == ReservationStatus.CONFIRMED) {
                    return existing;
                }
            }
            throw ex;
        }
    }

    private ReservationResponse releaseIdempotently(UUID reservationId, String reason, ActorContext actor) {
        try {
            return inNewTx(() -> reservationPort.release(reservationId, reason, actor));
        } catch (BusinessException ex) {
            if (ex.getErrorCode() == ErrorCode.CONFLICT) {
                ReservationResponse existing = reservationPort.getReservation(reservationId);
                if (existing.status() == ReservationStatus.RELEASED || existing.status() == ReservationStatus.EXPIRED) {
                    return existing;
                }
            }
            throw ex;
        }
    }

    private ReservationResponse reverseConfirmationIdempotently(UUID reservationId, String reason, ActorContext actor) {
        try {
            return inNewTx(() -> reservationPort.reverseConfirmation(reservationId, reason, actor));
        } catch (BusinessException ex) {
            if (ex.getErrorCode() == ErrorCode.CONFLICT) {
                ReservationResponse existing = reservationPort.getReservation(reservationId);
                if (existing.status() == ReservationStatus.REVERSED || existing.status() == ReservationStatus.RELEASED) {
                    return existing;
                }
            }
            throw ex;
        }
    }

    private void recordReply(
            String eventType,
            String routingKey,
            OrderFlowEventEnvelope<InventoryCommandPayload> commandEnvelope,
            InventoryReplyPayload payload
    ) {
        OrderFlowEventEnvelope<InventoryReplyPayload> reply = outboxRecorder.newEnvelope(
                eventType,
                commandEnvelope.correlationId(),
                commandEnvelope.eventId().toString(),
                commandEnvelope.sagaId(),
                payload.orderId().toString(),
                payload
        );
        outboxRecorder.record(MessagingTopology.EXCHANGE_EVENTS, routingKey, "INVENTORY", reply);
    }

    private static ActorContext actor(InventoryCommandPayload cmd) {
        return new ActorContext(
                cmd.actorUserId() != null ? cmd.actorUserId() : "ORDER_SAGA",
                cmd.actorEmail() != null ? cmd.actorEmail() : "order-saga@orderflow.local"
        );
    }
}
