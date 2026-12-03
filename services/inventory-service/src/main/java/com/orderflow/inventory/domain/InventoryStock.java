package com.orderflow.inventory.domain;

import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "inventory_stock",
        uniqueConstraints = @UniqueConstraint(name = "uk_inventory_stock_product_warehouse", columnNames = {"product_id", "warehouse_id"})
)
public class InventoryStock {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "warehouse_id", nullable = false)
    private Warehouse warehouse;

    @Column(name = "on_hand_quantity", nullable = false)
    private int onHandQuantity;

    @Column(name = "reserved_quantity", nullable = false)
    private int reservedQuantity;

    @Column(name = "available_quantity", nullable = false)
    private int availableQuantity;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected InventoryStock() {
    }

    public InventoryStock(Product product, Warehouse warehouse) {
        this.id = UUID.randomUUID();
        this.product = product;
        this.warehouse = warehouse;
        this.onHandQuantity = 0;
        this.reservedQuantity = 0;
        this.availableQuantity = 0;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
        enforceInvariant();
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
        enforceInvariant();
    }

    public void receive(int quantity) {
        if (quantity <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Receive quantity must be positive");
        }
        this.onHandQuantity = Math.addExact(this.onHandQuantity, quantity);
        recalculateAvailable();
    }

    public void adjust(int delta) {
        if (delta == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Adjustment quantity change must be non-zero");
        }
        long nextOnHand = (long) this.onHandQuantity + delta;
        if (nextOnHand < 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "Adjustment would produce negative on-hand stock");
        }
        if (nextOnHand < this.reservedQuantity) {
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "Adjustment cannot reduce on-hand stock (" + nextOnHand + ") below reserved stock (" + this.reservedQuantity + ")"
            );
        }
        this.onHandQuantity = (int) nextOnHand;
        recalculateAvailable();
    }

    public void transferOut(int quantity) {
        if (quantity <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Transfer quantity must be positive");
        }
        if (this.availableQuantity < quantity) {
            throw new BusinessException(
                    ErrorCode.INSUFFICIENT_STOCK,
                    "Insufficient available stock for transfer: available=" + this.availableQuantity + ", requested=" + quantity
            );
        }
        this.onHandQuantity -= quantity;
        recalculateAvailable();
    }

    public void reserve(int quantity) {
        if (quantity <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Reservation quantity must be positive");
        }
        if (this.availableQuantity < quantity) {
            throw new BusinessException(
                    ErrorCode.INSUFFICIENT_STOCK,
                    "Insufficient available stock for reservation: available=" + this.availableQuantity + ", requested=" + quantity
            );
        }
        this.reservedQuantity = Math.addExact(this.reservedQuantity, quantity);
        recalculateAvailable();
    }

    public void confirmReservation(int quantity) {
        if (quantity <= 0 || this.reservedQuantity < quantity || this.onHandQuantity < quantity) {
            throw new BusinessException(ErrorCode.CONFLICT, "Stock state inconsistent with reservation confirmation");
        }
        this.reservedQuantity -= quantity;
        this.onHandQuantity -= quantity;
        recalculateAvailable();
    }

    public void releaseReservation(int quantity) {
        if (quantity <= 0 || this.reservedQuantity < quantity) {
            throw new BusinessException(ErrorCode.CONFLICT, "Stock state inconsistent with reservation release");
        }
        this.reservedQuantity -= quantity;
        recalculateAvailable();
    }

    public void reverseConfirmedReservation(int quantity) {
        if (quantity <= 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "Reversal quantity must be positive");
        }
        this.onHandQuantity = Math.addExact(this.onHandQuantity, quantity);
        recalculateAvailable();
    }

    private void recalculateAvailable() {
        this.availableQuantity = this.onHandQuantity - this.reservedQuantity;
        enforceInvariant();
    }

    private void enforceInvariant() {
        if (this.onHandQuantity < 0 || this.reservedQuantity < 0 || this.availableQuantity < 0
                || this.reservedQuantity > this.onHandQuantity
                || this.availableQuantity != this.onHandQuantity - this.reservedQuantity) {
            throw new BusinessException(ErrorCode.CONFLICT, "Inventory quantity invariant violated");
        }
    }

    public UUID getId() { return id; }
    public Product getProduct() { return product; }
    public Warehouse getWarehouse() { return warehouse; }
    public int getOnHandQuantity() { return onHandQuantity; }
    public int getReservedQuantity() { return reservedQuantity; }
    public int getAvailableQuantity() { return availableQuantity; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }
}
