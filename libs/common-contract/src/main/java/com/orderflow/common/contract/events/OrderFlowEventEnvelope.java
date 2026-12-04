package com.orderflow.common.contract.events;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.UUID;

/**
 * Canonical versioned event envelope for all OrderFlow asynchronous domain & Saga events.
 */
public record OrderFlowEventEnvelope<T>(
        @NotNull UUID eventId,
        @NotBlank String eventType,
        @Min(1) int schemaVersion,
        @NotBlank String correlationId,
        String causationId,
        UUID sagaId,
        @NotBlank String aggregateId,
        @NotNull Instant timestamp,
        @NotBlank String producer,
        @NotNull @Valid T payload
) {
    public static <T> OrderFlowEventEnvelope<T> of(
            String eventType,
            String correlationId,
            String causationId,
            UUID sagaId,
            String aggregateId,
            String producer,
            T payload
    ) {
        return new OrderFlowEventEnvelope<>(
                UUID.randomUUID(),
                eventType,
                EventTypes.SCHEMA_VERSION_V1,
                (correlationId != null && !correlationId.isBlank()) ? correlationId : UUID.randomUUID().toString(),
                causationId,
                sagaId,
                aggregateId,
                Instant.now(),
                producer,
                payload
        );
    }
}
