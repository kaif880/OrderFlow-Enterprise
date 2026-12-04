package com.orderflow.order.service;

import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.common.contract.events.EventSensitiveDataGuard;
import com.orderflow.common.contract.events.EventTypes;
import com.orderflow.common.contract.events.MessagingTopology;
import com.orderflow.common.messaging.InboxEventEntity;
import com.orderflow.common.messaging.InboxEventRepository;
import com.orderflow.common.messaging.InboxStatus;
import com.orderflow.common.messaging.OutboxEventEntity;
import com.orderflow.common.messaging.OutboxEventRepository;
import com.orderflow.common.messaging.OutboxStatus;
import com.orderflow.order.domain.SagaCompensation;
import com.orderflow.order.domain.SagaCompensationStatus;
import com.orderflow.order.domain.SagaExecutionStatus;
import com.orderflow.order.domain.SagaHistory;
import com.orderflow.order.domain.SagaInstance;
import com.orderflow.order.domain.SagaStep;
import com.orderflow.order.dto.EventMonitorDtos.EventMonitorSummaryResponse;
import com.orderflow.order.dto.EventMonitorDtos.InboxEventItem;
import com.orderflow.order.dto.EventMonitorDtos.OutboxEventItem;
import com.orderflow.order.dto.EventMonitorDtos.ReplayActionResponse;
import com.orderflow.order.dto.EventMonitorDtos.SagaCompensationItem;
import com.orderflow.order.dto.EventMonitorDtos.SagaDetailResponse;
import com.orderflow.order.dto.EventMonitorDtos.SagaHistoryItem;
import com.orderflow.order.dto.EventMonitorDtos.SagaStepItem;
import com.orderflow.order.dto.EventMonitorDtos.SagaSummaryItem;
import com.orderflow.order.dto.OrderDtos.ActorContext;
import com.orderflow.order.repository.SagaCompensationRepository;
import com.orderflow.order.repository.SagaHistoryRepository;
import com.orderflow.order.repository.SagaInstanceRepository;
import com.orderflow.order.repository.SagaStepRepository;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
public class EventMonitorService {

    private final SagaInstanceRepository sagaRepository;
    private final SagaStepRepository stepRepository;
    private final SagaHistoryRepository historyRepository;
    private final SagaCompensationRepository compensationRepository;
    private final OutboxEventRepository outboxRepository;
    private final InboxEventRepository inboxRepository;
    private final ObjectProvider<RabbitTemplate> rabbitTemplateProvider;
    private final long publishConfirmTimeoutMs;

    public EventMonitorService(
            SagaInstanceRepository sagaRepository,
            SagaStepRepository stepRepository,
            SagaHistoryRepository historyRepository,
            SagaCompensationRepository compensationRepository,
            OutboxEventRepository outboxRepository,
            InboxEventRepository inboxRepository,
            ObjectProvider<RabbitTemplate> rabbitTemplateProvider,
            @Value("${orderflow.messaging.publish-confirm-timeout-ms:5000}") long publishConfirmTimeoutMs
    ) {
        this.sagaRepository = sagaRepository;
        this.stepRepository = stepRepository;
        this.historyRepository = historyRepository;
        this.compensationRepository = compensationRepository;
        this.outboxRepository = outboxRepository;
        this.inboxRepository = inboxRepository;
        this.rabbitTemplateProvider = rabbitTemplateProvider;
        this.publishConfirmTimeoutMs = publishConfirmTimeoutMs;
    }

    @Transactional(readOnly = true)
    public EventMonitorSummaryResponse getSummary() {
        return new EventMonitorSummaryResponse(
                sagaRepository.count(),
                sagaRepository.countByStatusIn(List.of(SagaExecutionStatus.STARTED, SagaExecutionStatus.IN_PROGRESS)),
                sagaRepository.countByStatus(SagaExecutionStatus.COMPLETED),
                sagaRepository.countByStatus(SagaExecutionStatus.COMPENSATING),
                sagaRepository.countByStatus(SagaExecutionStatus.COMPENSATED),
                sagaRepository.countByStatus(SagaExecutionStatus.FAILED),
                outboxRepository.countByStatusIn(List.of(OutboxStatus.PENDING, OutboxStatus.IN_PROGRESS)),
                outboxRepository.countByStatusIn(List.of(OutboxStatus.FAILED_RETRYABLE, OutboxStatus.FAILED_TERMINAL)),
                inboxRepository.countByStatus(InboxStatus.DEAD_LETTERED),
                compensationRepository.countByStatusIn(List.of(
                        SagaCompensationStatus.PENDING,
                        SagaCompensationStatus.DISPATCHED,
                        SagaCompensationStatus.FAILED_RETRYABLE
                ))
        );
    }

    @Transactional(readOnly = true)
    public PageResponse<SagaSummaryItem> listSagas(SagaExecutionStatus status, int page, int size) {
        PageRequest pageable = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
        Page<SagaInstance> res = status != null
                ? sagaRepository.findByStatusOrderByStartedAtDesc(status, pageable)
                : sagaRepository.findAllByOrderByStartedAtDesc(pageable);
        return toPage(res.map(EventMonitorService::toSagaSummary));
    }

    @Transactional(readOnly = true)
    public SagaDetailResponse getSagaDetail(UUID sagaId) {
        SagaInstance saga = sagaRepository.findById(sagaId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Saga instance not found"));
        List<SagaStepItem> steps = stepRepository.findBySagaIdOrderByStepOrderAsc(sagaId).stream()
                .map(EventMonitorService::toStepItem).toList();
        List<SagaHistoryItem> history = historyRepository.findBySagaIdOrderByOccurredAtAsc(sagaId).stream()
                .map(EventMonitorService::toHistoryItem).toList();
        List<SagaCompensationItem> compensations = compensationRepository.findBySagaIdOrderByCreatedAtAsc(sagaId).stream()
                .map(EventMonitorService::toCompensationItem).toList();
        List<OutboxEventItem> outbox = outboxRepository.findBySagaIdOrderByCreatedAtAsc(sagaId).stream()
                .map(EventMonitorService::toOutboxItem).toList();
        List<InboxEventItem> inbox = inboxRepository.findBySagaIdOrderByReceivedAtAsc(sagaId).stream()
                .map(EventMonitorService::toInboxItem).toList();
        return new SagaDetailResponse(toSagaSummary(saga), steps, history, compensations, outbox, inbox);
    }

    @Transactional(readOnly = true)
    public PageResponse<OutboxEventItem> listOutbox(OutboxStatus status, boolean pendingOrFailedOnly, int page, int size) {
        PageRequest pageable = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
        Page<OutboxEventEntity> res;
        if (status != null) {
            res = outboxRepository.findByStatusOrderByCreatedAtDesc(status, pageable);
        } else if (pendingOrFailedOnly) {
            res = outboxRepository.findByStatusInOrderByCreatedAtDesc(
                    List.of(OutboxStatus.PENDING, OutboxStatus.IN_PROGRESS, OutboxStatus.FAILED_RETRYABLE, OutboxStatus.FAILED_TERMINAL),
                    pageable
            );
        } else {
            res = outboxRepository.findAll(PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
                    org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "createdAt")));
        }
        return toPage(res.map(EventMonitorService::toOutboxItem));
    }

    @Transactional(readOnly = true)
    public PageResponse<InboxEventItem> listDeadLetterAndFailedInbox(int page, int size) {
        PageRequest pageable = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
        Page<InboxEventEntity> res = inboxRepository.findByStatusInOrderByReceivedAtDesc(
                List.of(InboxStatus.DEAD_LETTERED, InboxStatus.FAILED_RETRYABLE),
                pageable
        );
        return toPage(res.map(EventMonitorService::toInboxItem));
    }

    private static <T> PageResponse<T> toPage(Page<T> p) {
        return PageResponse.of(p.getContent(), p.getNumber(), p.getSize(), p.getTotalElements(), p.getTotalPages(), p.isFirst(), p.isLast());
    }

    @Transactional
    public ReplayActionResponse replayOutboxEvent(UUID outboxId, String reason, ActorContext actor) {
        OutboxEventEntity entity = outboxRepository.findByIdForUpdate(outboxId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Outbox event not found"));
        if (entity.getStatus() == OutboxStatus.PUBLISHED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Unrestricted replay blocked: outbox event is already PUBLISHED");
        }
        if (entity.getStatus() == OutboxStatus.IN_PROGRESS && entity.getLockedUntil() != null
                && entity.getLockedUntil().isAfter(Instant.now())) {
            throw new BusinessException(ErrorCode.CONFLICT, "Outbox event is still leased by a publisher");
        }
        assertSagaAllowsReplay(entity.getSagaId());

        entity.resetForManualReplay(actor.email());
        outboxRepository.save(entity);

        if (entity.getSagaId() != null && sagaRepository.existsById(entity.getSagaId())) {
            historyRepository.save(SagaHistory.record(
                    entity.getSagaId(), "MANUAL_REPLAY", "OUTBOX_REQUEUED",
                    entity.getEventId(), entity.getEventType(),
                    "Manual outbox replay: " + reason.trim(), actor.email(), entity.getCorrelationId()
            ));
        }
        return new ReplayActionResponse(entity.getId(), entity.getEventId(), entity.getStatus().name(),
                "Outbox event scheduled for reliable re-delivery", Instant.now());
    }

    @Transactional
    public ReplayActionResponse replayDeadLetterInboxEvent(UUID inboxId, String reason, ActorContext actor) {
        InboxEventEntity entity = inboxRepository.findByIdForUpdate(inboxId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Inbox / DLQ event not found"));
        if (entity.getStatus() != InboxStatus.DEAD_LETTERED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Inbox event is not dead-lettered");
        }
        assertSagaAllowsReplay(entity.getSagaId());

        RabbitTemplate rabbitTemplate = rabbitTemplateProvider.getIfAvailable();
        if (rabbitTemplate == null) {
            throw new BusinessException(ErrorCode.CONFLICT, "RabbitMQ messaging is disabled in this profile");
        }

        entity.resetForManualReplay(actor.email());
        inboxRepository.save(entity);

        String routingKey = resolveOrderSagaRoutingKey(entity.getEventType());
        Message message = MessageBuilder.withBody(entity.getPayloadJson().getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .setMessageId(entity.getEventId().toString())
                .setCorrelationId(entity.getCorrelationId())
                .setHeader(MessagingTopology.HEADER_EVENT_ID, entity.getEventId().toString())
                .setHeader(MessagingTopology.HEADER_EVENT_TYPE, entity.getEventType())
                .setHeader(MessagingTopology.HEADER_CORRELATION_ID, entity.getCorrelationId())
                .setHeader(MessagingTopology.HEADER_SAGA_ID, entity.getSagaId() != null ? entity.getSagaId().toString() : "")
                .setHeader(MessagingTopology.HEADER_RETRY_COUNT, 0)
                .build();
        confirmReplay(rabbitTemplate, entity, routingKey, message);

        if (entity.getSagaId() != null && sagaRepository.existsById(entity.getSagaId())) {
            historyRepository.save(SagaHistory.record(
                    entity.getSagaId(), "DLQ_REPLAY", "INBOX_REPLAYED",
                    entity.getEventId(), entity.getEventType(),
                    "Authorized DLQ replay: " + reason.trim(), actor.email(), entity.getCorrelationId()
            ));
        }
        return new ReplayActionResponse(entity.getId(), entity.getEventId(), entity.getStatus().name(),
                "DLQ event safely re-dispatched for idempotent consumption", Instant.now());
    }

    private void assertSagaAllowsReplay(UUID sagaId) {
        if (sagaId == null) return;
        sagaRepository.findById(sagaId).ifPresent(saga -> {
            if (saga.getStatus() == SagaExecutionStatus.COMPLETED || saga.getStatus() == SagaExecutionStatus.COMPENSATED) {
                throw new BusinessException(ErrorCode.CONFLICT,
                        "Replay rejected: Saga " + saga.getOrderNumber() + " is already terminal (" + saga.getStatus() + ")");
            }
        });
    }

    private static String resolveOrderSagaRoutingKey(String eventType) {
        if (EventTypes.SYSTEM_INCIDENT_REPORTED.equals(eventType)) {
            return MessagingTopology.RK_INCIDENT_REPORTED;
        }
        if (eventType != null && eventType.startsWith("inventory.")) {
            return "inventory.reply.replayed";
        }
        return "payment.event.replayed";
    }

    private void confirmReplay(RabbitTemplate rabbitTemplate, InboxEventEntity entity, String routingKey, Message message) {
        try {
            EventSensitiveDataGuard.assertSafePayload(entity.getPayloadJson());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.CONFLICT, "Inbox event failed sensitive data validation");
        }
        CorrelationData confirmation = new CorrelationData(UUID.randomUUID().toString());
        try {
            rabbitTemplate.send(MessagingTopology.EXCHANGE_EVENTS, routingKey, message, confirmation);
            if (confirmation.getFuture().get(publishConfirmTimeoutMs, TimeUnit.MILLISECONDS).isAck()
                    && confirmation.getReturned() == null) {
                return;
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException | org.springframework.amqp.AmqpException ex) {
            // The inbox transaction rolls back, keeping the source replayable.
        }
        throw new BusinessException(ErrorCode.DOWNSTREAM_UNAVAILABLE, "RabbitMQ could not confirm DLQ replay");
    }

    private static SagaSummaryItem toSagaSummary(SagaInstance s) {
        return new SagaSummaryItem(s.getId(), s.getOrderId(), s.getOrderNumber(), s.getSagaType(),
                s.getCurrentState(), s.getStatus(), s.getCurrentStep(), s.getFailureReason(),
                s.getCorrelationId(), s.getStartedAt(), s.getCompletedAt(), s.getUpdatedAt());
    }

    private static SagaStepItem toStepItem(SagaStep s) {
        return new SagaStepItem(s.getId(), s.getStepName(), s.getStepOrder(), s.getCommandEventId(),
                s.getIdempotencyKey(), s.getStatus(), s.getErrorMessage(), s.getAttemptCount(),
                s.getStartedAt(), s.getCompletedAt());
    }

    private static SagaHistoryItem toHistoryItem(SagaHistory h) {
        return new SagaHistoryItem(h.getId(), h.getFromState(), h.getToState(), h.getEventId(),
                h.getEventType(), h.getReason(), h.getActorEmail(), h.getCorrelationId(), h.getOccurredAt());
    }

    private static SagaCompensationItem toCompensationItem(SagaCompensation c) {
        return new SagaCompensationItem(c.getId(), c.getStepName(), c.getCompensationType(),
                c.getTargetService(), c.getIdempotencyKey(), c.getStatus(), c.getAttemptCount(),
                c.getMaxAttempts(), c.getNextRetryAt(), c.getLastError(), c.getCreatedAt(), c.getCompletedAt());
    }

    private static OutboxEventItem toOutboxItem(OutboxEventEntity o) {
        return new OutboxEventItem(o.getId(), o.getEventId(), o.getEventType(), o.getSchemaVersion(),
                o.getExchangeName(), o.getRoutingKey(), o.getSagaId(), o.getAggregateId(), o.getCorrelationId(),
                o.getStatus(), o.getAttemptCount(), o.getMaxAttempts(), o.getNextRetryAt(),
                o.getLastError(), o.getCreatedAt(), o.getPublishedAt());
    }

    private static InboxEventItem toInboxItem(InboxEventEntity i) {
        return new InboxEventItem(i.getId(), i.getEventId(), i.getEventType(), i.getConsumerName(),
                i.getSagaId(), i.getAggregateId(), i.getCorrelationId(), i.getStatus(),
                i.getAttemptCount(), i.getMaxAttempts(), i.getLastError(), i.getReceivedAt(), i.getProcessedAt());
    }
}
