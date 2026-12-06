package com.orderflow.auth.config;

import com.orderflow.common.metrics.SnapshotMeters;
import com.orderflow.common.metrics.SnapshotMeters.Reading;
import io.micrometer.core.instrument.Tags;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;

import java.util.List;
import java.util.Map;

@Configuration(proxyBeanMethods = false)
class RedisMonitoring {
    @Bean
    SnapshotMeters redisHealthMeters(ObjectProvider<RedisConnectionFactory> factories) {
        return new SnapshotMeters("redis", List.of(new Reading("orderflow.redis.up", "ping", Tags.empty())), () -> {
            RedisConnectionFactory factory = factories.getIfAvailable();
            if (factory == null) {
                return Map.of("ping", Double.NaN);
            }
            try (RedisConnection connection = factory.getConnection()) {
                return Map.of("ping", "PONG".equals(connection.ping()) ? 1.0 : 0.0);
            } catch (DataAccessException ex) {
                return Map.of("ping", 0.0);
            }
        });
    }
}
