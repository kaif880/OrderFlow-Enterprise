package com.orderflow.payment.service;

import com.orderflow.common.contract.PageResponse;
import com.orderflow.payment.domain.Payment;
import com.orderflow.payment.domain.PaymentAttempt;
import com.orderflow.payment.domain.PaymentStatusHistory;
import com.orderflow.payment.domain.PaymentTransaction;
import com.orderflow.payment.domain.Refund;
import com.orderflow.payment.dto.PaymentDtos.PaymentAttemptResponse;
import com.orderflow.payment.dto.PaymentDtos.PaymentDetailResponse;
import com.orderflow.payment.dto.PaymentDtos.PaymentStatusHistoryResponse;
import com.orderflow.payment.dto.PaymentDtos.PaymentSummaryItem;
import com.orderflow.payment.dto.PaymentDtos.PaymentTransactionResponse;
import com.orderflow.payment.dto.PaymentDtos.RefundResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

final class PaymentMappers {

    private PaymentMappers() {
    }

    static PaymentAttemptResponse toAttempt(PaymentAttempt a) {
        return new PaymentAttemptResponse(
                a.getId(),
                a.getRefundId(),
                a.getOperationType(),
                a.getStatus(),
                a.getIdempotencyKey(),
                a.getProviderRequestKey(),
                a.getSimulationScenario(),
                a.getRequestedAmount(),
                a.getAttemptCount(),
                a.getMaxAttempts(),
                a.getNextRetryAt(),
                a.getProviderResponseCode(),
                a.getProviderTransactionRef(),
                a.getErrorCode(),
                a.getErrorMessage(),
                a.getCreatedAt(),
                a.getUpdatedAt(),
                a.getCompletedAt()
        );
    }

    static PaymentTransactionResponse toTransaction(PaymentTransaction t) {
        return new PaymentTransactionResponse(
                t.getId(),
                t.getTransactionReference(),
                t.getPayment().getId(),
                t.getPayment().getPaymentNumber(),
                t.getOrderId(),
                t.getPayment().getOrderNumber(),
                t.getRefundId(),
                t.getTransactionType(),
                t.getStatus(),
                t.getAmount(),
                t.getCurrency(),
                t.getIdempotencyKey(),
                t.getProviderTransactionRef(),
                t.getProviderResponseCode(),
                t.getFailureReason(),
                t.getActorUserId(),
                t.getActorEmail(),
                t.getCorrelationId(),
                t.getOccurredAt()
        );
    }

    static RefundResponse toRefund(Refund r) {
        return new RefundResponse(
                r.getId(),
                r.getRefundNumber(),
                r.getPayment().getId(),
                r.getPayment().getPaymentNumber(),
                r.getOrderId(),
                r.getPayment().getOrderNumber(),
                r.getIdempotencyKey(),
                r.getStatus(),
                r.getRefundType(),
                r.getAmount(),
                r.getCurrency(),
                r.getReason(),
                r.getProviderRefundRef(),
                r.getFailureCode(),
                r.getFailureReason(),
                r.getRequestedByEmail(),
                r.getCorrelationId(),
                r.getCreatedAt(),
                r.getUpdatedAt(),
                r.getCompletedAt()
        );
    }

    static PaymentStatusHistoryResponse toHistory(PaymentStatusHistory h) {
        return new PaymentStatusHistoryResponse(
                h.getId(),
                h.getFromStatus(),
                h.getToStatus(),
                h.getReason(),
                h.getActorUserId(),
                h.getActorEmail(),
                h.getCorrelationId(),
                h.getOccurredAt()
        );
    }

    static PaymentSummaryItem toSummary(Payment p) {
        return new PaymentSummaryItem(
                p.getId(),
                p.getPaymentNumber(),
                p.getOrderId(),
                p.getOrderNumber(),
                p.getCustomerId(),
                p.getCustomerCode(),
                p.getCustomerEmail(),
                p.getStatus(),
                p.getOrderSyncStatus(),
                p.getCurrency(),
                p.getAmount(),
                p.getAuthorizedAmount(),
                p.getCapturedAmount(),
                p.getRefundedAmount(),
                p.getRefundableAmount(),
                p.getPaymentMethodLabel(),
                p.getPaymentTokenRef(),
                p.getSimulationScenario(),
                p.getFailureCode(),
                p.getFailureReason(),
                p.getCreatedByEmail(),
                p.getCreatedAt(),
                p.getUpdatedAt()
        );
    }

    static PaymentDetailResponse toDetail(
            Payment p,
            List<PaymentAttempt> attempts,
            List<PaymentTransaction> transactions,
            List<Refund> refunds,
            List<PaymentStatusHistory> history
    ) {
        return new PaymentDetailResponse(
                p.getId(),
                p.getPaymentNumber(),
                p.getOrderId(),
                p.getOrderNumber(),
                p.getCustomerId(),
                p.getCustomerCode(),
                p.getCustomerEmail(),
                p.getStatus(),
                p.getOrderSyncStatus(),
                p.getCurrency(),
                p.getAmount(),
                p.getAuthorizedAmount(),
                p.getCapturedAmount(),
                p.getRefundedAmount(),
                p.getRefundableAmount(),
                p.getPaymentMethodLabel(),
                p.getPaymentTokenRef(),
                p.getProviderName(),
                p.getProviderAuthorizationRef(),
                p.getProviderCaptureRef(),
                p.getSimulationScenario(),
                p.getFailureCode(),
                p.getFailureReason(),
                p.getCreatedByUserId(),
                p.getCreatedByEmail(),
                p.getCorrelationId(),
                p.getAuthorizedAt(),
                p.getCapturedAt(),
                p.getCreatedAt(),
                p.getUpdatedAt(),
                attempts.stream().map(PaymentMappers::toAttempt).toList(),
                transactions.stream().map(PaymentMappers::toTransaction).toList(),
                refunds.stream().map(PaymentMappers::toRefund).toList(),
                history.stream().map(PaymentMappers::toHistory).toList()
        );
    }

    static <E, D> PageResponse<D> toPage(Page<E> page, Function<E, D> mapper) {
        List<D> content = page.getContent().stream().map(mapper).toList();
        return PageResponse.of(
                content,
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isFirst(),
                page.isLast()
        );
    }

    static Pageable buildPageable(
            int page,
            int size,
            String sortBy,
            String sortDir,
            Set<String> allowedSortFields,
            String defaultSortField
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 100);
        String field = (sortBy != null && allowedSortFields.contains(sortBy)) ? sortBy : defaultSortField;
        Sort.Direction direction = "asc".equalsIgnoreCase(sortDir) ? Sort.Direction.ASC : Sort.Direction.DESC;
        return PageRequest.of(safePage, safeSize, Sort.by(direction, field));
    }

    static String normalizeSearch(String raw) {
        return raw == null || raw.isBlank() ? null : raw.trim();
    }

    static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
