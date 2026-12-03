package com.orderflow.inventory.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "stock_movements")
public class StockMovement {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(name = "movement_type", nullable = false, length = 32)
    private MovementType movementType;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "warehouse_id", nullable = false)
    private Warehouse warehouse;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "related_warehouse_id")
    private Warehouse relatedWarehouse;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reservation_id")
    private StockReservation reservation;

    @Column(name = "quantity_delta", nullable = false)
    private int quantityDelta;

    @Column(name = "on_hand_after", nullable = false)
    private int onHandAfter;

    @Column(name = "reserved_after", nullable = false)
    private int reservedAfter;

    @Column(name = "available_after", nullable = false)
    private int availableAfter;

    @Column(name = "reference_code", length = 128)
    private String referenceCode;

    @Column(name = "reason", length = 500)
    private String reason;

    @Column(name = "actor_user_id", length = 64)
    private String actorUserId;

    @Column(name = "actor_email", length = 255)
    private String actorEmail;

    @Column(name = "correlation_id", length = 128)
    private String correlationId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected StockMovement() {
    }

    public StockMovement(
            MovementType movementType,
            InventoryStock stockSnapshot,
            Warehouse relatedWarehouse,
            StockReservation reservation,
            int quantityDelta,
            String referenceCode,
            String reason,
            String actorUserId,
            String actorEmail,
            String correlationId
    ) {
        this.id = UUID.randomUUID();
        this.movementType = movementType;
        this.product = stockSnapshot.getProduct();
        this.warehouse = stockSnapshot.getWarehouse();
        this.relatedWarehouse = relatedWarehouse;
        this.reservation = reservation;
        this.quantityDelta = quantityDelta;
        this.onHandAfter = stockSnapshot.getOnHandQuantity();
        this.reservedAfter = stockSnapshot.getReservedQuantity();
        this.availableAfter = stockSnapshot.getAvailableQuantity();
        this.referenceCode = referenceCode;
        this.reason = reason;
        this.actorUserId = actorUserId;
        this.actorEmail = actorEmail;
        this.correlationId = correlationId;
    }

    @PrePersist
    void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public UUID getId() { return id; }
    public MovementType getMovementType() { return movementType; }
    public Product getProduct() { return product; }
    public Warehouse getWarehouse() { return warehouse; }
    public Warehouse getRelatedWarehouse() { return relatedWarehouse; }
    public StockReservation getReservation() { return reservation; }
    public int getQuantityDelta() { return quantityDelta; }
    public int getOnHandAfter() { return onHandAfter; }
    public int getReservedAfter() { return reservedAfter; }
    public int getAvailableAfter() { return availableAfter; }
    public String getReferenceCode() { return referenceCode; }
    public String getReason() { return reason; }
    public String getActorUserId() { return actorUserId; }
    public String getActorEmail() { return actorEmail; }
    public String getCorrelationId() { return correlationId; }
    public Instant getCreatedAt() { return createdAt; }
}
