package com.orderflow.inventory.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

@Entity
@Table(name = "warehouses")
public class Warehouse {

    @Id
    private UUID id;

    @Column(name = "code", nullable = false, unique = true, length = 64)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "region", nullable = false, length = 100)
    private String region;

    @Column(name = "city", nullable = false, length = 120)
    private String city;

    @Column(name = "country", nullable = false, length = 100)
    private String country;

    @Column(name = "address", length = 300)
    private String address;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private WarehouseStatus status = WarehouseStatus.ACTIVE;

    @Column(name = "capacity_units")
    private Integer capacityUnits;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected Warehouse() {
    }

    public Warehouse(
            String code,
            String name,
            String region,
            String city,
            String country,
            String address,
            WarehouseStatus status,
            Integer capacityUnits
    ) {
        this.id = UUID.randomUUID();
        updateDetails(code, name, region, city, country, address, status, capacityUnits);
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
            String code,
            String name,
            String region,
            String city,
            String country,
            String address,
            WarehouseStatus status,
            Integer capacityUnits
    ) {
        this.code = code.trim().toUpperCase(Locale.ROOT);
        this.name = name.trim();
        this.region = region.trim();
        this.city = city.trim();
        this.country = country.trim();
        this.address = address != null ? address.trim() : null;
        this.status = status != null ? status : WarehouseStatus.ACTIVE;
        this.capacityUnits = capacityUnits;
    }

    public void setStatus(WarehouseStatus status) {
        this.status = status;
    }

    public UUID getId() { return id; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public String getRegion() { return region; }
    public String getCity() { return city; }
    public String getCountry() { return country; }
    public String getAddress() { return address; }
    public WarehouseStatus getStatus() { return status; }
    public Integer getCapacityUnits() { return capacityUnits; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }
}
