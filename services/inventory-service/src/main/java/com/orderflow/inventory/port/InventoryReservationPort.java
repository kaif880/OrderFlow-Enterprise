package com.orderflow.inventory.port;

import com.orderflow.inventory.dto.InventoryDtos.ActorContext;
import com.orderflow.inventory.dto.InventoryDtos.ReservationResponse;
import com.orderflow.inventory.dto.InventoryDtos.ReserveStockRequest;

import java.util.UUID;

/**
 * Contract boundary for synchronous or Saga-driven stock reservation workflows.
 * Prepared for Phase 4 Order Service integration without coupling yet to RabbitMQ orchestration.
 */
public interface InventoryReservationPort {

    ReservationResponse reserve(ReserveStockRequest request, ActorContext actor);

    ReservationResponse confirm(UUID reservationId, String reason, ActorContext actor);

    ReservationResponse release(UUID reservationId, String reason, ActorContext actor);

    ReservationResponse reverseConfirmation(UUID reservationId, String reason, ActorContext actor);

    ReservationResponse getReservation(UUID reservationId);

    ReservationResponse getReservationByIdempotencyKey(String idempotencyKey);
}
