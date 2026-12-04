package com.orderflow.order.domain;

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

@Entity
@Table(name = "saga_instances")
public class SagaInstance {

    @Id
    private UUID id;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(name = "order_number", nullable = false, length = 64)
    private String orderNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "saga_type", nullable = false, length = 40)
    private SagaType sagaType;

    @Column(name = "current_state", nullable = false, length = 48)
    private String currentState;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private SagaExecutionStatus status;

    @Column(name = "correlation_id", nullable = false, length = 128)
    private String correlationId;

    @Column(name = "current_step", length = 64)
    private String currentStep;

    @Column(name = "failure_reason", length = 1000)
    private String failureReason;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected SagaInstance() {
    }

    public static SagaInstance start(UUID orderId, String orderNumber, SagaType type, String currentState, String currentStep, String correlationId) {
        SagaInstance s = new SagaInstance();
        s.id = UUID.randomUUID();
        s.orderId = orderId;
        s.orderNumber = orderNumber;
        s.sagaType = type;
        s.currentState = currentState;
        s.status = SagaExecutionStatus.IN_PROGRESS;
        s.currentStep = currentStep;
        s.correlationId = (correlationId != null && !correlationId.isBlank()) ? correlationId : UUID.randomUUID().toString();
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

    public void advance(String state, String step, SagaExecutionStatus newStatus, String failureReason) {
        this.currentState = state;
        this.currentStep = step;
        this.status = newStatus;
        if (failureReason != null && !failureReason.isBlank()) {
            this.failureReason = failureReason.length() > 1000 ? failureReason.substring(0, 1000) : failureReason;
        }
        if (newStatus == SagaExecutionStatus.COMPLETED || newStatus == SagaExecutionStatus.COMPENSATED || newStatus == SagaExecutionStatus.FAILED) {
            this.completedAt = Instant.now();
        } else {
            this.completedAt = null;
        }
    }

    public void switchType(SagaType sagaType) {
        this.sagaType = sagaType;
    }

    public UUID getId() { return id; }
    public UUID getOrderId() { return orderId; }
    public String getOrderNumber() { return orderNumber; }
    public SagaType getSagaType() { return sagaType; }
    public String getCurrentState() { return currentState; }
    public SagaExecutionStatus getStatus() { return status; }
    public String getCorrelationId() { return correlationId; }
    public String getCurrentStep() { return currentStep; }
    public String getFailureReason() { return failureReason; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getCompletedAt() { return completedAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getVersion() { return version; }
}
