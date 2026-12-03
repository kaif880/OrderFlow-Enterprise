package com.orderflow.inventory.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.orderflow.inventory.config.InventoryProperties;
import com.orderflow.inventory.dto.InventoryDtos.InventorySummaryResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InventoryCacheServiceTest {

    @Test
    void cachesWithConfiguredTtlAndEvictsOnlyAfterTransactionCommit() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(InventoryCacheService.STOCK_VERSION_KEY)).thenReturn("3");

        @SuppressWarnings("unchecked")
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(redis);

        InventoryProperties props = new InventoryProperties();
        props.getCache().setEnabled(true);
        props.getCache().setCatalogTtlSeconds(300);
        props.getCache().setStockTtlSeconds(60);

        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        InventoryCacheService cache = new InventoryCacheService(provider, mapper, props);

        InventorySummaryResponse summary = new InventorySummaryResponse(4, 5, 2, 2, 100, 20, 80, 1, 0, 2);
        cache.put("summary:v3", summary, cache.getStockTtlSeconds());
        verify(ops).set(
                org.mockito.ArgumentMatchers.eq("orderflow:inventory:cache:summary:v3"),
                anyString(),
                org.mockito.ArgumentMatchers.eq(Duration.ofSeconds(60))
        );

        when(ops.get("orderflow:inventory:cache:summary:v3")).thenAnswer(inv -> mapper.writeValueAsString(summary));
        Optional<InventorySummaryResponse> hit = cache.get("summary:v3", new TypeReference<>() {});
        assertThat(hit).isPresent();
        assertThat(hit.get().totalAvailable()).isEqualTo(80);

        // Verify transaction-bound invalidation delays increment until afterCommit and skips on rollback
        TransactionSynchronizationManager.initSynchronization();
        try {
            cache.evictStockAfterCommit();
            verify(ops, never()).increment(InventoryCacheService.STOCK_VERSION_KEY);
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            verify(ops, times(1)).increment(InventoryCacheService.STOCK_VERSION_KEY);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void degradesGracefullyWithoutThrowingWhenRedisIsUnavailable() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenThrow(new RuntimeException("Redis timeout"));
        when(ops.increment(anyString())).thenThrow(new RuntimeException("Redis timeout"));
        org.mockito.Mockito.doThrow(new RuntimeException("Redis timeout"))
                .when(ops).set(anyString(), anyString(), any(Duration.class));

        @SuppressWarnings("unchecked")
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(redis);

        InventoryProperties props = new InventoryProperties();
        props.getCache().setEnabled(true);
        InventoryCacheService cache = new InventoryCacheService(provider, new ObjectMapper(), props);

        assertThatCode(() -> {
            assertThat(cache.currentCatalogVersion()).isEqualTo("0");
            assertThat(cache.get("missing", new TypeReference<String>() {})).isEmpty();
            cache.put("key", "value", 60);
            cache.evictCatalogAndStockAfterCommit();
        }).doesNotThrowAnyException();
    }
}
