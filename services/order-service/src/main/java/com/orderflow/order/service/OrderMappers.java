package com.orderflow.order.service;

import com.orderflow.common.contract.PageResponse;
import com.orderflow.order.domain.Customer;
import com.orderflow.order.domain.Order;
import com.orderflow.order.domain.OrderItem;
import com.orderflow.order.domain.OrderOperationIntent;
import com.orderflow.order.domain.OrderStatusHistory;
import com.orderflow.order.dto.OrderDtos.CustomerResponse;
import com.orderflow.order.dto.OrderDtos.OrderDetailResponse;
import com.orderflow.order.dto.OrderDtos.OrderItemResponse;
import com.orderflow.order.dto.OrderDtos.OrderOperationIntentResponse;
import com.orderflow.order.dto.OrderDtos.OrderStatusHistoryResponse;
import com.orderflow.order.dto.OrderDtos.OrderSummaryItem;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

final class OrderMappers {

    private OrderMappers() {
    }

    static CustomerResponse toCustomer(Customer c) {
        return new CustomerResponse(
                c.getId(),
                c.getCustomerCode(),
                c.getFullName(),
                c.getEmail(),
                c.getPhone(),
                c.getCompanyName(),
                c.getShippingAddress(),
                c.getBillingAddress(),
                c.isActive(),
                c.getCreatedAt(),
                c.getUpdatedAt()
        );
    }

    static OrderItemResponse toItem(OrderItem i) {
        return new OrderItemResponse(
                i.getId(),
                i.getLineNumber(),
                i.getProductId(),
                i.getWarehouseId(),
                i.getWarehouseCode(),
                i.getSkuSnapshot(),
                i.getProductNameSnapshot(),
                i.getUnitPriceSnapshot(),
                i.getCurrencySnapshot(),
                i.getQuantity(),
                i.getLineTotalAmount(),
                i.getReservationIdempotencyKey(),
                i.getReservationId(),
                i.getReservationStatus(),
                i.getReservationExpiresAt(),
                i.getFailureReason()
        );
    }

    static OrderStatusHistoryResponse toHistory(OrderStatusHistory h) {
        return new OrderStatusHistoryResponse(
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

    static OrderOperationIntentResponse toIntent(OrderOperationIntent intent) {
        return new OrderOperationIntentResponse(
                intent.getId(),
                intent.getOrderItem() != null ? intent.getOrderItem().getId() : null,
                intent.getOperationType(),
                intent.getStatus(),
                intent.getIdempotencyKey(),
                intent.getTargetProductId(),
                intent.getTargetWarehouseId(),
                intent.getTargetReservationId(),
                intent.getRequestedQuantity(),
                intent.getAttemptCount(),
                intent.getMaxAttempts(),
                intent.getNextRetryAt(),
                intent.getLastHttpStatus(),
                intent.getLastErrorCode(),
                intent.getLastErrorMessage(),
                intent.getCreatedAt(),
                intent.getUpdatedAt(),
                intent.getCompletedAt()
        );
    }

    static OrderSummaryItem toSummary(Order o, int itemCount) {
        Customer c = o.getCustomer();
        return new OrderSummaryItem(
                o.getId(),
                o.getOrderNumber(),
                c.getId(),
                c.getCustomerCode(),
                c.getFullName(),
                c.getEmail(),
                o.getWarehouseId(),
                o.getWarehouseCode(),
                o.getStatus(),
                o.getCurrency(),
                o.getSubtotalAmount(),
                o.getTaxAmount(),
                o.getShippingAmount(),
                o.getTotalAmount(),
                itemCount,
                o.getFailureReason(),
                o.getReservationExpiresAt(),
                o.getPaymentId(),
                o.getPaymentStatus(),
                o.getPaidAmount(),
                o.getRefundedAmount(),
                o.getCreatedByEmail(),
                o.getCreatedAt(),
                o.getUpdatedAt()
        );
    }

    static OrderDetailResponse toDetail(
            Order o,
            List<OrderItem> items,
            List<OrderStatusHistory> history,
            List<OrderOperationIntent> intents
    ) {
        return new OrderDetailResponse(
                o.getId(),
                o.getOrderNumber(),
                toCustomer(o.getCustomer()),
                o.getWarehouseId(),
                o.getWarehouseCode(),
                o.getStatus(),
                o.getCurrency(),
                o.getSubtotalAmount(),
                o.getTaxAmount(),
                o.getShippingAmount(),
                o.getTotalAmount(),
                o.getFailureReason(),
                o.getCancellationReason(),
                o.getNotes(),
                o.getReservationExpiresAt(),
                o.getPaymentId(),
                o.getPaymentStatus(),
                o.getPaidAmount(),
                o.getRefundedAmount(),
                o.getPaymentUpdatedAt(),
                o.getCreatedByUserId(),
                o.getCreatedByEmail(),
                o.getCorrelationId(),
                o.getCreatedAt(),
                o.getUpdatedAt(),
                items.stream().map(OrderMappers::toItem).toList(),
                history.stream().map(OrderMappers::toHistory).toList(),
                intents.stream().map(OrderMappers::toIntent).toList()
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
        Sort.Direction dir = "asc".equalsIgnoreCase(sortDir) ? Sort.Direction.ASC : Sort.Direction.DESC;
        return PageRequest.of(safePage, safeSize, Sort.by(dir, field));
    }

    static String normalizeLikePattern(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return "%" + raw.trim().toLowerCase(Locale.ROOT) + "%";
    }

    static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
