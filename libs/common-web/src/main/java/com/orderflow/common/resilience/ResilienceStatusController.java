package com.orderflow.common.resilience;

import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.ResilienceDtos.BulkheadSnapshot;
import com.orderflow.common.contract.ResilienceDtos.CircuitBreakerSnapshot;
import com.orderflow.common.contract.ResilienceDtos.ServiceResilienceSnapshot;
import com.orderflow.common.web.ApiResponseFactory;
import com.orderflow.common.web.ServiceMetadataProperties;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/**
 * Exposes live Resilience4j circuit breaker and bulkhead states for gateway telemetry.
 */
@RestController
@RequestMapping(CorrelationConstants.API_V1_PREFIX + "/system")
public class ResilienceStatusController {

    private final CircuitBreakerRegistry circuitBreakerRegistry;
    private final BulkheadRegistry bulkheadRegistry;
    private final ServiceMetadataProperties metadataProperties;
    private final ApiResponseFactory responseFactory;

    public ResilienceStatusController(
            CircuitBreakerRegistry circuitBreakerRegistry,
            BulkheadRegistry bulkheadRegistry,
            ServiceMetadataProperties metadataProperties,
            ApiResponseFactory responseFactory
    ) {
        this.circuitBreakerRegistry = circuitBreakerRegistry;
        this.bulkheadRegistry = bulkheadRegistry;
        this.metadataProperties = metadataProperties;
        this.responseFactory = responseFactory;
    }

    @GetMapping("/resilience")
    public ApiResponse<ServiceResilienceSnapshot> getResilienceStatus(HttpServletRequest request) {
        String serviceId = metadataProperties.getId() != null ? metadataProperties.getId() : "service";
        List<CircuitBreakerSnapshot> cbs = circuitBreakerRegistry.getAllCircuitBreakers().stream()
                .map(cb -> toCbSnapshot(serviceId, cb))
                .toList();
        List<BulkheadSnapshot> bhs = bulkheadRegistry.getAllBulkheads().stream()
                .map(bh -> toBhSnapshot(serviceId, bh))
                .toList();
        return responseFactory.ok(new ServiceResilienceSnapshot(serviceId, cbs, bhs, Instant.now()), request);
    }

    private static CircuitBreakerSnapshot toCbSnapshot(String serviceId, CircuitBreaker cb) {
        CircuitBreaker.Metrics metrics = cb.getMetrics();
        return new CircuitBreakerSnapshot(
                serviceId,
                cb.getName(),
                cb.getState().name(),
                metrics.getFailureRate(),
                metrics.getSlowCallRate(),
                metrics.getNumberOfBufferedCalls(),
                metrics.getNumberOfFailedCalls(),
                metrics.getNumberOfNotPermittedCalls()
        );
    }

    private static BulkheadSnapshot toBhSnapshot(String serviceId, Bulkhead bh) {
        Bulkhead.Metrics metrics = bh.getMetrics();
        return new BulkheadSnapshot(
                serviceId,
                bh.getName(),
                metrics.getAvailableConcurrentCalls(),
                metrics.getMaxAllowedConcurrentCalls()
        );
    }
}
