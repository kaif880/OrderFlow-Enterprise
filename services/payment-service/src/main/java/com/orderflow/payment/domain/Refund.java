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
@Table(name = "refunds")
public class Refund {

    @Id
    private UUID id;

    @Column(name = "refund_number", nullable = false, unique = true, length = 64)
    private String refundNumber;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_id", nullable = false)
    private Payment payment;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 128)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private RefundStatus status = RefundStatus.PENDING;

    @Enumerated(EnumType.STRING)
    @Column(name = "refund_type", nullable = false, length = 32)
    private RefundType refundType;

    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "reason", nullable = false, length = 500)
    private String reason;

    @Column(name = "provider_refund_ref", length = 128)
    private String providerRefundRef;

    @Column(name = "failure_code", length = 64)
    private String failureCode;

    @Column(name = "failure_reason", length = 1000)
    private String failureReason;

    @Column(name = "requested_by_user_id", length = 64)
    private String requestedByUserId;

    @Column(name = "requested_by_email", length = 255)
    private String requestedByEmail;

    @Column(name = "correlation_id", length = 128)
    private String correlationId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected Refund() {
    }

    public Refund(
            UUID id,
            String refundNumber,
            Payment payment,
            String idempotencyKey,
            String requestHash,
            RefundType refundType,
            BigDecimal amount,
            String reason,
            String requestedByUserId,
            String requestedByEmail,
            String correlationId
    ) {
        this.id = id != null ? id : UUID.randomUUID();
        this.refundNumber = refundNumber;
        this.payment = payment;
        this.orderId = payment.getOrderId();
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.status = RefundStatus.PROCESSING;
        this.refundType = refundType;
        this.amount = amount.setScale(4, RoundingMode.HALF_UP);
        this.currency = payment.getCurrency();
        this.reason = reason;
        this.requestedByUserId = requestedByUserId;
        this.requestedByEmail = requestedByEmail;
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

    public void markSucceeded(String providerRefundRef) {
        this.status = RefundStatus.SUCCEEDED;
        this.providerRefundRef = providerRefundRef;
        this.failureCode = null;
        this.failureReason = null;
        this.completedAt = Instant.now();
    }

    public void markFailed(String code, String reason) {
        this.status = RefundStatus.FAILED;
        this.failureCode = code;
        this.failureReason = reason != null && reason.length() > 1000 ? reason.substring(0, 1000) : reason;
        this.completedAt = Instant.now();
    }

    public void markProcessingForRetry() {
        this.status = RefundStatus.PROCESSING;
    }

    public UUID getId() { return id; }
    public String getRefundNumber() { return refundNumber; }
    public Payment getPayment() { return payment; }
    public UUID getOrderId() { return orderId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getRequestHash() { return requestHash; }
    public RefundStatus getStatus() { return status; }
    public RefundType getRefundType() { return refundType; }
    public BigDecimal getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public String getReason() { return reason; }
    public String getProviderRefundRef() { return providerRefundRef; }
    public String getFailureCode() { return failureCode; }
    public String getFailureReason() { return failureReason; }
    public String getRequestedByUserId() { return requestedByUserId; }
    public String getRequestedByEmail() { return requestedByEmail; }
    public String getCorrelationId() { return correlationId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getCompletedAt() { return completedAt; }
    public Long getVersion() { return version; }
}
