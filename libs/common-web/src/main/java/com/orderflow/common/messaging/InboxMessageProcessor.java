package com.orderflow.common.messaging;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.events.EventSensitiveDataGuard;
import com.orderflow.common.contract.events.EventTypes;
import com.orderflow.common.contract.events.MessagingTopology;
import com.orderflow.common.contract.events.OrderFlowEventEnvelope;
import com.rabbitmq.client.Channel;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.core.Message;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Transactional idempotent inbox processor with manual RabbitMQ acknowledgements,
 * durable retry counts, and Dead Letter Queue routing.
 */
public class InboxMessageProcessor {

    private static final Logger log = LoggerFactory.getLogger(InboxMessageProcessor.class);

    private final InboxEventRepository inboxRepository;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final MessagingProperties properties;
    private final MessagingFailureCallback failureCallback;
    private final Counter retryDeliveries;
    private final Counter deadLetterDeliveries;

    public InboxMessageProcessor(
            InboxEventRepository inboxRepository,
            TransactionTemplate transactionTemplate,
            ObjectMapper objectMapper,
            MessagingProperties properties,
            MessagingFailureCallback failureCallback
    ) {
        this(inboxRepository, transactionTemplate, objectMapper, properties, failureCallback, null);
    }

    InboxMessageProcessor(
            InboxEventRepository inboxRepository,
            TransactionTemplate transactionTemplate,
            ObjectMapper objectMapper,
            MessagingProperties properties,
            MessagingFailureCallback failureCallback,
            MeterRegistry registry
    ) {
        this.inboxRepository = inboxRepository;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.failureCallback = failureCallback;
        this.retryDeliveries = registry == null ? null : registry.counter("orderflow.inbox.retries");
        this.deadLetterDeliveries = registry == null ? null : registry.counter("orderflow.inbox.dead.letters");
    }

    public <T> void process(
            Message message,
            Channel channel,
            String consumerName,
            Class<T> payloadType,
            Consumer<OrderFlowEventEnvelope<T>> handler
    ) throws IOException {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        String rawJson = new String(message.getBody(), StandardCharsets.UTF_8);
        int retryCount = extractRetryCount(message);

        OrderFlowEventEnvelope<T> envelope;
        try {
            EventSensitiveDataGuard.assertSafePayload(rawJson);
            JavaType javaType = objectMapper.getTypeFactory()
                    .constructParametricType(OrderFlowEventEnvelope.class, payloadType);
            envelope = objectMapper.readValue(rawJson, javaType);
            if (envelope == null || envelope.eventId() == null || envelope.eventType() == null
                    || envelope.eventType().isBlank() || envelope.eventType().length() > 128
                    || envelope.correlationId() == null || envelope.correlationId().isBlank()
                    || envelope.correlationId().length() > 128 || envelope.aggregateId() == null
                    || envelope.aggregateId().length() > 128 || envelope.payload() == null
                    || envelope.schemaVersion() != EventTypes.SCHEMA_VERSION_V1) {
                throw new IllegalArgumentException("Invalid v1 envelope metadata");
            }
        } catch (Exception parseEx) {
            log.warn("Invalid or unsafe event on consumer {}, routing to DLQ: {}", consumerName, parseEx.getClass().getSimpleName());
            reportPoison(null, null, "Malformed or unsafe event envelope");
            channel.basicNack(deliveryTag, false, false);
            if (deadLetterDeliveries != null) {
                deadLetterDeliveries.increment();
            }
            return;
        }

        String previousCorrelation = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);
        if (envelope.correlationId() != null) {
            MDC.put(CorrelationConstants.CORRELATION_ID_MDC_KEY, envelope.correlationId());
        }
        InboxStatus outcome;
        try {
            outcome = transactionTemplate.execute(status -> {
                InboxEventEntity row = claim(envelope, consumerName, rawJson);
                if (row.getStatus() == InboxStatus.PROCESSED || row.getStatus() == InboxStatus.DEAD_LETTERED) {
                    return row.getStatus();
                }
                row.incrementAttempt();
                handler.accept(envelope);
                row.markProcessed();
                return row.getStatus();
            });
        } catch (RuntimeException ex) {
            outcome = recordFailure(envelope, retryCount, consumerName, rawJson, ex);
        } finally {
            if (previousCorrelation == null) {
                MDC.remove(CorrelationConstants.CORRELATION_ID_MDC_KEY);
            } else {
                MDC.put(CorrelationConstants.CORRELATION_ID_MDC_KEY, previousCorrelation);
            }
        }
        // ACK/NACK happens after the database transaction. If the channel closes here, RabbitMQ redelivers.
        if (outcome == InboxStatus.PROCESSED) {
            channel.basicAck(deliveryTag, false);
        } else {
            channel.basicNack(deliveryTag, false, outcome != InboxStatus.DEAD_LETTERED);
            Counter delivery = outcome == InboxStatus.DEAD_LETTERED ? deadLetterDeliveries : retryDeliveries;
            if (delivery != null) {
                delivery.increment();
            }
        }
    }

    private InboxStatus recordFailure(
            OrderFlowEventEnvelope<?> envelope,
            int retryCount,
            String consumerName,
            String rawJson,
            RuntimeException ex
    ) {
        String error = ex.getClass().getSimpleName();
        try {
            InboxEventEntity row = transactionTemplate.execute(status -> {
                InboxEventEntity inbox = claim(envelope, consumerName, rawJson);
                if (inbox.getStatus() == InboxStatus.PROCESSED || inbox.getStatus() == InboxStatus.DEAD_LETTERED) {
                    return inbox;
                }
                inbox.incrementAttempt();
                int maxRetries = Math.max(0, properties.getConsumerMaxRetries());
                if (inbox.getAttemptCount() > maxRetries || retryCount >= maxRetries) {
                    inbox.markDeadLettered(error);
                } else {
                    inbox.markRetryable(error);
                }
                return inbox;
            });
            if (row.getStatus() == InboxStatus.DEAD_LETTERED) {
                reportPoison(envelope, row, error);
            }
            log.warn("Consumer {} failed event [eventId={}, outcome={}]: {}", consumerName, envelope.eventId(), row.getStatus(), error);
            return row.getStatus();
        } catch (RuntimeException persistenceFailure) {
            log.warn("Inbox failure state unavailable [eventId={}]: {}", envelope.eventId(), persistenceFailure.getClass().getSimpleName());
            return InboxStatus.FAILED_RETRYABLE;
        }
    }

    private InboxEventEntity claim(OrderFlowEventEnvelope<?> envelope, String consumerName, String rawJson) {
        inboxRepository.insertIfAbsent(UUID.randomUUID(), envelope.eventId(), envelope.eventType(), consumerName,
                envelope.sagaId(), envelope.aggregateId(), envelope.correlationId(), properties.getConsumerMaxRetries() + 1, rawJson);
        return inboxRepository.findByEventIdForUpdate(envelope.eventId()).orElseThrow();
    }

    private void reportPoison(OrderFlowEventEnvelope<?> envelope, InboxEventEntity row, String error) {
        if (failureCallback == null || (envelope != null && EventTypes.SYSTEM_INCIDENT_REPORTED.equals(envelope.eventType()))) {
            return;
        }
        try {
            failureCallback.onFailure("DLQ_POISON_EVENT", "HIGH", properties.getServiceName(),
                    envelope == null ? null : envelope.sagaId(), envelope == null ? null : envelope.aggregateId(),
                    envelope == null ? null : envelope.correlationId(), row == null ? null : row.getId(),
                    envelope == null ? null : envelope.eventId(), row == null ? 0 : row.getAttemptCount(), error);
        } catch (RuntimeException ex) {
            log.warn("Unable to record poison event incident: {}", ex.getClass().getSimpleName());
        }
    }

    private static int extractRetryCount(Message message) {
        Object header = message.getMessageProperties().getHeader(MessagingTopology.HEADER_RETRY_COUNT);
        if (header instanceof Number n) {
            return n.intValue();
        }
        if (header instanceof String s) {
            try {
                return Integer.parseInt(s);
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return 0;
    }
}
