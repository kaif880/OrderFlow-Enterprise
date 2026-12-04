package com.orderflow.common.messaging;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Entity
@Table(name = "outbox_events")
public class OutboxEventEntity {

    @Id
    private UUID id;

    @Column(name = "event_id", nullable = false, unique = true)
    private UUID eventId;

    @Column(name = "event_type", nullable = false, length = 128)
    private String eventType;

    @Column(name = "schema_version", nullable = false)
    private int schemaVersion;

    @Column(name = "exchange_name", nullable = false, length = 128)
    private String exchangeName;

    @Column(name = "routing_key", nullable = false, length = 128)
    private String routingKey;

    @Column(name = "saga_id")
    private UUID sagaId;

    @Column(name = "aggregate_type", nullable = false, length = 64)
    private String aggregateType;

    @Column(name = "aggregate_id", nullable = false, length = 128)
    private String aggregateId;

    @Column(name = "correlation_id", nullable = false, length = 128)
    private String correlationId;

    @Column(name = "causation_id", length = 128)
    private String causationId;

    @Column(name = "producer", nullable = false, length = 64)
    private String producer;

    @Column(name = "payload_json", nullable = false, columnDefinition = "TEXT")
    private String payloadJson;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private OutboxStatus status;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts;

    @Column(name = "next_retry_at")
    private Instant nextRetryAt;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "last_error", length = 1000)
    private String lastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected OutboxEventEntity() {
    }

    public static OutboxEventEntity create(
            UUID eventId,
            String eventType,
            int schemaVersion,
            String exchangeName,
            String routingKey,
            UUID sagaId,
            String aggregateType,
            String aggregateId,
            String correlationId,
            String causationId,
            String producer,
            String payloadJson,
            int maxAttempts
    ) {
        OutboxEventEntity e = new OutboxEventEntity();
        e.id = UUID.randomUUID();
        e.eventId = eventId;
        e.eventType = eventType;
        e.schemaVersion = schemaVersion;
        e.exchangeName = exchangeName;
        e.routingKey = routingKey;
        e.sagaId = sagaId;
        e.aggregateType = aggregateType;
        e.aggregateId = aggregateId;
        e.correlationId = correlationId;
        e.causationId = causationId;
        e.producer = producer;
        e.payloadJson = payloadJson;
        e.status = OutboxStatus.PENDING;
        e.attemptCount = 0;
        e.maxAttempts = maxAttempts;
        e.nextRetryAt = Instant.now();
        return e;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public void markInProgress(Instant lockExpiry) {
        this.status = OutboxStatus.IN_PROGRESS;
        this.lockedUntil = lockExpiry;
        this.attemptCount++;
    }

    public void markPublished() {
        this.status = OutboxStatus.PUBLISHED;
        this.lockedUntil = null;
        this.nextRetryAt = null;
        this.lastError = null;
        this.publishedAt = Instant.now();
    }

    public void markRetryableFailure(String error, long backoffSeconds) {
        this.lockedUntil = null;
        this.lastError = truncate(error, 1000);
        if (this.attemptCount >= this.maxAttempts) {
            this.status = OutboxStatus.FAILED_TERMINAL;
            this.nextRetryAt = null;
        } else {
            this.status = OutboxStatus.FAILED_RETRYABLE;
            long baseDelay = Math.max(1L, backoffSeconds * (1L << Math.min(4, Math.max(0, attemptCount - 1))));
            long jitter = ThreadLocalRandom.current().nextLong(0, Math.max(1L, baseDelay / 4) + 1);
            this.nextRetryAt = Instant.now().plusSeconds(baseDelay + jitter);
        }
    }

    public void resetForManualReplay(String actorEmail) {
        if (this.status == OutboxStatus.PUBLISHED) {
            throw new IllegalStateException("Cannot replay an already PUBLISHED outbox event");
        }
        this.status = OutboxStatus.PENDING;
        this.attemptCount = 0;
        this.lockedUntil = null;
        this.nextRetryAt = Instant.now();
        this.lastError = "Manual replay scheduled by " + actorEmail;
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    public UUID getId() { return id; }
    public UUID getEventId() { return eventId; }
    public String getEventType() { return eventType; }
    public int getSchemaVersion() { return schemaVersion; }
    public String getExchangeName() { return exchangeName; }
    public String getRoutingKey() { return routingKey; }
    public UUID getSagaId() { return sagaId; }
    public String getAggregateType() { return aggregateType; }
    public String getAggregateId() { return aggregateId; }
    public String getCorrelationId() { return correlationId; }
    public String getCausationId() { return causationId; }
    public String getProducer() { return producer; }
    public String getPayloadJson() { return payloadJson; }
    public OutboxStatus getStatus() { return status; }
    public int getAttemptCount() { return attemptCount; }
    public int getMaxAttempts() { return maxAttempts; }
    public Instant getNextRetryAt() { return nextRetryAt; }
    public Instant getLockedUntil() { return lockedUntil; }
    public String getLastError() { return lastError; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getPublishedAt() { return publishedAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getVersion() { return version; }
}
