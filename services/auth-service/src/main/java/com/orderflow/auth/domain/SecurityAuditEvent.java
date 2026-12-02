package com.orderflow.auth.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "security_audit_events")
public class SecurityAuditEvent {

    @Id
    private UUID id;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @Column(name = "actor_user_id")
    private UUID actorUserId;

    @Column(name = "actor_email", length = 255)
    private String actorEmail;

    @Column(name = "target_user_id")
    private UUID targetUserId;

    @Column(name = "target_email", length = 255)
    private String targetEmail;

    @Column(nullable = false, length = 32)
    private String outcome;

    @Column(length = 512)
    private String reason;

    @Column(name = "correlation_id", length = 128)
    private String correlationId;

    @Column(name = "client_ip", length = 64)
    private String clientIp;

    @Column(name = "user_agent", length = 512)
    private String userAgent;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    protected SecurityAuditEvent() {
    }

    public SecurityAuditEvent(
            String eventType,
            UUID actorUserId,
            String actorEmail,
            UUID targetUserId,
            String targetEmail,
            String outcome,
            String reason,
            String correlationId,
            String clientIp,
            String userAgent
    ) {
        this.id = UUID.randomUUID();
        this.eventType = eventType;
        this.actorUserId = actorUserId;
        this.actorEmail = actorEmail;
        this.targetUserId = targetUserId;
        this.targetEmail = targetEmail;
        this.outcome = outcome;
        this.reason = reason;
        this.correlationId = correlationId;
        this.clientIp = clientIp;
        this.userAgent = userAgent;
        this.occurredAt = Instant.now();
    }

    @PrePersist
    void onCreate() {
        if (this.id == null) {
            this.id = UUID.randomUUID();
        }
        if (this.occurredAt == null) {
            this.occurredAt = Instant.now();
        }
    }

    public UUID getId() { return id; }
    public String getEventType() { return eventType; }
    public UUID getActorUserId() { return actorUserId; }
    public String getActorEmail() { return actorEmail; }
    public UUID getTargetUserId() { return targetUserId; }
    public String getTargetEmail() { return targetEmail; }
    public String getOutcome() { return outcome; }
    public String getReason() { return reason; }
    public String getCorrelationId() { return correlationId; }
    public String getClientIp() { return clientIp; }
    public String getUserAgent() { return userAgent; }
    public Instant getOccurredAt() { return occurredAt; }
}
