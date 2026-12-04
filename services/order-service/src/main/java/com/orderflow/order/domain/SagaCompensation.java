package com.orderflow.order.domain;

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
@Table(name = "saga_compensations")
public class SagaCompensation {

    @Id
    private UUID id;

    @Column(name = "saga_id", nullable = false)
    private UUID sagaId;

    @Column(name = "step_name", nullable = false, length = 64)
    private String stepName;

    @Enumerated(EnumType.STRING)
    @Column(name = "compensation_type", nullable = false, length = 48)
    private SagaCompensationType compensationType;

    @Column(name = "target_service", nullable = false, length = 48)
    private String targetService;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 128)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private SagaCompensationStatus status;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts;

    @Column(name = "next_retry_at")
    private Instant nextRetryAt;

    @Column(name = "last_error", length = 1000)
    private String lastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SagaCompensation() {
    }

    public static SagaCompensation create(
            UUID sagaId,
            String stepName,
            SagaCompensationType type,
            String targetService,
            String idempotencyKey,
            int maxAttempts
    ) {
        SagaCompensation c = new SagaCompensation();
        c.id = UUID.randomUUID();
        c.sagaId = sagaId;
        c.stepName = stepName;
        c.compensationType = type;
        c.targetService = targetService;
        c.idempotencyKey = idempotencyKey;
        c.status = SagaCompensationStatus.DISPATCHED;
        c.attemptCount = 1;
        c.maxAttempts = maxAttempts;
        c.nextRetryAt = Instant.now().plusSeconds(15);
        return c;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public void markSucceeded() {
        this.status = SagaCompensationStatus.SUCCEEDED;
        this.lastError = null;
        this.nextRetryAt = null;
        this.completedAt = Instant.now();
    }

    public boolean isDue(Instant now) {
        return (status == SagaCompensationStatus.PENDING || status == SagaCompensationStatus.DISPATCHED
                || status == SagaCompensationStatus.FAILED_RETRYABLE)
                && (nextRetryAt == null || !nextRetryAt.isAfter(now));
    }

    public void recordDispatchFailure(String error) {
        this.lastError = error != null && error.length() > 1000 ? error.substring(0, 1000) : error;
        if (this.attemptCount >= this.maxAttempts) {
            this.status = SagaCompensationStatus.FAILED_TERMINAL;
            this.nextRetryAt = null;
        } else {
            this.status = SagaCompensationStatus.FAILED_RETRYABLE;
            this.nextRetryAt = Instant.now().plusSeconds(10L * Math.min(4, this.attemptCount));
        }
    }

    public void markRetryDispatched() {
        attemptCount++;
        status = SagaCompensationStatus.DISPATCHED;
        nextRetryAt = Instant.now().plusSeconds(15);
    }

    public void markManualRetryDispatched(String reason) {
        this.attemptCount++;
        if (this.attemptCount >= this.maxAttempts) {
            this.maxAttempts = this.attemptCount + 1;
        }
        this.status = SagaCompensationStatus.DISPATCHED;
        this.nextRetryAt = Instant.now().plusSeconds(15);
        this.lastError = reason != null && reason.length() > 1000 ? reason.substring(0, 1000) : reason;
    }

    public UUID getId() { return id; }
    public UUID getSagaId() { return sagaId; }
    public String getStepName() { return stepName; }
    public SagaCompensationType getCompensationType() { return compensationType; }
    public String getTargetService() { return targetService; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public SagaCompensationStatus getStatus() { return status; }
    public int getAttemptCount() { return attemptCount; }
    public int getMaxAttempts() { return maxAttempts; }
    public Instant getNextRetryAt() { return nextRetryAt; }
    public String getLastError() { return lastError; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getCompletedAt() { return completedAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
