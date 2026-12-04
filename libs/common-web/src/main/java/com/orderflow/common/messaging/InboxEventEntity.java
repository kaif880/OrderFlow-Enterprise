package com.orderflow.common.messaging;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "inbox_events")
public class InboxEventEntity {

    @Id
    private UUID id;

    @Column(name = "event_id", nullable = false, unique = true)
    private UUID eventId;

    @Column(name = "event_type", nullable = false, length = 128)
    private String eventType;

    @Column(name = "consumer_name", nullable = false, length = 64)
    private String consumerName;

    @Column(name = "saga_id")
    private UUID sagaId;

    @Column(name = "aggregate_id", length = 128)
    private String aggregateId;

    @Column(name = "correlation_id", nullable = false, length = 128)
    private String correlationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private InboxStatus status;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts;

    @Column(name = "payload_json", nullable = false, columnDefinition = "TEXT")
    private String payloadJson;

    @Column(name = "last_error", length = 1000)
    private String lastError;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    @Column(name = "processed_at")
    private Instant processedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected InboxEventEntity() {
    }

    public static InboxEventEntity start(
            UUID eventId,
            String eventType,
            String consumerName,
            UUID sagaId,
            String aggregateId,
            String correlationId,
            String payloadJson,
            int maxAttempts
    ) {
        InboxEventEntity e = new InboxEventEntity();
        e.id = UUID.randomUUID();
        e.eventId = eventId;
        e.eventType = eventType;
        e.consumerName = consumerName;
        e.sagaId = sagaId;
        e.aggregateId = aggregateId;
        e.correlationId = correlationId;
        e.payloadJson = payloadJson;
        e.status = InboxStatus.PROCESSING;
        e.attemptCount = 1;
        e.maxAttempts = maxAttempts;
        return e;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (receivedAt == null) {
            receivedAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public void markProcessed() {
        this.status = InboxStatus.PROCESSED;
        this.lastError = null;
        this.processedAt = Instant.now();
    }

    public void markRetryable(String error) {
        this.status = InboxStatus.FAILED_RETRYABLE;
        this.lastError = truncate(error, 1000);
    }

    public void markDeadLettered(String error) {
        this.status = InboxStatus.DEAD_LETTERED;
        this.lastError = truncate(error, 1000);
    }

    public void incrementAttempt() {
        this.status = InboxStatus.PROCESSING;
        this.attemptCount++;
    }

    public void resetForManualReplay(String actorEmail) {
        if (this.status == InboxStatus.PROCESSED) {
            throw new IllegalStateException("Cannot replay an already PROCESSED inbox event");
        }
        this.status = InboxStatus.FAILED_RETRYABLE;
        this.attemptCount = 0;
        this.lastError = "Manual DLQ replay requested by " + actorEmail;
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    public UUID getId() { return id; }
    public UUID getEventId() { return eventId; }
    public String getEventType() { return eventType; }
    public String getConsumerName() { return consumerName; }
    public UUID getSagaId() { return sagaId; }
    public String getAggregateId() { return aggregateId; }
    public String getCorrelationId() { return correlationId; }
    public InboxStatus getStatus() { return status; }
    public int getAttemptCount() { return attemptCount; }
    public int getMaxAttempts() { return maxAttempts; }
    public String getPayloadJson() { return payloadJson; }
    public String getLastError() { return lastError; }
    public Instant getReceivedAt() { return receivedAt; }
    public Instant getProcessedAt() { return processedAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
