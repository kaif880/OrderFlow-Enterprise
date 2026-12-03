package com.orderflow.inventory.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "orderflow.inventory")
public class InventoryProperties {

    private ReservationProperties reservation = new ReservationProperties();
    private CacheProperties cache = new CacheProperties();

    public ReservationProperties getReservation() {
        return reservation;
    }

    public void setReservation(ReservationProperties reservation) {
        this.reservation = reservation;
    }

    public CacheProperties getCache() {
        return cache;
    }

    public void setCache(CacheProperties cache) {
        this.cache = cache;
    }

    public static class ReservationProperties {
        private int defaultTtlMinutes = 15;
        private int maxTtlMinutes = 1440;
        private boolean expirationJobEnabled = true;
        private long expirationIntervalMs = 60000;
        private int expirationBatchSize = 100;

        public int getDefaultTtlMinutes() { return defaultTtlMinutes; }
        public void setDefaultTtlMinutes(int defaultTtlMinutes) { this.defaultTtlMinutes = defaultTtlMinutes; }
        public int getMaxTtlMinutes() { return maxTtlMinutes; }
        public void setMaxTtlMinutes(int maxTtlMinutes) { this.maxTtlMinutes = maxTtlMinutes; }
        public boolean isExpirationJobEnabled() { return expirationJobEnabled; }
        public void setExpirationJobEnabled(boolean expirationJobEnabled) { this.expirationJobEnabled = expirationJobEnabled; }
        public long getExpirationIntervalMs() { return expirationIntervalMs; }
        public void setExpirationIntervalMs(long expirationIntervalMs) { this.expirationIntervalMs = expirationIntervalMs; }
        public int getExpirationBatchSize() { return expirationBatchSize; }
        public void setExpirationBatchSize(int expirationBatchSize) { this.expirationBatchSize = expirationBatchSize; }
    }

    public static class CacheProperties {
        private boolean enabled = true;
        private long catalogTtlSeconds = 300;
        private long stockTtlSeconds = 60;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public long getCatalogTtlSeconds() { return catalogTtlSeconds; }
        public void setCatalogTtlSeconds(long catalogTtlSeconds) { this.catalogTtlSeconds = catalogTtlSeconds; }
        public long getStockTtlSeconds() { return stockTtlSeconds; }
        public void setStockTtlSeconds(long stockTtlSeconds) { this.stockTtlSeconds = stockTtlSeconds; }
    }
}
