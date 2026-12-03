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
@Table(name = "inventory_adjustments")
public class InventoryAdjustment {

    @Id
    private UUID id;

    @Column(name = "idempotency_key", unique = true, length = 128)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "operation_type", nullable = false, length = 32)
    private AdjustmentOperationType operationType;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "warehouse_id", nullable = false)
    private Warehouse warehouse;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "target_warehouse_id")
    private Warehouse targetWarehouse;

    @Column(name = "quantity_change", nullable = false)
    private int quantityChange;

    @Column(name = "previous_on_hand", nullable = false)
    private int previousOnHand;

    @Column(name = "new_on_hand", nullable = false)
    private int newOnHand;

    @Column(name = "reason", nullable = false, length = 500)
    private String reason;

    @Column(name = "reference_code", length = 128)
    private String referenceCode;

    @Column(name = "actor_user_id", length = 64)
    private String actorUserId;

    @Column(name = "actor_email", length = 255)
    private String actorEmail;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected InventoryAdjustment() {
    }

    public InventoryAdjustment(
            String idempotencyKey,
            AdjustmentOperationType operationType,
            Product product,
            Warehouse warehouse,
            Warehouse targetWarehouse,
            int quantityChange,
            int previousOnHand,
            int newOnHand,
            String reason,
            String referenceCode,
            String actorUserId,
            String actorEmail
    ) {
        this.id = UUID.randomUUID();
        this.idempotencyKey = idempotencyKey != null && !idempotencyKey.isBlank() ? idempotencyKey.trim() : null;
        this.operationType = operationType;
        this.product = product;
        this.warehouse = warehouse;
        this.targetWarehouse = targetWarehouse;
        this.quantityChange = quantityChange;
        this.previousOnHand = previousOnHand;
        this.newOnHand = newOnHand;
        this.reason = reason.trim();
        this.referenceCode = referenceCode != null && !referenceCode.isBlank() ? referenceCode.trim() : null;
        this.actorUserId = actorUserId;
        this.actorEmail = actorEmail;
    }

    @PrePersist
    void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public UUID getId() { return id; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public AdjustmentOperationType getOperationType() { return operationType; }
    public Product getProduct() { return product; }
    public Warehouse getWarehouse() { return warehouse; }
    public Warehouse getTargetWarehouse() { return targetWarehouse; }
    public int getQuantityChange() { return quantityChange; }
    public int getPreviousOnHand() { return previousOnHand; }
    public int getNewOnHand() { return newOnHand; }
    public String getReason() { return reason; }
    public String getReferenceCode() { return referenceCode; }
    public String getActorUserId() { return actorUserId; }
    public String getActorEmail() { return actorEmail; }
    public Instant getCreatedAt() { return createdAt; }
}
