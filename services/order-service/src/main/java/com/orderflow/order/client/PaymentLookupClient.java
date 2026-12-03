package com.orderflow.order.client;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

/**
 * Internal read-only/compensation lookup bridge to Payment Service for crash recovery reconciliation.
 */
public interface PaymentLookupClient {

    Optional<OrderPaymentSnapshot> findLatestPaymentForOrder(UUID orderId);

    boolean requestCompensationRefund(UUID paymentId, String reason, boolean expiredDuringConfirmation);

    record OrderPaymentSnapshot(
            UUID paymentId,
            String status,
            BigDecimal amount,
            BigDecimal capturedAmount,
            BigDecimal refundedAmount,
            String currency,
            String providerCaptureRef,
            String failureReason
    ) {
    }
}
