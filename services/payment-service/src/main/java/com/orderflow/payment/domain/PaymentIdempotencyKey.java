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
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payment_idempotency_keys")
public class PaymentIdempotencyKey {

    @Id
    private UUID id;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 128)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "operation_scope", nullable = false, length = 32)
    private PaymentIdempotencyScope operationScope;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_id", nullable = false)
    private Payment payment;

    @Column(name = "refund_id")
    private UUID refundId;

    @Column(name = "created_by_user_id", length = 64)
    private String createdByUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PaymentIdempotencyKey() {
    }

    public PaymentIdempotencyKey(
            String idempotencyKey,
            PaymentIdempotencyScope operationScope,
            String requestHash,
            Payment payment,
            UUID refundId,
            String createdByUserId
    ) {
        this.id = UUID.randomUUID();
        this.idempotencyKey = idempotencyKey;
        this.operationScope = operationScope;
        this.requestHash = requestHash;
        this.payment = payment;
        this.refundId = refundId;
        this.createdByUserId = createdByUserId;
        this.createdAt = Instant.now();
    }

    @PrePersist
    void onCreate() {
        if (id == null) id = UUID.randomUUID();
        if (createdAt == null) createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public PaymentIdempotencyScope getOperationScope() { return operationScope; }
    public String getRequestHash() { return requestHash; }
    public Payment getPayment() { return payment; }
    public UUID getRefundId() { return refundId; }
    public String getCreatedByUserId() { return createdByUserId; }
    public Instant getCreatedAt() { return createdAt; }
}
