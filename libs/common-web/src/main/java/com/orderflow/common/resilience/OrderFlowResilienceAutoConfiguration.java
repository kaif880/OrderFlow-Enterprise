package com.orderflow.common.resilience;

import com.orderflow.common.web.ApiResponseFactory;
import com.orderflow.common.web.ServiceMetadataProperties;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

/**
 * Shared Resilience4j registry configuration (CircuitBreaker + Semaphore Bulkhead)
 * and servlet telemetry controller.
 */
@AutoConfiguration
@ConditionalOnClass({CircuitBreakerRegistry.class, BulkheadRegistry.class})
public class OrderFlowResilienceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public CircuitBreakerRegistry orderFlowCircuitBreakerRegistry() {
        CircuitBreakerConfig defaultConfig = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(10)
                .minimumNumberOfCalls(5)
                .failureRateThreshold(50.0f)
                .waitDurationInOpenState(Duration.ofSeconds(15))
                .permittedNumberOfCallsInHalfOpenState(3)
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .build();
        return CircuitBreakerRegistry.of(defaultConfig);
    }

    @Bean
    @ConditionalOnMissingBean
    public BulkheadRegistry orderFlowBulkheadRegistry() {
        BulkheadConfig defaultConfig = BulkheadConfig.custom()
                .maxConcurrentCalls(20)
                .maxWaitDuration(Duration.ofMillis(200))
                .build();
        return BulkheadRegistry.of(defaultConfig);
    }

    @Bean
    @ConditionalOnMissingBean
    public DistributedJobLock distributedJobLock(ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        return new DistributedJobLock(redisTemplateProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    public ResilienceStatusController resilienceStatusController(
            CircuitBreakerRegistry circuitBreakerRegistry,
            BulkheadRegistry bulkheadRegistry,
            ServiceMetadataProperties metadataProperties,
            ApiResponseFactory responseFactory
    ) {
        return new ResilienceStatusController(
                circuitBreakerRegistry,
                bulkheadRegistry,
                metadataProperties,
                responseFactory
        );
    }
}
