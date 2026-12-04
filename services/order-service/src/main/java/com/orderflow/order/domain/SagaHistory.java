package com.orderflow.order.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "saga_history")
public class SagaHistory {

    @Id
    private UUID id;

    @Column(name = "saga_id", nullable = false)
    private UUID sagaId;

    @Column(name = "from_state", length = 48)
    private String fromState;

    @Column(name = "to_state", nullable = false, length = 48)
    private String toState;

    @Column(name = "event_id")
    private UUID eventId;

    @Column(name = "event_type", length = 128)
    private String eventType;

    @Column(name = "reason", length = 1000)
    private String reason;

    @Column(name = "actor_email", length = 255)
    private String actorEmail;

    @Column(name = "correlation_id", length = 128)
    private String correlationId;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    protected SagaHistory() {
    }

    public static SagaHistory record(
            UUID sagaId,
            String fromState,
            String toState,
            UUID eventId,
            String eventType,
            String reason,
            String actorEmail,
            String correlationId
    ) {
        SagaHistory h = new SagaHistory();
        h.id = UUID.randomUUID();
        h.sagaId = sagaId;
        h.fromState = fromState;
        h.toState = toState;
        h.eventId = eventId;
        h.eventType = eventType;
        h.reason = reason != null && reason.length() > 1000 ? reason.substring(0, 1000) : reason;
        h.actorEmail = actorEmail;
        h.correlationId = correlationId;
        return h;
    }

    @PrePersist
    void onCreate() {
        if (occurredAt == null) occurredAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getSagaId() { return sagaId; }
    public String getFromState() { return fromState; }
    public String getToState() { return toState; }
    public UUID getEventId() { return eventId; }
    public String getEventType() { return eventType; }
    public String getReason() { return reason; }
    public String getActorEmail() { return actorEmail; }
    public String getCorrelationId() { return correlationId; }
    public Instant getOccurredAt() { return occurredAt; }
}
