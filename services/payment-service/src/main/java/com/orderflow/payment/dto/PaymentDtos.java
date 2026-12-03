package com.orderflow.payment.dto;

import com.orderflow.payment.domain.PaymentAttemptStatus;
import com.orderflow.payment.domain.PaymentAttemptType;
import com.orderflow.payment.domain.PaymentOrderSyncStatus;
import com.orderflow.payment.domain.PaymentStatus;
import com.orderflow.payment.domain.PaymentTransactionStatus;
import com.orderflow.payment.domain.PaymentTransactionType;
import com.orderflow.payment.domain.RefundStatus;
import com.orderflow.payment.domain.RefundType;
import com.orderflow.payment.domain.SimulationScenario;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class PaymentDtos {

    private PaymentDtos() {
    }

    public record ActorContext(String userId, String email) {
    }

    /**
     * Authoritative order amount and currency are always loaded server-side from Order Service.
     * Raw PANs, CVVs, or banking credentials are strictly rejected.
     */
    public record CreatePaymentRequest(
            @NotNull UUID orderId,
            @NotBlank @Size(min = 4, max = 128) String idempotencyKey,
            @NotBlank @Size(max = 64) String paymentMethod,
            @NotBlank @Size(min = 4, max = 64) String paymentTokenRef,
            Boolean captureImmediately,
            SimulationScenario simulationScenario
    ) {
    }

    public record CapturePaymentRequest(
            @Size(min = 4, max = 128) String idempotencyKey,
            SimulationScenario simulationScenario,
            @Size(max = 500) String reason
    ) {
    }

    public record PaymentActionRequest(
            @Size(max = 500) String reason
    ) {
    }

    public record RetryPaymentRequest(
            SimulationScenario simulationScenario,
            @Size(max = 500) String reason
    ) {
    }

    public record CreateRefundRequest(
            @NotBlank @Size(min = 4, max = 128) String idempotencyKey,
            @NotNull @DecimalMin("0.01") BigDecimal amount,
            @NotBlank @Size(min = 3, max = 500) String reason,
            SimulationScenario simulationScenario
    ) {
    }

    public record CompensatePaymentRequest(
            @Size(max = 500) String reason,
            boolean expiredDuringConfirmation
    ) {
    }

    public record PaymentAttemptResponse(
            UUID id,
            UUID refundId,
            PaymentAttemptType operationType,
            PaymentAttemptStatus status,
            String idempotencyKey,
            String providerRequestKey,
            SimulationScenario simulationScenario,
            BigDecimal requestedAmount,
            int attemptCount,
            int maxAttempts,
            Instant nextRetryAt,
            String providerResponseCode,
            String providerTransactionRef,
            String errorCode,
            String errorMessage,
            Instant createdAt,
            Instant updatedAt,
            Instant completedAt
    ) {
    }

    public record PaymentTransactionResponse(
            UUID id,
            String transactionReference,
            UUID paymentId,
            String paymentNumber,
            UUID orderId,
            String orderNumber,
            UUID refundId,
            PaymentTransactionType transactionType,
            PaymentTransactionStatus status,
            BigDecimal amount,
            String currency,
            String idempotencyKey,
            String providerTransactionRef,
            String providerResponseCode,
            String failureReason,
            String actorUserId,
            String actorEmail,
            String correlationId,
            Instant occurredAt
    ) {
    }

    public record RefundResponse(
            UUID id,
            String refundNumber,
            UUID paymentId,
            String paymentNumber,
            UUID orderId,
            String orderNumber,
            String idempotencyKey,
            RefundStatus status,
            RefundType refundType,
            BigDecimal amount,
            String currency,
            String reason,
            String providerRefundRef,
            String failureCode,
            String failureReason,
            String requestedByEmail,
            String correlationId,
            Instant createdAt,
            Instant updatedAt,
            Instant completedAt
    ) {
    }

    public record PaymentStatusHistoryResponse(
            UUID id,
            PaymentStatus fromStatus,
            PaymentStatus toStatus,
            String reason,
            String actorUserId,
            String actorEmail,
            String correlationId,
            Instant occurredAt
    ) {
    }

    public record PaymentSummaryItem(
            UUID id,
            String paymentNumber,
            UUID orderId,
            String orderNumber,
            UUID customerId,
            String customerCode,
            String customerEmail,
            PaymentStatus status,
            PaymentOrderSyncStatus orderSyncStatus,
            String currency,
            BigDecimal amount,
            BigDecimal authorizedAmount,
            BigDecimal capturedAmount,
            BigDecimal refundedAmount,
            BigDecimal refundableAmount,
            String paymentMethodLabel,
            String paymentTokenRef,
            SimulationScenario simulationScenario,
            String failureCode,
            String failureReason,
            String createdByEmail,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record PaymentDetailResponse(
            UUID id,
            String paymentNumber,
            UUID orderId,
            String orderNumber,
            UUID customerId,
            String customerCode,
            String customerEmail,
            PaymentStatus status,
            PaymentOrderSyncStatus orderSyncStatus,
            String currency,
            BigDecimal amount,
            BigDecimal authorizedAmount,
            BigDecimal capturedAmount,
            BigDecimal refundedAmount,
            BigDecimal refundableAmount,
            String paymentMethodLabel,
            String paymentTokenRef,
            String providerName,
            String providerAuthorizationRef,
            String providerCaptureRef,
            SimulationScenario simulationScenario,
            String failureCode,
            String failureReason,
            String createdByUserId,
            String createdByEmail,
            String correlationId,
            Instant authorizedAt,
            Instant capturedAt,
            Instant createdAt,
            Instant updatedAt,
            List<PaymentAttemptResponse> attempts,
            List<PaymentTransactionResponse> transactions,
            List<RefundResponse> refunds,
            List<PaymentStatusHistoryResponse> statusHistory
    ) {
    }

    public record PaymentMetricsSummaryResponse(
            long totalPayments,
            long pendingPaymentsCount,
            long authorizedPaymentsCount,
            long capturedPaymentsCount,
            long failedPaymentsCount,
            long partiallyRefundedCount,
            long refundedCount,
            long voidedOrCancelledCount,
            long totalRefundCount,
            long recoverableAttemptCount,
            BigDecimal totalCapturedAmount,
            BigDecimal totalRefundedAmount,
            BigDecimal netCapturedAmount,
            BigDecimal pendingOrAuthorizedAmount
    ) {
    }

    public record PaymentReconciliationResponse(
            int attemptsProcessed,
            int orderSyncsProcessed,
            Instant sweptAt
    ) {
    }

    public record SimulationCapabilitiesResponse(
            boolean controlsEnabled,
            List<SimulationScenario> supportedScenarios
    ) {
    }
}
