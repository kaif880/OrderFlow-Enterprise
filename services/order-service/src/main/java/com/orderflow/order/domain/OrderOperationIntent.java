package com.orderflow.order.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "order_operation_intents")
public class OrderOperationIntent {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_item_id")
    private OrderItem orderItem;

    @Enumerated(EnumType.STRING)
    @Column(name = "operation_type", nullable = false, length = 32)
    private OperationIntentType operationType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private OperationIntentStatus status;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "target_product_id")
    private UUID targetProductId;

    @Column(name = "target_warehouse_id")
    private UUID targetWarehouseId;

    @Column(name = "target_reservation_id")
    private UUID targetReservationId;

    @Column(name = "requested_quantity")
    private Integer requestedQuantity;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount = 0;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts = 5;

    @Column(name = "next_retry_at")
    private Instant nextRetryAt;

    @Column(name = "last_http_status")
    private Integer lastHttpStatus;

    @Column(name = "last_error_code", length = 64)
    private String lastErrorCode;

    @Column(name = "last_error_message", length = 1000)
    private String lastErrorMessage;

    @Column(name = "correlation_id", length = 128)
    private String correlationId;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected OrderOperationIntent() {
    }

    public OrderOperationIntent(
            Order order,
            OrderItem orderItem,
            OperationIntentType operationType,
            String idempotencyKey,
            UUID targetProductId,
            UUID targetWarehouseId,
            UUID targetReservationId,
            Integer requestedQuantity,
            int maxAttempts,
            String correlationId
    ) {
        this.id = UUID.randomUUID();
        this.order = order;
        this.orderItem = orderItem;
        this.operationType = operationType;
        this.status = OperationIntentStatus.PENDING;
        this.idempotencyKey = idempotencyKey;
        this.targetProductId = targetProductId;
        this.targetWarehouseId = targetWarehouseId;
        this.targetReservationId = targetReservationId;
        this.requestedQuantity = requestedQuantity;
        this.maxAttempts = Math.max(1, maxAttempts);
        this.nextRetryAt = Instant.now();
        this.correlationId = correlationId;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (id == null) {
            id = UUID.randomUUID();
        }
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public void markInProgress(Instant leaseUntil) {
        this.status = OperationIntentStatus.IN_PROGRESS;
        this.attemptCount += 1;
        this.lockedUntil = leaseUntil;
    }

    public void resetForManualRetry(int extraAttempts) {
        this.status = OperationIntentStatus.PENDING;
        this.attemptCount = 0;
        this.maxAttempts = Math.max(this.maxAttempts, extraAttempts);
        this.nextRetryAt = Instant.now();
        this.lockedUntil = null;
        this.completedAt = null;
        this.lastErrorCode = null;
        this.lastErrorMessage = null;
        this.lastHttpStatus = null;
    }

    public void markSucceeded(UUID reservationId, Integer httpStatus) {
        this.status = OperationIntentStatus.SUCCEEDED;
        if (reservationId != null) {
            this.targetReservationId = reservationId;
        }
        this.lastHttpStatus = httpStatus;
        this.lastErrorCode = null;
        this.lastErrorMessage = null;
        this.nextRetryAt = null;
        this.lockedUntil = null;
        this.completedAt = Instant.now();
    }

    public void markCompensated(Integer httpStatus) {
        this.status = OperationIntentStatus.COMPENSATED;
        this.lastHttpStatus = httpStatus;
        this.lastErrorCode = null;
        this.lastErrorMessage = null;
        this.nextRetryAt = null;
        this.lockedUntil = null;
        this.completedAt = Instant.now();
    }

    public void markRetryableFailure(Integer httpStatus, String errorCode, String errorMessage, Instant nextRetry) {
        this.status = OperationIntentStatus.FAILED_RETRYABLE;
        this.lastHttpStatus = httpStatus;
        this.lastErrorCode = truncate(errorCode, 64);
        this.lastErrorMessage = truncate(errorMessage, 1000);
        this.nextRetryAt = nextRetry;
        this.lockedUntil = null;
    }

    public void markTerminalFailure(Integer httpStatus, String errorCode, String errorMessage) {
        this.status = OperationIntentStatus.FAILED_TERMINAL;
        this.lastHttpStatus = httpStatus;
        this.lastErrorCode = truncate(errorCode, 64);
        this.lastErrorMessage = truncate(errorMessage, 1000);
        this.nextRetryAt = null;
        this.lockedUntil = null;
        this.completedAt = Instant.now();
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        String trimmed = s.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    public UUID getId() { return id; }
    public Order getOrder() { return order; }
    public OrderItem getOrderItem() { return orderItem; }
    public OperationIntentType getOperationType() { return operationType; }
    public OperationIntentStatus getStatus() { return status; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public UUID getTargetProductId() { return targetProductId; }
    public UUID getTargetWarehouseId() { return targetWarehouseId; }
    public UUID getTargetReservationId() { return targetReservationId; }
    public Integer getRequestedQuantity() { return requestedQuantity; }
    public int getAttemptCount() { return attemptCount; }
    public int getMaxAttempts() { return maxAttempts; }
    public Instant getNextRetryAt() { return nextRetryAt; }
    public Integer getLastHttpStatus() { return lastHttpStatus; }
    public String getLastErrorCode() { return lastErrorCode; }
    public String getLastErrorMessage() { return lastErrorMessage; }
    public String getCorrelationId() { return correlationId; }
    public Instant getLockedUntil() { return lockedUntil; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getCompletedAt() { return completedAt; }
    public Long getVersion() { return version; }
}
