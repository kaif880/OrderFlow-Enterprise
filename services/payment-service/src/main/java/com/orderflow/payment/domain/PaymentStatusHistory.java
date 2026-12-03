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
@Table(name = "payment_status_history")
public class PaymentStatusHistory {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_id", nullable = false)
    private Payment payment;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_status", length = 32)
    private PaymentStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", nullable = false, length = 32)
    private PaymentStatus toStatus;

    @Column(name = "reason", length = 1000)
    private String reason;

    @Column(name = "actor_user_id", length = 64)
    private String actorUserId;

    @Column(name = "actor_email", length = 255)
    private String actorEmail;

    @Column(name = "correlation_id", length = 128)
    private String correlationId;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    protected PaymentStatusHistory() {
    }

    public PaymentStatusHistory(
            Payment payment,
            PaymentStatus fromStatus,
            PaymentStatus toStatus,
            String reason,
            String actorUserId,
            String actorEmail,
            String correlationId
    ) {
        this.id = UUID.randomUUID();
        this.payment = payment;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.reason = reason != null && reason.length() > 1000 ? reason.substring(0, 1000) : reason;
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

    public UUID getId() { return id; }
    public Payment getPayment() { return payment; }
    public PaymentStatus getFromStatus() { return fromStatus; }
    public PaymentStatus getToStatus() { return toStatus; }
    public String getReason() { return reason; }
    public String getActorUserId() { return actorUserId; }
    public String getActorEmail() { return actorEmail; }
    public String getCorrelationId() { return correlationId; }
    public Instant getOccurredAt() { return occurredAt; }
}
