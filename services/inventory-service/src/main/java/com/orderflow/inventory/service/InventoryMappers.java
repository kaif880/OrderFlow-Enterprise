package com.orderflow.inventory.service;

import com.orderflow.common.contract.PageResponse;
import com.orderflow.inventory.domain.InventoryStock;
import com.orderflow.inventory.domain.Product;
import com.orderflow.inventory.domain.ProductCategory;
import com.orderflow.inventory.domain.StockMovement;
import com.orderflow.inventory.domain.StockReservation;
import com.orderflow.inventory.domain.Warehouse;
import com.orderflow.inventory.dto.InventoryDtos.CategoryResponse;
import com.orderflow.inventory.dto.InventoryDtos.InventoryStockResponse;
import com.orderflow.inventory.dto.InventoryDtos.ProductResponse;
import com.orderflow.inventory.dto.InventoryDtos.ReservationResponse;
import com.orderflow.inventory.dto.InventoryDtos.StockMovementResponse;
import com.orderflow.inventory.dto.InventoryDtos.WarehouseResponse;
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

final class InventoryMappers {

    private InventoryMappers() {
    }

    static CategoryResponse toCategory(ProductCategory c) {
        return new CategoryResponse(
                c.getId(),
                c.getCode(),
                c.getName(),
                c.getDescription(),
                c.isActive(),
                c.getCreatedAt(),
                c.getUpdatedAt()
        );
    }

    static ProductResponse toProduct(Product p) {
        return new ProductResponse(
                p.getId(),
                p.getSku(),
                p.getName(),
                p.getDescription(),
                p.getCategory().getId(),
                p.getCategory().getCode(),
                p.getCategory().getName(),
                p.getUnitPrice(),
                p.getCurrency(),
                p.getReorderThreshold(),
                p.isActive(),
                p.getCreatedAt(),
                p.getUpdatedAt()
        );
    }

    static WarehouseResponse toWarehouse(Warehouse w, long totalOnHand, long activeReservations) {
        return new WarehouseResponse(
                w.getId(),
                w.getCode(),
                w.getName(),
                w.getRegion(),
                w.getCity(),
                w.getCountry(),
                w.getAddress(),
                w.getStatus(),
                w.getCapacityUnits(),
                totalOnHand,
                activeReservations,
                w.getCreatedAt(),
                w.getUpdatedAt()
        );
    }

    static InventoryStockResponse toStock(InventoryStock s) {
        int available = s.getAvailableQuantity();
        int threshold = s.getProduct().getReorderThreshold();
        return new InventoryStockResponse(
                s.getId(),
                s.getProduct().getId(),
                s.getProduct().getSku(),
                s.getProduct().getName(),
                s.getProduct().getCategory().getName(),
                s.getProduct().isActive(),
                s.getProduct().getUnitPrice(),
                s.getProduct().getCurrency(),
                threshold,
                s.getWarehouse().getId(),
                s.getWarehouse().getCode(),
                s.getWarehouse().getName(),
                s.getWarehouse().getStatus(),
                s.getOnHandQuantity(),
                s.getReservedQuantity(),
                available,
                available > 0 && available <= threshold,
                available == 0,
                s.getUpdatedAt()
        );
    }

    static ReservationResponse toReservation(StockReservation r) {
        return new ReservationResponse(
                r.getId(),
                r.getIdempotencyKey(),
                r.getOrderReference(),
                r.getProduct().getId(),
                r.getProduct().getSku(),
                r.getProduct().getName(),
                r.getWarehouse().getId(),
                r.getWarehouse().getCode(),
                r.getWarehouse().getName(),
                r.getQuantity(),
                r.getStatus(),
                r.getExpiresAt(),
                r.getConfirmedAt(),
                r.getReleasedAt(),
                r.getExpiredAt(),
                r.getReversedAt(),
                r.getCreatedBy(),
                r.getCreatedAt(),
                r.getUpdatedAt()
        );
    }

    static StockMovementResponse toMovement(StockMovement m) {
        return new StockMovementResponse(
                m.getId(),
                m.getMovementType(),
                m.getProduct().getId(),
                m.getProduct().getSku(),
                m.getProduct().getName(),
                m.getWarehouse().getId(),
                m.getWarehouse().getCode(),
                m.getRelatedWarehouse() != null ? m.getRelatedWarehouse().getId() : null,
                m.getRelatedWarehouse() != null ? m.getRelatedWarehouse().getCode() : null,
                m.getReservation() != null ? m.getReservation().getId() : null,
                m.getQuantityDelta(),
                m.getOnHandAfter(),
                m.getReservedAfter(),
                m.getAvailableAfter(),
                m.getReferenceCode(),
                m.getReason(),
                m.getActorUserId(),
                m.getActorEmail(),
                m.getCorrelationId(),
                m.getCreatedAt()
        );
    }

    static <E, D> PageResponse<D> toPage(Page<E> page, Function<E, D> mapper) {
        List<D> items = page.getContent().stream().map(mapper).toList();
        return PageResponse.of(
                items,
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

    static String normalizeLikePattern(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return "%" + raw.trim().toLowerCase(Locale.ROOT) + "%";
    }

    static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
