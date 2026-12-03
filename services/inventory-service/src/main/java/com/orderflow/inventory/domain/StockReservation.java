package com.orderflow.inventory.domain;

import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "stock_reservations")
public class StockReservation {

    @Id
    private UUID id;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 128)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Column(name = "order_reference", length = 128)
    private String orderReference;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "warehouse_id", nullable = false)
    private Warehouse warehouse;

    @Column(name = "quantity", nullable = false)
    private int quantity;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private ReservationStatus status = ReservationStatus.RESERVED;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "released_at")
    private Instant releasedAt;

    @Column(name = "expired_at")
    private Instant expiredAt;

    @Column(name = "reversed_at")
    private Instant reversedAt;

    @Column(name = "created_by", length = 255)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected StockReservation() {
    }

    public StockReservation(
            String idempotencyKey,
            String requestHash,
            String orderReference,
            Product product,
            Warehouse warehouse,
            int quantity,
            Instant expiresAt,
            String createdBy
    ) {
        this.id = UUID.randomUUID();
        this.idempotencyKey = idempotencyKey.trim();
        this.requestHash = requestHash;
        this.orderReference = orderReference != null && !orderReference.isBlank() ? orderReference.trim() : null;
        this.product = product;
        this.warehouse = warehouse;
        this.quantity = quantity;
        this.status = ReservationStatus.RESERVED;
        this.expiresAt = expiresAt;
        this.createdBy = createdBy;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public void markConfirmed(Instant now) {
        if (this.status != ReservationStatus.RESERVED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Cannot confirm reservation in status " + this.status);
        }
        this.status = ReservationStatus.CONFIRMED;
        this.confirmedAt = now;
    }

    public void markReleased(Instant now) {
        if (this.status != ReservationStatus.RESERVED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Cannot release reservation in status " + this.status);
        }
        this.status = ReservationStatus.RELEASED;
        this.releasedAt = now;
    }

    public void markExpired(Instant now) {
        if (this.status != ReservationStatus.RESERVED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Cannot expire reservation in status " + this.status);
        }
        this.status = ReservationStatus.EXPIRED;
        this.expiredAt = now;
    }

    public void markReversed(Instant now) {
        if (this.status != ReservationStatus.CONFIRMED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Cannot reverse confirmation for reservation in status " + this.status);
        }
        this.status = ReservationStatus.REVERSED;
        this.reversedAt = now;
    }

    public UUID getId() { return id; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getRequestHash() { return requestHash; }
    public String getOrderReference() { return orderReference; }
    public Product getProduct() { return product; }
    public Warehouse getWarehouse() { return warehouse; }
    public int getQuantity() { return quantity; }
    public ReservationStatus getStatus() { return status; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getConfirmedAt() { return confirmedAt; }
    public Instant getReleasedAt() { return releasedAt; }
    public Instant getExpiredAt() { return expiredAt; }
    public Instant getReversedAt() { return reversedAt; }
    public String getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }
}
