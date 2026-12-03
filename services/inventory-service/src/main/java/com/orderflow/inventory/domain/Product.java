package com.orderflow.inventory.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
import java.util.Locale;
import java.util.UUID;

@Entity
@Table(name = "products")
public class Product {

    @Id
    private UUID id;

    @Column(name = "sku", nullable = false, unique = true, length = 64)
    private String sku;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "description", length = 2000)
    private String description;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "category_id", nullable = false)
    private ProductCategory category;

    @Column(name = "unit_price", nullable = false, precision = 19, scale = 4)
    private BigDecimal unitPrice;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency = "USD";

    @Column(name = "reorder_threshold", nullable = false)
    private int reorderThreshold = 10;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected Product() {
    }

    public Product(
            String sku,
            String name,
            String description,
            ProductCategory category,
            BigDecimal unitPrice,
            String currency,
            int reorderThreshold,
            boolean active
    ) {
        this.id = UUID.randomUUID();
        updateDetails(sku, name, description, category, unitPrice, currency, reorderThreshold, active);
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

    public void updateDetails(
            String sku,
            String name,
            String description,
            ProductCategory category,
            BigDecimal unitPrice,
            String currency,
            int reorderThreshold,
            boolean active
    ) {
        this.sku = sku.trim().toUpperCase(Locale.ROOT);
        this.name = name.trim();
        this.description = description != null ? description.trim() : null;
        this.category = category;
        this.unitPrice = unitPrice.setScale(4, RoundingMode.HALF_UP);
        this.currency = currency != null && !currency.isBlank()
                ? currency.trim().toUpperCase(Locale.ROOT)
                : "USD";
        this.reorderThreshold = reorderThreshold;
        this.active = active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public UUID getId() { return id; }
    public String getSku() { return sku; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public ProductCategory getCategory() { return category; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public String getCurrency() { return currency; }
    public int getReorderThreshold() { return reorderThreshold; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }
}
