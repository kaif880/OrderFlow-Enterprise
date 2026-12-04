package com.orderflow.common.messaging;

import com.orderflow.common.contract.events.EventSensitiveDataGuard;
import com.orderflow.common.contract.events.MessagingTopology;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Reliable multi-instance-safe outbox publisher with RabbitMQ publisher confirmations,
 * unroutable return tracking, exponential retry backoff, and crash-safe lease expiry.
 * Never holds database locks while awaiting broker network acknowledgements.
 */
public class OutboxPublisherService {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisherService.class);

    private final OutboxEventRepository repository;
    private final EntityManager entityManager;
    private final TransactionTemplate transactionTemplate;
    private final RabbitTemplate rabbitTemplate;
    private final MessagingProperties properties;
    private final Map<String, String> unroutableReturns = new ConcurrentHashMap<>();

    public OutboxPublisherService(
            OutboxEventRepository repository,
            EntityManager entityManager,
            TransactionTemplate transactionTemplate,
            RabbitTemplate rabbitTemplate,
            MessagingProperties properties
    ) {
        this.repository = repository;
        this.entityManager = entityManager;
        this.transactionTemplate = transactionTemplate;
        this.rabbitTemplate = rabbitTemplate;
        this.properties = properties;
        this.rabbitTemplate.setReturnsCallback(returned -> {
            String eventId = returned.getMessage().getMessageProperties().getHeader(MessagingTopology.HEADER_EVENT_ID);
            if (eventId != null) {
                unroutableReturns.put(eventId, returned.getReplyCode() + " " + returned.getReplyText());
            }
        });
    }

    @Scheduled(fixedDelayString = "${orderflow.messaging.outbox-poll-interval-ms:1500}")
    public void scheduledPublish() {
        if (!properties.isEnabled() || !properties.isPublisherEnabled()) {
            return;
        }
        publishDueEvents();
    }

    public int publishDueEvents() {
        List<ClaimedOutboxEvent> claimed = claimBatch();
        int publishedCount = 0;
        for (ClaimedOutboxEvent item : claimed) {
            try {
                publishSingle(item);
                markPublished(item.id());
                publishedCount++;
            } catch (Exception ex) {
                log.warn("Outbox publish failed [eventId={}, type={}, routingKey={}]: {}",
                        item.eventId(), item.eventType(), item.routingKey(), ex.getMessage());
                markFailed(item.id(), ex.getMessage());
            }
        }
        return publishedCount;
    }

    @SuppressWarnings("unchecked")
    private List<ClaimedOutboxEvent> claimBatch() {
        return transactionTemplate.execute(status -> {
            Instant now = Instant.now();
            Instant lockExpiry = now.plusSeconds(properties.getOutboxLeaseSeconds());
            List<OutboxEventEntity> entities;
            try {
                entities = entityManager.createNativeQuery("""
                        SELECT * FROM outbox_events
                        WHERE (status IN ('PENDING', 'FAILED_RETRYABLE') AND (next_retry_at IS NULL OR next_retry_at <= :now))
                           OR (status = 'IN_PROGRESS' AND locked_until IS NOT NULL AND locked_until <= :now)
                        ORDER BY created_at ASC
                        FOR UPDATE SKIP LOCKED
                        LIMIT :batchSize
                        """, OutboxEventEntity.class)
                        .setParameter("now", now)
                        .setParameter("batchSize", properties.getOutboxBatchSize())
                        .getResultList();
            } catch (Exception fallback) {
                entities = repository.findDueEvents(now, PageRequest.of(0, properties.getOutboxBatchSize()));
            }
            for (OutboxEventEntity e : entities) {
                e.markInProgress(lockExpiry);
            }
            repository.saveAll(entities);
            return entities.stream()
                    .map(e -> new ClaimedOutboxEvent(
                            e.getId(), e.getEventId(), e.getEventType(), e.getSchemaVersion(),
                            e.getExchangeName(), e.getRoutingKey(), e.getSagaId(),
                            e.getCorrelationId(), e.getPayloadJson()
                    ))
                    .toList();
        });
    }

    private void publishSingle(ClaimedOutboxEvent item) throws Exception {
        EventSensitiveDataGuard.assertSafePayload(item.payloadJson());
        String eventIdStr = item.eventId().toString();
        unroutableReturns.remove(eventIdStr);

        CorrelationData correlationData = new CorrelationData(eventIdStr);
        Message message = MessageBuilder.withBody(item.payloadJson().getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .setMessageId(eventIdStr)
                .setCorrelationId(item.correlationId())
                .setHeader(MessagingTopology.HEADER_EVENT_ID, eventIdStr)
                .setHeader(MessagingTopology.HEADER_EVENT_TYPE, item.eventType())
                .setHeader(MessagingTopology.HEADER_SCHEMA_VERSION, item.schemaVersion())
                .setHeader(MessagingTopology.HEADER_CORRELATION_ID, item.correlationId())
                .setHeader(MessagingTopology.HEADER_SAGA_ID, item.sagaId() != null ? item.sagaId().toString() : "")
                .setHeader(MessagingTopology.HEADER_RETRY_COUNT, 0)
                .build();

        rabbitTemplate.send(item.exchangeName(), item.routingKey(), message, correlationData);

        CorrelationData.Confirm confirm = correlationData.getFuture()
                .get(properties.getPublishConfirmTimeoutMs(), TimeUnit.MILLISECONDS);
        if (confirm == null || !confirm.isAck()) {
            String reason = confirm != null ? confirm.getReason() : "No broker confirm received";
            throw new IllegalStateException("RabbitMQ publisher confirm NACK: " + reason);
        }
        String returnedError = unroutableReturns.remove(eventIdStr);
        if (returnedError != null) {
            throw new IllegalStateException("RabbitMQ returned unroutable message: " + returnedError);
        }
    }

    private void markPublished(UUID id) {
        transactionTemplate.executeWithoutResult(status ->
                repository.findById(id).ifPresent(e -> {
                    e.markPublished();
                    repository.save(e);
                })
        );
    }

    private void markFailed(UUID id, String error) {
        transactionTemplate.executeWithoutResult(status ->
                repository.findById(id).ifPresent(e -> {
                    e.markRetryableFailure(error, properties.getOutboxRetryBackoffSeconds());
                    repository.save(e);
                })
        );
    }

    private record ClaimedOutboxEvent(
            UUID id,
            UUID eventId,
            String eventType,
            int schemaVersion,
            String exchangeName,
            String routingKey,
            UUID sagaId,
            String correlationId,
            String payloadJson
    ) {
    }
}
