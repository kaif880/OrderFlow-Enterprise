package com.orderflow.common.contract.events;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Validated, non-sensitive event payloads exchanged across Saga orchestrator and participants.
 */
public final class SagaEventPayloads {

    private SagaEventPayloads() {
    }

    public record InventoryLineItem(
            @NotNull UUID orderItemId,
            @NotNull UUID productId,
            @NotNull UUID warehouseId,
            @NotBlank String sku,
            @Positive int quantity,
            @NotBlank String idempotencyKey,
            UUID reservationId
    ) {
    }

    public record InventoryCommandPayload(
            @NotNull UUID sagaId,
            @NotNull UUID orderId,
            @NotBlank String orderNumber,
            UUID stepId,
            String actorUserId,
            String actorEmail,
            @NotEmpty @Valid List<InventoryLineItem> items,
            String reason
    ) {
    }

    public record InventoryLineResult(
            @NotNull UUID orderItemId,
            UUID reservationId,
            @NotBlank String idempotencyKey,
            @NotBlank String status,
            Instant expiresAt,
            String errorMessage
    ) {
    }

    public record InventoryReplyPayload(
            @NotNull UUID sagaId,
            @NotNull UUID orderId,
            @NotBlank String orderNumber,
            UUID stepId,
            @NotBlank String outcome,
            boolean expiredDetected,
            String reason,
            @NotNull @Valid List<InventoryLineResult> items
    ) {
    }

    public record PaymentCommandPayload(
            @NotNull UUID sagaId,
            @NotNull UUID orderId,
            @NotBlank String orderNumber,
            UUID paymentId,
            @NotNull BigDecimal amount,
            @NotBlank String currency,
            @NotBlank String idempotencyKey,
            String reason,
            boolean compensation,
            boolean expiredDuringConfirmation,
            String actorUserId,
            String actorEmail
    ) {
    }

    public record PaymentEventPayload(
            UUID sagaId,
            @NotNull UUID orderId,
            @NotBlank String orderNumber,
            @NotNull UUID paymentId,
            @NotBlank String paymentNumber,
            @NotBlank String paymentStatus,
            @NotNull BigDecimal amount,
            BigDecimal capturedAmount,
            BigDecimal refundedAmount,
            @NotBlank String currency,
            String providerTransactionRef,
            String failureCode,
            String failureReason,
            boolean compensationRefund,
            String actorUserId,
            String actorEmail
    ) {
    }

    public record NotificationEventPayload(
            UUID sagaId,
            @NotNull UUID orderId,
            @NotBlank String orderNumber,
            UUID paymentId,
            @NotBlank String notificationType,
            String recipientUserId,
            @NotBlank String recipientEmail,
            @NotBlank String subject,
            @NotBlank String message,
            @NotBlank String severity
    ) {
    }
}
