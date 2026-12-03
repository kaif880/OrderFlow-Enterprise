package com.orderflow.order.domain;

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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "order_items")
public class OrderItem {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @Column(name = "line_number", nullable = false)
    private int lineNumber;

    @Column(name = "product_id", nullable = false)
    private UUID productId;

    @Column(name = "warehouse_id", nullable = false)
    private UUID warehouseId;

    @Column(name = "warehouse_code", nullable = false, length = 64)
    private String warehouseCode;

    @Column(name = "sku_snapshot", nullable = false, length = 64)
    private String skuSnapshot;

    @Column(name = "product_name_snapshot", nullable = false, length = 200)
    private String productNameSnapshot;

    @Column(name = "unit_price_snapshot", nullable = false, precision = 19, scale = 4)
    private BigDecimal unitPriceSnapshot;

    @Column(name = "currency_snapshot", nullable = false, length = 3)
    private String currencySnapshot;

    @Column(name = "quantity", nullable = false)
    private int quantity;

    @Column(name = "line_total_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal lineTotalAmount;

    @Column(name = "reservation_idempotency_key", nullable = false, length = 128)
    private String reservationIdempotencyKey;

    @Column(name = "reservation_id")
    private UUID reservationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "reservation_status", nullable = false, length = 32)
    private OrderItemReservationStatus reservationStatus = OrderItemReservationStatus.PENDING;

    @Column(name = "reservation_expires_at")
    private Instant reservationExpiresAt;

    @Column(name = "failure_reason", length = 500)
    private String failureReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected OrderItem() {
    }

    public OrderItem(
            UUID id,
            Order order,
            int lineNumber,
            UUID productId,
            UUID warehouseId,
            String warehouseCode,
            String skuSnapshot,
            String productNameSnapshot,
            BigDecimal unitPriceSnapshot,
            String currencySnapshot,
            int quantity,
            String reservationIdempotencyKey
    ) {
        this.id = id != null ? id : UUID.randomUUID();
        this.order = order;
        this.lineNumber = lineNumber;
        this.productId = productId;
        this.warehouseId = warehouseId;
        this.warehouseCode = warehouseCode;
        this.skuSnapshot = skuSnapshot;
        this.productNameSnapshot = productNameSnapshot;
        this.unitPriceSnapshot = unitPriceSnapshot.setScale(4, RoundingMode.HALF_UP);
        this.currencySnapshot = currencySnapshot;
        this.quantity = quantity;
        this.lineTotalAmount = this.unitPriceSnapshot.multiply(BigDecimal.valueOf(quantity)).setScale(4, RoundingMode.HALF_UP);
        this.reservationIdempotencyKey = reservationIdempotencyKey;
        this.reservationStatus = OrderItemReservationStatus.PENDING;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (id == null) {
            id = UUID.randomUUID();
        }
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public void markReserved(UUID reservationId, Instant expiresAt) {
        this.reservationId = reservationId;
        this.reservationExpiresAt = expiresAt;
        this.reservationStatus = OrderItemReservationStatus.RESERVED;
        this.failureReason = null;
    }

    public void markPendingRetry(String reason) {
        this.reservationStatus = OrderItemReservationStatus.PENDING;
        this.failureReason = reason;
    }

    public void resetForNewAttempt(String nextReservationIdempotencyKey) {
        this.reservationIdempotencyKey = nextReservationIdempotencyKey;
        this.reservationId = null;
        this.reservationExpiresAt = null;
        this.reservationStatus = OrderItemReservationStatus.PENDING;
        this.failureReason = null;
    }

    public void markFailed(String reason) {
        this.reservationStatus = OrderItemReservationStatus.FAILED;
        this.failureReason = reason;
    }

    public void markReleasePending() {
        this.reservationStatus = OrderItemReservationStatus.RELEASE_PENDING;
    }

    public void markReleased() {
        this.reservationStatus = OrderItemReservationStatus.RELEASED;
    }

    public void markExpired() {
        this.reservationStatus = OrderItemReservationStatus.EXPIRED;
    }

    public void markConfirmed() {
        this.reservationStatus = OrderItemReservationStatus.CONFIRMED;
        this.failureReason = null;
    }

    public void markReversed(String reason) {
        this.reservationStatus = OrderItemReservationStatus.REVERSED;
        this.failureReason = reason;
    }

    public void markConfirmationFailure(String reason) {
        this.failureReason = reason;
    }

    public UUID getId() { return id; }
    public Order getOrder() { return order; }
    public int getLineNumber() { return lineNumber; }
    public UUID getProductId() { return productId; }
    public UUID getWarehouseId() { return warehouseId; }
    public String getWarehouseCode() { return warehouseCode; }
    public String getSkuSnapshot() { return skuSnapshot; }
    public String getProductNameSnapshot() { return productNameSnapshot; }
    public BigDecimal getUnitPriceSnapshot() { return unitPriceSnapshot; }
    public String getCurrencySnapshot() { return currencySnapshot; }
    public int getQuantity() { return quantity; }
    public BigDecimal getLineTotalAmount() { return lineTotalAmount; }
    public String getReservationIdempotencyKey() { return reservationIdempotencyKey; }
    public UUID getReservationId() { return reservationId; }
    public OrderItemReservationStatus getReservationStatus() { return reservationStatus; }
    public Instant getReservationExpiresAt() { return reservationExpiresAt; }
    public String getFailureReason() { return failureReason; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }
}
