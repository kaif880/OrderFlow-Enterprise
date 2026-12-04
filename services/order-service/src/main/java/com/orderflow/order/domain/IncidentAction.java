package com.orderflow.order.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "incident_actions")
public class IncidentAction {

    @Id
    private UUID id;

    @Column(name = "incident_id", nullable = false)
    private UUID incidentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_type", nullable = false, length = 32)
    private IncidentActionType actionType;

    @Column(name = "actor_user_id", length = 128)
    private String actorUserId;

    @Column(name = "actor_email", nullable = false, length = 160)
    private String actorEmail;

    @Column(length = 1000)
    private String notes;

    @Column(nullable = false, length = 32)
    private String outcome;

    @Column(name = "correlation_id", length = 128)
    private String correlationId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected IncidentAction() {
    }

    public static IncidentAction record(
            UUID incidentId,
            IncidentActionType actionType,
            String actorUserId,
            String actorEmail,
            String notes,
            String outcome,
            String correlationId
    ) {
        IncidentAction action = new IncidentAction();
        action.id = UUID.randomUUID();
        action.incidentId = incidentId;
        action.actionType = actionType;
        action.actorUserId = actorUserId != null && actorUserId.length() > 128 ? actorUserId.substring(0, 128) : actorUserId;
        action.actorEmail = actorEmail != null && !actorEmail.isBlank() ? actorEmail : "system@orderflow.local";
        action.notes = notes != null && notes.length() > 1000 ? notes.substring(0, 1000) : notes;
        action.outcome = outcome != null ? outcome : "RECORDED";
        action.correlationId = correlationId != null && correlationId.length() > 128 ? correlationId.substring(0, 128) : correlationId;
        action.createdAt = Instant.now();
        return action;
    }

    public UUID getId() { return id; }
    public UUID getIncidentId() { return incidentId; }
    public IncidentActionType getActionType() { return actionType; }
    public String getActorUserId() { return actorUserId; }
    public String getActorEmail() { return actorEmail; }
    public String getNotes() { return notes; }
    public String getOutcome() { return outcome; }
    public String getCorrelationId() { return correlationId; }
    public Instant getCreatedAt() { return createdAt; }
}
