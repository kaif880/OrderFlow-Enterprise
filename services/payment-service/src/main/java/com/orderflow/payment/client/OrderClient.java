package com.orderflow.payment.client;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Authenticated internal API bridge from Payment Service to Order Service.
 */
public interface OrderClient {

    OrderPaymentContext getPaymentContext(UUID orderId);

    OrderPaymentContext lockOrderForPayment(UUID orderId, UUID paymentId, String paymentStatus, String actorUserId, String actorEmail);

    void notifyPaymentAuthorized(UUID orderId, UUID paymentId, String reason, String actorUserId, String actorEmail);

    void notifyPaymentFailed(UUID orderId, UUID paymentId, String reason, String actorUserId, String actorEmail);

    void notifyPaymentReleased(UUID orderId, UUID paymentId, String paymentStatus, String reason, String actorUserId, String actorEmail);

    OrderCaptureConfirmResult confirmOrderAfterCapture(
            UUID orderId,
            UUID paymentId,
            BigDecimal capturedAmount,
            String currency,
            String providerCaptureRef,
            String actorUserId,
            String actorEmail
    );

    void notifyOrderCompensated(
            UUID orderId,
            UUID paymentId,
            BigDecimal refundedAmount,
            boolean expiredDuringConfirmation,
            String reason,
            String actorUserId,
            String actorEmail
    );

    void syncConfirmedOrderRefund(
            UUID orderId,
            UUID paymentId,
            String paymentStatus,
            BigDecimal refundedAmount,
            String reason,
            String actorUserId,
            String actorEmail
    );

    record OrderPaymentContext(
            UUID orderId,
            String orderNumber,
            UUID customerId,
            String customerCode,
            String customerName,
            String customerEmail,
            String status,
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

    record OrderCaptureConfirmResult(
            UUID orderId,
            String orderNumber,
            String orderStatus,
            String outcome,
            boolean expiredDuringConfirmation,
            String reason
    ) {
    }
}
