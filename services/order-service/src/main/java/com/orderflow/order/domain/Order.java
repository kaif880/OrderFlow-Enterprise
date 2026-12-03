package com.orderflow.order.domain;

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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "orders")
public class Order {

    @Id
    private UUID id;

    @Column(name = "order_number", nullable = false, length = 64)
    private String orderNumber;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false)
    private Customer customer;

    @Column(name = "warehouse_id", nullable = false)
    private UUID warehouseId;

    @Column(name = "warehouse_code", nullable = false, length = 64)
    private String warehouseCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private OrderStatus status = OrderStatus.CREATED;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency = "USD";

    @Column(name = "subtotal_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal subtotalAmount;

    @Column(name = "tax_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal taxAmount;

    @Column(name = "shipping_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal shippingAmount;

    @Column(name = "total_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal totalAmount;

    @Column(name = "failure_reason", length = 1000)
    private String failureReason;

    @Column(name = "cancellation_reason", length = 500)
    private String cancellationReason;

    @Column(name = "notes", length = 1000)
    private String notes;

    @Column(name = "reservation_expires_at")
    private Instant reservationExpiresAt;

    @Column(name = "created_by_user_id", length = 64)
    private String createdByUserId;

    @Column(name = "created_by_email", length = 255)
    private String createdByEmail;

    @Column(name = "correlation_id", length = 128)
    private String correlationId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected Order() {
    }

    public Order(
            UUID id,
            String orderNumber,
            Customer customer,
            UUID warehouseId,
            String warehouseCode,
            String currency,
            BigDecimal subtotalAmount,
            BigDecimal taxAmount,
            BigDecimal shippingAmount,
            String notes,
            String createdByUserId,
            String createdByEmail,
            String correlationId
    ) {
        this.id = id != null ? id : UUID.randomUUID();
        this.orderNumber = orderNumber;
        this.customer = customer;
        this.warehouseId = warehouseId;
        this.warehouseCode = warehouseCode;
        this.status = OrderStatus.CREATED;
        this.currency = currency;
        this.subtotalAmount = normalizeMoney(subtotalAmount);
        this.taxAmount = normalizeMoney(taxAmount);
        this.shippingAmount = normalizeMoney(shippingAmount);
        this.totalAmount = normalizeMoney(this.subtotalAmount.add(this.taxAmount).add(this.shippingAmount));
        this.notes = notes;
        this.createdByUserId = createdByUserId;
        this.createdByEmail = createdByEmail;
        this.correlationId = correlationId;
        enforceMoneyInvariant();
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (id == null) {
            id = UUID.randomUUID();
        }
        createdAt = now;
        updatedAt = now;
        enforceMoneyInvariant();
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
        enforceMoneyInvariant();
    }

    /**
     * Enforces valid order state machine transitions and updates status metadata.
     */
    public OrderStatus transitionTo(OrderStatus next, String reason) {
        if (!status.canTransitionTo(next)) {
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "Invalid order state transition from " + status + " to " + next
            );
        }
        OrderStatus previous = status;
        status = next;
        if (next == OrderStatus.INVENTORY_FAILED) {
            failureReason = truncate(reason, 1000);
        } else if (next == OrderStatus.INVENTORY_PENDING || next == OrderStatus.AWAITING_PAYMENT || next == OrderStatus.INVENTORY_RESERVED) {
            failureReason = null;
        }
        if (next == OrderStatus.CANCELLED && reason != null && !reason.isBlank()) {
            cancellationReason = truncate(reason, 500);
            reservationExpiresAt = null;
        }
        if (next == OrderStatus.CANCELLATION_PENDING && reason != null && !reason.isBlank()) {
            cancellationReason = truncate(reason, 500);
        }
        if (next == OrderStatus.EXPIRED || next == OrderStatus.INVENTORY_FAILED) {
            reservationExpiresAt = null;
        }
        return previous;
    }

    public void updateReservationExpiresAt(Instant expiresAt) {
        this.reservationExpiresAt = expiresAt;
    }

    private void enforceMoneyInvariant() {
        if (subtotalAmount.signum() < 0 || taxAmount.signum() < 0 || shippingAmount.signum() < 0 || totalAmount.signum() < 0) {
            throw new IllegalStateException("Order monetary values must be non-negative");
        }
        if (subtotalAmount.add(taxAmount).add(shippingAmount).compareTo(totalAmount) != 0) {
            throw new IllegalStateException("Order monetary invariant violated: total != subtotal + tax + shipping");
        }
    }

    private static BigDecimal normalizeMoney(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(4, RoundingMode.HALF_UP);
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        String trimmed = s.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    public UUID getId() { return id; }
    public String getOrderNumber() { return orderNumber; }
    public Customer getCustomer() { return customer; }
    public UUID getWarehouseId() { return warehouseId; }
    public String getWarehouseCode() { return warehouseCode; }
    public OrderStatus getStatus() { return status; }
    public String getCurrency() { return currency; }
    public BigDecimal getSubtotalAmount() { return subtotalAmount; }
    public BigDecimal getTaxAmount() { return taxAmount; }
    public BigDecimal getShippingAmount() { return shippingAmount; }
    public BigDecimal getTotalAmount() { return totalAmount; }
    public String getFailureReason() { return failureReason; }
    public String getCancellationReason() { return cancellationReason; }
    public String getNotes() { return notes; }
    public Instant getReservationExpiresAt() { return reservationExpiresAt; }
    public String getCreatedByUserId() { return createdByUserId; }
    public String getCreatedByEmail() { return createdByEmail; }
    public String getCorrelationId() { return correlationId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }
}
