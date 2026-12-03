package com.orderflow.order.dto;

import com.orderflow.order.domain.OperationIntentStatus;
import com.orderflow.order.domain.OperationIntentType;
import com.orderflow.order.domain.OrderItemReservationStatus;
import com.orderflow.order.domain.OrderStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class OrderDtos {

    private OrderDtos() {
    }

    public record ActorContext(String userId, String email) {
    }

    public record UpsertCustomerRequest(
            @NotBlank @Size(min = 2, max = 64) String customerCode,
            @NotBlank @Size(min = 2, max = 150) String fullName,
            @NotBlank @Email @Size(max = 255) String email,
            @Size(max = 40) String phone,
            @Size(max = 200) String companyName,
            @Size(max = 500) String shippingAddress,
            @Size(max = 500) String billingAddress,
            Boolean active
    ) {
    }

    public record CustomerResponse(
            UUID id,
            String customerCode,
            String fullName,
            String email,
            String phone,
            String companyName,
            String shippingAddress,
            String billingAddress,
            boolean active,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record OrderItemRequest(
            @NotNull UUID productId,
            UUID warehouseId,
            @Positive int quantity
    ) {
    }

    public record CreateOrderRequest(
            @NotNull UUID customerId,
            @NotNull UUID warehouseId,
            @NotBlank @Size(min = 4, max = 128) String idempotencyKey,
            @Size(max = 1000) String notes,
            @NotEmpty @Valid List<OrderItemRequest> items
    ) {
    }

    public record CancelOrderRequest(
            @Size(max = 500) String reason
    ) {
    }

    public record OrderItemResponse(
            UUID id,
            int lineNumber,
            UUID productId,
            UUID warehouseId,
            String warehouseCode,
            String sku,
            String productName,
            BigDecimal unitPrice,
            String currency,
            int quantity,
            BigDecimal lineTotalAmount,
            String reservationIdempotencyKey,
            UUID reservationId,
            OrderItemReservationStatus reservationStatus,
            Instant reservationExpiresAt,
            String failureReason
    ) {
    }

    public record OrderStatusHistoryResponse(
            UUID id,
            OrderStatus fromStatus,
            OrderStatus toStatus,
            String reason,
            String actorUserId,
            String actorEmail,
            String correlationId,
            Instant occurredAt
    ) {
    }

    public record OrderOperationIntentResponse(
            UUID id,
            UUID orderItemId,
            OperationIntentType operationType,
            OperationIntentStatus status,
            String idempotencyKey,
            UUID targetProductId,
            UUID targetWarehouseId,
            UUID targetReservationId,
            Integer requestedQuantity,
            int attemptCount,
            int maxAttempts,
            Instant nextRetryAt,
            Integer lastHttpStatus,
            String lastErrorCode,
            String lastErrorMessage,
            Instant createdAt,
            Instant updatedAt,
            Instant completedAt
    ) {
    }

    public record OrderSummaryItem(
            UUID id,
            String orderNumber,
            UUID customerId,
            String customerCode,
            String customerName,
            String customerEmail,
            UUID warehouseId,
            String warehouseCode,
            OrderStatus status,
            String currency,
            BigDecimal subtotalAmount,
            BigDecimal taxAmount,
            BigDecimal shippingAmount,
            BigDecimal totalAmount,
            int itemCount,
            String failureReason,
            Instant reservationExpiresAt,
            UUID paymentId,
            String paymentStatus,
            BigDecimal paidAmount,
            BigDecimal refundedAmount,
            String createdByEmail,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record OrderDetailResponse(
            UUID id,
            String orderNumber,
            CustomerResponse customer,
            UUID warehouseId,
            String warehouseCode,
            OrderStatus status,
            String currency,
            BigDecimal subtotalAmount,
            BigDecimal taxAmount,
            BigDecimal shippingAmount,
            BigDecimal totalAmount,
            String failureReason,
            String cancellationReason,
            String notes,
            Instant reservationExpiresAt,
            UUID paymentId,
            String paymentStatus,
            BigDecimal paidAmount,
            BigDecimal refundedAmount,
            Instant paymentUpdatedAt,
            String createdByUserId,
            String createdByEmail,
            String correlationId,
            Instant createdAt,
            Instant updatedAt,
            List<OrderItemResponse> items,
            List<OrderStatusHistoryResponse> statusHistory,
            List<OrderOperationIntentResponse> operationIntents
    ) {
    }

    public record OrderMetricsSummaryResponse(
            long totalOrders,
            long awaitingPaymentCount,
            long paymentPendingCount,
            long confirmedCount,
            long compensationRequiredCount,
            long inventoryPendingCount,
            long inventoryFailedCount,
            long cancellationPendingCount,
            long cancelledCount,
            long expiredCount,
            long activeCustomers,
            long recoverableIntentCount,
            BigDecimal awaitingPaymentTotalValue
    ) {
    }

    public record ReconciliationSweepResponse(
            int intentsProcessed,
            int ordersReconciled,
            int expiredOrdersClosed,
            Instant sweptAt
    ) {
    }

    public record OrderPaymentContextResponse(
            UUID orderId,
            String orderNumber,
            UUID customerId,
            String customerCode,
            String customerName,
            String customerEmail,
            OrderStatus status,
            String currency,
            BigDecimal subtotalAmount,
            BigDecimal taxAmount,
            BigDecimal shippingAmount,
            BigDecimal totalAmount,
            Instant reservationExpiresAt,
            UUID paymentId,
            String paymentStatus,
            BigDecimal paidAmount,
            BigDecimal refundedAmount
    ) {
    }

    public record PaymentLockRequest(
            @NotNull UUID paymentId,
            String paymentStatus,
            String actorUserId,
            String actorEmail
    ) {
    }

    public record PaymentStatusSyncRequest(
            @NotNull UUID paymentId,
            @NotBlank String paymentStatus,
            String reason,
            String actorUserId,
            String actorEmail
    ) {
    }

    public record PaymentCaptureConfirmRequest(
            @NotNull UUID paymentId,
            @NotNull BigDecimal capturedAmount,
            @NotBlank String currency,
            String paymentStatus,
            String providerTransactionRef,
            String actorUserId,
            String actorEmail
    ) {
    }

    public record PaymentCaptureConfirmResponse(
            UUID orderId,
            String orderNumber,
            OrderStatus orderStatus,
            String outcome,
            boolean expiredDuringConfirmation,
            String reason
    ) {
    }

    public record PaymentRefundSyncRequest(
            @NotNull UUID paymentId,
            @NotBlank String paymentStatus,
            @NotNull BigDecimal refundedAmount,
            boolean compensationCompleted,
            boolean expiredDuringConfirmation,
            String reason,
            String actorUserId,
            String actorEmail
    ) {
    }
}
