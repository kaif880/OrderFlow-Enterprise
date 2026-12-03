package com.orderflow.inventory.dto;

import com.orderflow.inventory.domain.AdjustmentOperationType;
import com.orderflow.inventory.domain.MovementType;
import com.orderflow.inventory.domain.ReservationStatus;
import com.orderflow.inventory.domain.WarehouseStatus;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class InventoryDtos {

    private InventoryDtos() {
    }

    public record ActorContext(String userId, String email) {
    }

    public record UpsertCategoryRequest(
            @NotBlank @Size(min = 2, max = 64) String code,
            @NotBlank @Size(min = 2, max = 120) String name,
            @Size(max = 500) String description,
            Boolean active
    ) {
    }

    public record CategoryResponse(
            UUID id,
            String code,
            String name,
            String description,
            boolean active,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record UpsertProductRequest(
            @NotBlank @Size(min = 2, max = 64) String sku,
            @NotBlank @Size(min = 2, max = 200) String name,
            @Size(max = 2000) String description,
            @NotNull UUID categoryId,
            @NotNull @DecimalMin(value = "0.00", inclusive = true) BigDecimal unitPrice,
            @Size(min = 3, max = 3) String currency,
            @Min(0) Integer reorderThreshold,
            Boolean active
    ) {
    }

    public record ProductResponse(
            UUID id,
            String sku,
            String name,
            String description,
            UUID categoryId,
            String categoryCode,
            String categoryName,
            BigDecimal unitPrice,
            String currency,
            int reorderThreshold,
            boolean active,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record UpsertWarehouseRequest(
            @NotBlank @Size(min = 2, max = 64) String code,
            @NotBlank @Size(min = 2, max = 200) String name,
            @NotBlank @Size(min = 2, max = 100) String region,
            @NotBlank @Size(min = 2, max = 120) String city,
            @NotBlank @Size(min = 2, max = 100) String country,
            @Size(max = 300) String address,
            WarehouseStatus status,
            @Positive Integer capacityUnits
    ) {
    }

    public record UpdateWarehouseStatusRequest(
            @NotNull WarehouseStatus status
    ) {
    }

    public record WarehouseResponse(
            UUID id,
            String code,
            String name,
            String region,
            String city,
            String country,
            String address,
            WarehouseStatus status,
            Integer capacityUnits,
            long totalOnHandUnits,
            long activeReservationCount,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record ReceiveStockRequest(
            @NotNull UUID productId,
            @NotNull UUID warehouseId,
            @Positive int quantity,
            @NotBlank @Size(max = 500) String reason,
            @Size(max = 128) String referenceCode,
            @Size(max = 128) String idempotencyKey
    ) {
    }

    public record AdjustStockRequest(
            @NotNull UUID productId,
            @NotNull UUID warehouseId,
            @NotNull Integer quantityDelta,
            @NotBlank @Size(max = 500) String reason,
            @Size(max = 128) String referenceCode,
            @Size(max = 128) String idempotencyKey
    ) {
    }

    public record TransferStockRequest(
            @NotNull UUID productId,
            @NotNull UUID sourceWarehouseId,
            @NotNull UUID targetWarehouseId,
            @Positive int quantity,
            @NotBlank @Size(max = 500) String reason,
            @Size(max = 128) String referenceCode,
            @Size(max = 128) String idempotencyKey
    ) {
    }

    public record StockTransferResponse(
            InventoryStockResponse sourceStock,
            InventoryStockResponse targetStock,
            AdjustmentOperationType operationType,
            int transferredQuantity,
            String referenceCode,
            Instant occurredAt
    ) {
    }

    public record InventoryStockResponse(
            UUID id,
            UUID productId,
            String sku,
            String productName,
            String categoryName,
            boolean productActive,
            BigDecimal unitPrice,
            String currency,
            int reorderThreshold,
            UUID warehouseId,
            String warehouseCode,
            String warehouseName,
            WarehouseStatus warehouseStatus,
            int onHandQuantity,
            int reservedQuantity,
            int availableQuantity,
            boolean lowStock,
            boolean outOfStock,
            Instant updatedAt
    ) {
    }

    public record ReserveStockRequest(
            @NotNull UUID productId,
            @NotNull UUID warehouseId,
            @Positive int quantity,
            @NotBlank @Size(max = 128) String idempotencyKey,
            @Size(max = 128) String orderReference,
            @Min(1) @Max(1440) Integer ttlMinutes
    ) {
    }

    public record ReservationActionRequest(
            @Size(max = 500) String reason
    ) {
    }

    public record ReservationResponse(
            UUID id,
            String idempotencyKey,
            String orderReference,
            UUID productId,
            String sku,
            String productName,
            UUID warehouseId,
            String warehouseCode,
            String warehouseName,
            int quantity,
            ReservationStatus status,
            Instant expiresAt,
            Instant confirmedAt,
            Instant releasedAt,
            Instant expiredAt,
            Instant reversedAt,
            String createdBy,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record StockMovementResponse(
            UUID id,
            MovementType movementType,
            UUID productId,
            String sku,
            String productName,
            UUID warehouseId,
            String warehouseCode,
            UUID relatedWarehouseId,
            String relatedWarehouseCode,
            UUID reservationId,
            int quantityDelta,
            int onHandAfter,
            int reservedAfter,
            int availableAfter,
            String referenceCode,
            String reason,
            String actorUserId,
            String actorEmail,
            String correlationId,
            Instant createdAt
    ) {
    }

    public record InventorySummaryResponse(
            long activeProducts,
            long totalProducts,
            long activeWarehouses,
            long totalWarehouses,
            long totalOnHand,
            long totalReserved,
            long totalAvailable,
            long lowStockProducts,
            long outOfStockProducts,
            long activeReservations
    ) {
    }

    public record ExpirationSweepResponse(
            int expiredCount,
            Instant sweptAt
    ) {
    }
}
