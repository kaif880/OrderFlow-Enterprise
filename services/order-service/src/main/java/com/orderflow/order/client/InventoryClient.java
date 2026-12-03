package com.orderflow.order.client;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Remote contract boundary to Inventory Service.
 */
public interface InventoryClient {

    ProductSnapshot getProduct(UUID productId);

    WarehouseSnapshot getWarehouse(UUID warehouseId);

    InventoryReservationSnapshot reserveStock(
            UUID productId,
            UUID warehouseId,
            int quantity,
            String idempotencyKey,
            String orderReference,
            Integer ttlMinutes
    );

    Optional<InventoryReservationSnapshot> findReservationByKey(String idempotencyKey);

    Optional<InventoryReservationSnapshot> getReservation(UUID reservationId);

    InventoryReservationSnapshot releaseReservation(UUID reservationId, String reason);

    InventoryReservationSnapshot confirmReservation(UUID reservationId, String reason);

    InventoryReservationSnapshot reverseConfirmation(UUID reservationId, String reason);

    record ProductSnapshot(
            UUID id,
            String sku,
            String name,
            BigDecimal unitPrice,
            String currency,
            boolean active
    ) {
    }

    record WarehouseSnapshot(
            UUID id,
            String code,
            String name,
            String status
    ) {
    }

    record InventoryReservationSnapshot(
            UUID id,
            String idempotencyKey,
            String orderReference,
            UUID productId,
            UUID warehouseId,
            int quantity,
            String status,
            Instant expiresAt
    ) {
    }
}
