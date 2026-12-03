package com.orderflow.inventory.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderflow.inventory.config.InventoryProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.Optional;

/**
 * Versioned Redis read cache for inventory catalog and stock read projections.
 * Never used to authorize stock mutations or reservations, and degrades cleanly to PostgreSQL on Redis outages.
 */
@Service
public class InventoryCacheService {

    private static final Logger log = LoggerFactory.getLogger(InventoryCacheService.class);

    public static final String CATALOG_VERSION_KEY = "orderflow:inventory:cache:ver:catalog";
    public static final String STOCK_VERSION_KEY = "orderflow:inventory:cache:ver:stock";
    private static final String CACHE_PREFIX = "orderflow:inventory:cache:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final InventoryProperties.CacheProperties properties;

    public InventoryCacheService(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectMapper objectMapper,
            InventoryProperties inventoryProperties
    ) {
        this.redisTemplate = redisTemplateProvider.getIfAvailable();
        this.objectMapper = objectMapper;
        this.properties = inventoryProperties.getCache();
    }

    public boolean isCacheActive() {
        return properties.isEnabled() && redisTemplate != null;
    }

    public String currentCatalogVersion() {
        return readVersion(CATALOG_VERSION_KEY);
    }

    public String currentStockVersion() {
        return readVersion(STOCK_VERSION_KEY);
    }

    public long getCatalogTtlSeconds() {
        return properties.getCatalogTtlSeconds();
    }

    public long getStockTtlSeconds() {
        return properties.getStockTtlSeconds();
    }

    public <T> Optional<T> get(String subKey, TypeReference<T> typeReference) {
        if (!isCacheActive()) {
            return Optional.empty();
        }
        try {
            String raw = redisTemplate.opsForValue().get(CACHE_PREFIX + subKey);
            if (raw == null || raw.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(raw, typeReference));
        } catch (Exception ex) {
            log.warn("Inventory cache read bypassed (fallback to PostgreSQL) [key={}]: {}", subKey, ex.getMessage());
            return Optional.empty();
        }
    }

    public void put(String subKey, Object value, long ttlSeconds) {
        if (!isCacheActive() || value == null || ttlSeconds <= 0) {
            return;
        }
        try {
            String payload = objectMapper.writeValueAsString(value);
            redisTemplate.opsForValue().set(CACHE_PREFIX + subKey, payload, Duration.ofSeconds(ttlSeconds));
        } catch (Exception ex) {
            log.warn("Inventory cache write skipped during Redis degradation [key={}]: {}", subKey, ex.getMessage());
        }
    }

    public void evictCatalogAndStockAfterCommit() {
        runAfterCommit(() -> {
            bumpVersion(CATALOG_VERSION_KEY);
            bumpVersion(STOCK_VERSION_KEY);
        });
    }

    public void evictStockAfterCommit() {
        runAfterCommit(() -> bumpVersion(STOCK_VERSION_KEY));
    }

    private String readVersion(String versionKey) {
        if (!isCacheActive()) {
            return "0";
        }
        try {
            String ver = redisTemplate.opsForValue().get(versionKey);
            return (ver == null || ver.isBlank()) ? "0" : ver.trim();
        } catch (Exception ex) {
            log.warn("Unable to read cache version [key={}]: {}", versionKey, ex.getMessage());
            return "0";
        }
    }

    private void bumpVersion(String versionKey) {
        if (!isCacheActive()) {
            return;
        }
        try {
            redisTemplate.opsForValue().increment(versionKey);
        } catch (Exception ex) {
            log.warn("Unable to invalidate cache namespace [key={}]: {}", versionKey, ex.getMessage());
        }
    }

    private void runAfterCommit(Runnable action) {
        if (!isCacheActive()) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
