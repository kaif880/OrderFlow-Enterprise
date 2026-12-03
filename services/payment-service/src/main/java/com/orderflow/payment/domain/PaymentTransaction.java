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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/**
 * Immutable append-only ledger entry recording every payment authorization, capture,
 * void, cancellation, refund, and compensation transaction.
 */
@Entity
@Table(name = "payment_transactions")
public class PaymentTransaction {

    @Id
    private UUID id;

    @Column(name = "transaction_reference", nullable = false, unique = true, length = 96)
    private String transactionReference;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_id", nullable = false)
    private Payment payment;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(name = "refund_id")
    private UUID refundId;

    @Enumerated(EnumType.STRING)
    @Column(name = "transaction_type", nullable = false, length = 32)
    private PaymentTransactionType transactionType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private PaymentTransactionStatus status;

    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "provider_transaction_ref", length = 128)
    private String providerTransactionRef;

    @Column(name = "provider_response_code", length = 64)
    private String providerResponseCode;

    @Column(name = "failure_reason", length = 1000)
    private String failureReason;

    @Column(name = "actor_user_id", length = 64)
    private String actorUserId;

    @Column(name = "actor_email", length = 255)
    private String actorEmail;

    @Column(name = "correlation_id", length = 128)
    private String correlationId;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    protected PaymentTransaction() {
    }

    public PaymentTransaction(
            String transactionReference,
            Payment payment,
            UUID refundId,
            PaymentTransactionType transactionType,
            PaymentTransactionStatus status,
            BigDecimal amount,
            String idempotencyKey,
            String providerTransactionRef,
            String providerResponseCode,
            String failureReason,
            String actorUserId,
            String actorEmail,
            String correlationId
    ) {
        this.id = UUID.randomUUID();
        this.transactionReference = transactionReference;
        this.payment = payment;
        this.orderId = payment.getOrderId();
        this.refundId = refundId;
        this.transactionType = transactionType;
        this.status = status;
        this.amount = (amount != null ? amount : BigDecimal.ZERO).setScale(4, RoundingMode.HALF_UP);
        this.currency = payment.getCurrency();
        this.idempotencyKey = idempotencyKey;
        this.providerTransactionRef = providerTransactionRef;
        this.providerResponseCode = providerResponseCode;
        this.failureReason = truncate(failureReason, 1000);
        this.actorUserId = actorUserId;
        this.actorEmail = actorEmail;
        this.correlationId = correlationId;
        this.occurredAt = Instant.now();
    }

    @PrePersist
    void onCreate() {
        if (id == null) id = UUID.randomUUID();
        if (occurredAt == null) occurredAt = Instant.now();
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }

    public UUID getId() { return id; }
    public String getTransactionReference() { return transactionReference; }
    public Payment getPayment() { return payment; }
    public UUID getOrderId() { return orderId; }
    public UUID getRefundId() { return refundId; }
    public PaymentTransactionType getTransactionType() { return transactionType; }
    public PaymentTransactionStatus getStatus() { return status; }
    public BigDecimal getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getProviderTransactionRef() { return providerTransactionRef; }
    public String getProviderResponseCode() { return providerResponseCode; }
    public String getFailureReason() { return failureReason; }
    public String getActorUserId() { return actorUserId; }
    public String getActorEmail() { return actorEmail; }
    public String getCorrelationId() { return correlationId; }
    public Instant getOccurredAt() { return occurredAt; }
}
