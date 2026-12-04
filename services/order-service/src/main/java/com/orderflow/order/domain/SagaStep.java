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
@Table(name = "saga_steps")
public class SagaStep {

    @Id
    private UUID id;

    @Column(name = "saga_id", nullable = false)
    private UUID sagaId;

    @Column(name = "step_name", nullable = false, length = 64)
    private String stepName;

    @Column(name = "step_order", nullable = false)
    private int stepOrder;

    @Column(name = "command_event_id")
    private UUID commandEventId;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 128)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private SagaStepStatus status;

    @Column(name = "request_payload", columnDefinition = "TEXT")
    private String requestPayload;

    @Column(name = "response_payload", columnDefinition = "TEXT")
    private String responsePayload;

    @Column(name = "error_message", length = 1000)
    private String errorMessage;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SagaStep() {
    }

    public static SagaStep create(UUID sagaId, String stepName, int stepOrder, String idempotencyKey, UUID commandEventId, SagaStepStatus status, String requestPayload) {
        SagaStep s = new SagaStep();
        s.id = UUID.randomUUID();
        s.sagaId = sagaId;
        s.stepName = stepName;
        s.stepOrder = stepOrder;
        s.idempotencyKey = idempotencyKey;
        s.commandEventId = commandEventId;
        s.status = status;
        s.requestPayload = requestPayload;
        s.attemptCount = 1;
        return s;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (startedAt == null) startedAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public void markSucceeded(String responsePayload) {
        this.status = SagaStepStatus.SUCCEEDED;
        this.responsePayload = responsePayload;
        this.errorMessage = null;
        this.completedAt = Instant.now();
    }

    public void markFailed(String errorMessage, String responsePayload) {
        this.status = SagaStepStatus.FAILED;
        this.responsePayload = responsePayload;
        this.errorMessage = errorMessage != null && errorMessage.length() > 1000 ? errorMessage.substring(0, 1000) : errorMessage;
        this.completedAt = Instant.now();
    }

    public void markCompensated(String note) {
        this.status = SagaStepStatus.COMPENSATED;
        this.responsePayload = note;
        this.completedAt = Instant.now();
    }

    public void markDispatched(UUID commandEventId) {
        this.status = SagaStepStatus.DISPATCHED;
        this.commandEventId = commandEventId;
        this.attemptCount++;
    }

    public UUID getId() { return id; }
    public UUID getSagaId() { return sagaId; }
    public String getStepName() { return stepName; }
    public int getStepOrder() { return stepOrder; }
    public UUID getCommandEventId() { return commandEventId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public SagaStepStatus getStatus() { return status; }
    public String getRequestPayload() { return requestPayload; }
    public String getResponsePayload() { return responsePayload; }
    public String getErrorMessage() { return errorMessage; }
    public int getAttemptCount() { return attemptCount; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getCompletedAt() { return completedAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
