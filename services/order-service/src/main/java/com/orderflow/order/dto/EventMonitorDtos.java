package com.orderflow.order.dto;

import com.orderflow.common.messaging.InboxStatus;
import com.orderflow.common.messaging.OutboxStatus;
import com.orderflow.order.domain.SagaCompensationStatus;
import com.orderflow.order.domain.SagaCompensationType;
import com.orderflow.order.domain.SagaExecutionStatus;
import com.orderflow.order.domain.SagaStepStatus;
import com.orderflow.order.domain.SagaType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class EventMonitorDtos {

    private EventMonitorDtos() {
    }

    public record ReplayEventRequest(
            @NotBlank @Size(min = 5, max = 500) String reason
    ) {
    }

    public record EventMonitorSummaryResponse(
            long totalSagas,
            long activeSagas,
            long completedSagas,
            long compensatingSagas,
            long compensatedSagas,
            long failedSagas,
            long pendingOutboxEvents,
            long failedOutboxEvents,
            long deadLetteredInboxEvents,
            long pendingCompensations
    ) {
    }

    public record SagaSummaryItem(
            UUID id,
            UUID orderId,
            String orderNumber,
            SagaType sagaType,
            String currentState,
            SagaExecutionStatus status,
            String currentStep,
            String failureReason,
            String correlationId,
            Instant startedAt,
            Instant completedAt,
            Instant updatedAt
    ) {
    }

    public record SagaStepItem(
            UUID id,
            String stepName,
            int stepOrder,
            UUID commandEventId,
            String idempotencyKey,
            SagaStepStatus status,
            String errorMessage,
            int attemptCount,
            Instant startedAt,
            Instant completedAt
    ) {
    }

    public record SagaHistoryItem(
            UUID id,
            String fromState,
            String toState,
            UUID eventId,
            String eventType,
            String reason,
            String actorEmail,
            String correlationId,
            Instant occurredAt
    ) {
    }

    public record SagaCompensationItem(
            UUID id,
            String stepName,
            SagaCompensationType compensationType,
            String targetService,
            String idempotencyKey,
            SagaCompensationStatus status,
            int attemptCount,
            int maxAttempts,
            Instant nextRetryAt,
            String lastError,
            Instant createdAt,
            Instant completedAt
    ) {
    }

    public record OutboxEventItem(
            UUID id,
            UUID eventId,
            String eventType,
            int schemaVersion,
            String exchangeName,
            String routingKey,
            UUID sagaId,
            String aggregateId,
            String correlationId,
            OutboxStatus status,
            int attemptCount,
            int maxAttempts,
            Instant nextRetryAt,
            String lastError,
            Instant createdAt,
            Instant publishedAt
    ) {
    }

    public record InboxEventItem(
            UUID id,
            UUID eventId,
            String eventType,
            String consumerName,
            UUID sagaId,
            String aggregateId,
            String correlationId,
            InboxStatus status,
            int attemptCount,
            int maxAttempts,
            String lastError,
            Instant receivedAt,
            Instant processedAt
    ) {
    }

    public record SagaDetailResponse(
            SagaSummaryItem saga,
            List<SagaStepItem> steps,
            List<SagaHistoryItem> history,
            List<SagaCompensationItem> compensations,
            List<OutboxEventItem> outboxEvents,
            List<InboxEventItem> inboxEvents
    ) {
    }

    public record ReplayActionResponse(
            UUID recordId,
            UUID eventId,
            String targetStatus,
            String message,
            Instant replayedAt
    ) {
    }
}
