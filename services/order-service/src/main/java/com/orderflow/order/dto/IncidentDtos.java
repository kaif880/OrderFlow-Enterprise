package com.orderflow.order.dto;

import com.orderflow.order.domain.IncidentActionType;
import com.orderflow.order.domain.IncidentFailureCategory;
import com.orderflow.order.domain.IncidentRecoveryActionType;
import com.orderflow.order.domain.IncidentSeverity;
import com.orderflow.order.domain.IncidentStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class IncidentDtos {

    private IncidentDtos() {
    }

    public record IncidentSummaryResponse(
            long openCount,
            long acknowledgedCount,
            long resolvedCount,
            long criticalOpenCount,
            long highOpenCount,
            long totalCount,
            long manualInterventionSagas,
            long pendingOutboxCount,
            long failedOutboxCount,
            long deadLetterInboxCount,
            long pendingCompensationCount
    ) {
    }

    public record IncidentItem(
            UUID id,
            String incidentCode,
            String title,
            IncidentSeverity severity,
            IncidentStatus status,
            IncidentFailureCategory failureCategory,
            String affectedService,
            String correlationId,
            UUID sagaId,
            UUID orderId,
            UUID outboxEventId,
            UUID inboxEventId,
            UUID compensationId,
            String summary,
            String lastError,
            int occurrenceCount,
            int retryCount,
            Instant firstSeenAt,
            Instant lastSeenAt,
            String acknowledgedBy,
            Instant acknowledgedAt,
            String resolvedBy,
            Instant resolvedAt,
            String resolutionSummary
    ) {
    }

    public record IncidentActionItem(
            UUID id,
            IncidentActionType actionType,
            String actorUserId,
            String actorEmail,
            String notes,
            String outcome,
            String correlationId,
            Instant createdAt
    ) {
    }

    public record IncidentDetailResponse(
            IncidentItem incident,
            List<IncidentActionItem> actions
    ) {
    }

    public record IncidentAcknowledgeRequest(
            @Size(max = 500) String notes
    ) {
    }

    public record IncidentNoteRequest(
            @NotBlank @Size(min = 3, max = 1000) String note
    ) {
    }

    public record IncidentResolveRequest(
            @NotBlank @Size(min = 5, max = 1000) String resolutionSummary
    ) {
    }

    public record IncidentRecoverRequest(
            @NotNull IncidentRecoveryActionType actionType,
            UUID targetId,
            @NotBlank @Size(min = 5, max = 500) String reason
    ) {
    }

    public record IncidentRecoverResponse(
            UUID incidentId,
            IncidentRecoveryActionType actionType,
            UUID targetId,
            String status,
            String message,
            Instant executedAt
    ) {
    }
}
