package com.orderflow.common.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderflow.common.contract.events.EventSensitiveDataGuard;
import com.orderflow.common.contract.events.OrderFlowEventEnvelope;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Persists an {@link OrderFlowEventEnvelope} into {@code outbox_events} inside the caller's
 * active local PostgreSQL transaction so domain changes and outbound events commit atomically.
 */
public class OutboxEventRecorder {

    private final OutboxEventRepository repository;
    private final ObjectMapper objectMapper;
    private final MessagingProperties properties;

    public OutboxEventRecorder(
            OutboxEventRepository repository,
            ObjectMapper objectMapper,
            MessagingProperties properties
    ) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public <T> OutboxEventEntity record(
            String exchangeName,
            String routingKey,
            String aggregateType,
            OrderFlowEventEnvelope<T> envelope
    ) {
        String json;
        try {
            json = objectMapper.writeValueAsString(envelope);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize event envelope " + envelope.eventType(), ex);
        }
        EventSensitiveDataGuard.assertSafePayload(json);
        OutboxEventEntity entity = OutboxEventEntity.create(
                envelope.eventId(),
                envelope.eventType(),
                envelope.schemaVersion(),
                exchangeName,
                routingKey,
                envelope.sagaId(),
                aggregateType,
                envelope.aggregateId(),
                envelope.correlationId(),
                envelope.causationId(),
                envelope.producer(),
                json,
                properties.getOutboxMaxAttempts()
        );
        return repository.save(entity);
    }

    public <T> OrderFlowEventEnvelope<T> newEnvelope(
            String eventType,
            String correlationId,
            String causationId,
            UUID sagaId,
            String aggregateId,
            T payload
    ) {
        return OrderFlowEventEnvelope.of(
                eventType,
                correlationId,
                causationId,
                sagaId,
                aggregateId,
                properties.getServiceName(),
                payload
        );
    }
}
