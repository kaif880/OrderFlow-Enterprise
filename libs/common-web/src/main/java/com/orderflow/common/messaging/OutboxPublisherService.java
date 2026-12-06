package com.orderflow.common.messaging;

import com.orderflow.common.contract.events.EventSensitiveDataGuard;
import com.orderflow.common.contract.events.EventTypes;
import com.orderflow.common.contract.events.MessagingTopology;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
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
    private final MessagingFailureCallback failureCallback;
    private final Counter publishFailures;

    public OutboxPublisherService(
            OutboxEventRepository repository,
            EntityManager entityManager,
            TransactionTemplate transactionTemplate,
            RabbitTemplate rabbitTemplate,
            MessagingProperties properties
    ) {
        this(repository, entityManager, transactionTemplate, rabbitTemplate, properties, null);
    }

    public OutboxPublisherService(
            OutboxEventRepository repository,
            EntityManager entityManager,
            TransactionTemplate transactionTemplate,
            RabbitTemplate rabbitTemplate,
            MessagingProperties properties,
            MessagingFailureCallback failureCallback
    ) {
        this(repository, entityManager, transactionTemplate, rabbitTemplate, properties, failureCallback, null);
    }

    OutboxPublisherService(
            OutboxEventRepository repository,
            EntityManager entityManager,
            TransactionTemplate transactionTemplate,
            RabbitTemplate rabbitTemplate,
            MessagingProperties properties,
            MessagingFailureCallback failureCallback,
            MeterRegistry registry
    ) {
        this.repository = repository;
        this.entityManager = entityManager;
        this.transactionTemplate = transactionTemplate;
        this.rabbitTemplate = rabbitTemplate;
        this.properties = properties;
        this.failureCallback = failureCallback;
        this.publishFailures = registry == null ? null : registry.counter("orderflow.outbox.publish.failures");
    }

    @Scheduled(fixedDelayString = "${orderflow.messaging.outbox-poll-interval-ms:1500}")
    public void scheduledPublish() {
        if (!properties.isEnabled() || !properties.isPublisherEnabled()) {
            return;
        }
        publishDueEvents();
    }

    public int publishDueEvents() {
        int publishedCount = 0;
        for (int index = 0; index < properties.getOutboxBatchSize(); index++) {
            OutboxEventEntity item = claimNext();
            if (item == null) {
                break;
            }
            if (item.getStatus() == OutboxStatus.FAILED_TERMINAL) {
                reportFailure(item, item.getLastError());
                continue;
            }
            try {
                publishSingle(item);
            } catch (Exception ex) {
                if (publishFailures != null) {
                    publishFailures.increment();
                }
                log.warn("Outbox publish failed [eventId={}, type={}, routingKey={}]: {}",
                        item.getEventId(), item.getEventType(), item.getRoutingKey(), ex.getClass().getSimpleName());
                String error = ex instanceof IllegalArgumentException ? "Event rejected by sensitive data guard" : ex.getMessage();
                OutboxEventEntity updated = completeClaim(item, error != null ? error : ex.getClass().getSimpleName());
                if (updated != null && (updated.getStatus() == OutboxStatus.FAILED_TERMINAL || updated.getAttemptCount() >= 2)) {
                    reportFailure(updated, updated.getLastError());
                }
                continue;
            }
            if (completeClaim(item, null) != null) {
                publishedCount++;
            }
        }
        return publishedCount;
    }

    @SuppressWarnings("unchecked")
    private OutboxEventEntity claimNext() {
        return transactionTemplate.execute(status -> {
            Instant now = Instant.now();
            List<OutboxEventEntity> entities = entityManager.createNativeQuery("""
                        SELECT * FROM outbox_events
                        WHERE (status IN ('PENDING', 'FAILED_RETRYABLE') AND (next_retry_at IS NULL OR next_retry_at <= :now))
                           OR (status = 'IN_PROGRESS' AND locked_until IS NOT NULL AND locked_until <= :now)
                        ORDER BY created_at, id
                        LIMIT 1
                        FOR UPDATE SKIP LOCKED
                        """, OutboxEventEntity.class)
                        .setParameter("now", now)
                        .getResultList();
            if (entities.isEmpty()) {
                return null;
            }
            OutboxEventEntity event = entities.getFirst();
            if (event.getAttemptCount() >= event.getMaxAttempts()) {
                event.markRetryableFailure("Publish lease expired after the final attempt", properties.getOutboxRetryBackoffSeconds());
            } else {
                event.markInProgress(now.plusSeconds(properties.getOutboxLeaseSeconds()));
            }
            return repository.saveAndFlush(event);
        });
    }

    private void publishSingle(OutboxEventEntity item) throws Exception {
        EventSensitiveDataGuard.assertSafePayload(item.getPayloadJson());
        String eventIdStr = item.getEventId().toString();
        CorrelationData correlationData = new CorrelationData(UUID.randomUUID().toString());
        Message message = MessageBuilder.withBody(item.getPayloadJson().getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .setMessageId(eventIdStr)
                .setCorrelationId(item.getCorrelationId())
                .setHeader(MessagingTopology.HEADER_EVENT_ID, eventIdStr)
                .setHeader(MessagingTopology.HEADER_EVENT_TYPE, item.getEventType())
                .setHeader(MessagingTopology.HEADER_SCHEMA_VERSION, item.getSchemaVersion())
                .setHeader(MessagingTopology.HEADER_CORRELATION_ID, item.getCorrelationId())
                .setHeader(MessagingTopology.HEADER_SAGA_ID, item.getSagaId() != null ? item.getSagaId().toString() : "")
                .setHeader(MessagingTopology.HEADER_RETRY_COUNT, 0)
                .build();

        rabbitTemplate.send(item.getExchangeName(), item.getRoutingKey(), message, correlationData);

        CorrelationData.Confirm confirm = correlationData.getFuture()
                .get(properties.getPublishConfirmTimeoutMs(), TimeUnit.MILLISECONDS);
        if (confirm == null || !confirm.isAck()) {
            String reason = confirm != null ? confirm.getReason() : "No broker confirm received";
            throw new IllegalStateException("RabbitMQ publisher confirm NACK: " + reason);
        }
        if (correlationData.getReturned() != null) {
            throw new IllegalStateException("RabbitMQ returned unroutable message: " + correlationData.getReturned().getReplyText());
        }
    }

    private OutboxEventEntity completeClaim(OutboxEventEntity claim, String error) {
        return transactionTemplate.execute(status -> repository.findByIdForUpdate(claim.getId())
                .filter(row -> row.getStatus() == OutboxStatus.IN_PROGRESS && row.getVersion() == claim.getVersion())
                .map(row -> {
                    if (error == null) {
                        row.markPublished();
                    } else {
                        row.markRetryableFailure(error, properties.getOutboxRetryBackoffSeconds());
                    }
                    return repository.save(row);
                }).orElse(null));
    }

    private void reportFailure(OutboxEventEntity item, String error) {
        if (failureCallback == null || EventTypes.SYSTEM_INCIDENT_REPORTED.equals(item.getEventType())) {
            return;
        }
        boolean terminal = item.getStatus() == OutboxStatus.FAILED_TERMINAL;
        try {
            failureCallback.onFailure(terminal ? "OUTBOX_EXHAUSTED" : "BROKER_OUTAGE", terminal ? "CRITICAL" : "HIGH",
                    properties.getServiceName(), item.getSagaId(), item.getAggregateId(), item.getCorrelationId(),
                    item.getId(), item.getEventId(), item.getAttemptCount(), error);
        } catch (RuntimeException ex) {
            log.warn("Unable to record outbox incident [eventId={}]: {}", item.getEventId(), ex.getClass().getSimpleName());
        }
    }
}
