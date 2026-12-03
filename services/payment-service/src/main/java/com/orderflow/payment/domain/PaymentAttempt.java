package com.orderflow.payment.domain;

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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payment_attempts")
public class PaymentAttempt {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_id", nullable = false)
    private Payment payment;

    @Column(name = "refund_id")
    private UUID refundId;

    @Enumerated(EnumType.STRING)
    @Column(name = "operation_type", nullable = false, length = 32)
    private PaymentAttemptType operationType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private PaymentAttemptStatus status = PaymentAttemptStatus.PENDING;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 128)
    private String idempotencyKey;

    @Column(name = "provider_request_key", nullable = false, unique = true, length = 128)
    private String providerRequestKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "simulation_scenario", length = 40)
    private SimulationScenario simulationScenario;

    @Column(name = "requested_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal requestedAmount;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount = 0;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts = 5;

    @Column(name = "next_retry_at")
    private Instant nextRetryAt;

    @Column(name = "provider_response_code", length = 64)
    private String providerResponseCode;

    @Column(name = "provider_transaction_ref", length = 128)
    private String providerTransactionRef;

    @Column(name = "error_code", length = 64)
    private String errorCode;

    @Column(name = "error_message", length = 1000)
    private String errorMessage;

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

    protected PaymentAttempt() {
    }

    public PaymentAttempt(
            Payment payment,
            UUID refundId,
            PaymentAttemptType operationType,
            String idempotencyKey,
            String providerRequestKey,
            SimulationScenario simulationScenario,
            BigDecimal requestedAmount,
            int maxAttempts,
            String correlationId
    ) {
        this.id = UUID.randomUUID();
        this.payment = payment;
        this.refundId = refundId;
        this.operationType = operationType;
        this.status = PaymentAttemptStatus.PENDING;
        this.idempotencyKey = idempotencyKey;
        this.providerRequestKey = providerRequestKey;
        this.simulationScenario = simulationScenario;
        this.requestedAmount = (requestedAmount != null ? requestedAmount : BigDecimal.ZERO).setScale(4, RoundingMode.HALF_UP);
        this.attemptCount = 0;
        this.maxAttempts = Math.max(1, maxAttempts);
        this.correlationId = correlationId;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (id == null) id = UUID.randomUUID();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public void markInProgress(Instant leaseUntil) {
        this.status = PaymentAttemptStatus.IN_PROGRESS;
        this.attemptCount += 1;
        this.lockedUntil = leaseUntil;
    }

    public void markSucceeded(String responseCode, String providerTxRef) {
        this.status = PaymentAttemptStatus.SUCCEEDED;
        this.providerResponseCode = responseCode;
        this.providerTransactionRef = providerTxRef;
        this.errorCode = null;
        this.errorMessage = null;
        this.nextRetryAt = null;
        this.lockedUntil = null;
        this.completedAt = Instant.now();
    }

    public void markRetryableFailure(String responseCode, String errCode, String errMessage, Instant nextRetryAt) {
        this.status = PaymentAttemptStatus.FAILED_RETRYABLE;
        this.providerResponseCode = responseCode;
        this.errorCode = errCode;
        this.errorMessage = truncate(errMessage, 1000);
        this.nextRetryAt = nextRetryAt;
        this.lockedUntil = null;
    }

    public void markTerminalFailure(String responseCode, String errCode, String errMessage) {
        this.status = PaymentAttemptStatus.FAILED_TERMINAL;
        this.providerResponseCode = responseCode;
        this.errorCode = errCode;
        this.errorMessage = truncate(errMessage, 1000);
        this.nextRetryAt = null;
        this.lockedUntil = null;
        this.completedAt = Instant.now();
    }

    public void markCompensated(String responseCode, String providerTxRef) {
        this.status = PaymentAttemptStatus.COMPENSATED;
        this.providerResponseCode = responseCode;
        this.providerTransactionRef = providerTxRef;
        this.errorCode = null;
        this.errorMessage = null;
        this.nextRetryAt = null;
        this.lockedUntil = null;
        this.completedAt = Instant.now();
    }

    public void resetForRetry(SimulationScenario nextScenario, Instant when) {
        if (nextScenario != null) {
            this.simulationScenario = nextScenario;
        }
        this.status = PaymentAttemptStatus.PENDING;
        this.attemptCount = 0;
        this.nextRetryAt = when;
        this.errorCode = null;
        this.errorMessage = null;
        this.completedAt = null;
        this.lockedUntil = null;
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }

    public UUID getId() { return id; }
    public Payment getPayment() { return payment; }
    public UUID getRefundId() { return refundId; }
    public PaymentAttemptType getOperationType() { return operationType; }
    public PaymentAttemptStatus getStatus() { return status; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getProviderRequestKey() { return providerRequestKey; }
    public SimulationScenario getSimulationScenario() { return simulationScenario; }
    public BigDecimal getRequestedAmount() { return requestedAmount; }
    public int getAttemptCount() { return attemptCount; }
    public int getMaxAttempts() { return maxAttempts; }
    public Instant getNextRetryAt() { return nextRetryAt; }
    public String getProviderResponseCode() { return providerResponseCode; }
    public String getProviderTransactionRef() { return providerTransactionRef; }
    public String getErrorCode() { return errorCode; }
    public String getErrorMessage() { return errorMessage; }
    public String getCorrelationId() { return correlationId; }
    public Instant getLockedUntil() { return lockedUntil; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getCompletedAt() { return completedAt; }
    public Long getVersion() { return version; }
}
