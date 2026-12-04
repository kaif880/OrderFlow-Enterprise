package com.orderflow.common.contract;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Shared Resilience4j telemetry and cross-service incident reporting contracts.
 */
public final class ResilienceDtos {

    private ResilienceDtos() {
    }

    public record CircuitBreakerSnapshot(
            String service,
            String name,
            String state,
            float failureRate,
            float slowCallRate,
            int bufferedCalls,
            int failedCalls,
            long notPermittedCalls
    ) {
    }

    public record BulkheadSnapshot(
            String service,
            String name,
            int availableConcurrentCalls,
            int maxAllowedConcurrentCalls
    ) {
    }

    public record ServiceResilienceSnapshot(
            String serviceId,
            List<CircuitBreakerSnapshot> circuitBreakers,
            List<BulkheadSnapshot> bulkheads,
            Instant checkedAt
    ) {
    }

    public record PlatformResilienceSnapshot(
            String gatewayStatus,
            Instant checkedAt,
            List<ServiceHealthSummary> services,
            List<CircuitBreakerSnapshot> circuitBreakers,
            List<BulkheadSnapshot> bulkheads
    ) {
    }

    public record InternalIncidentReportRequest(
            String failureCategory,
            String severity,
            String affectedService,
            String dedupKey,
            String correlationId,
            UUID sagaId,
            UUID orderId,
            UUID recordId,
            UUID eventId,
            int retryCount,
            String title,
            String error
    ) {
    }
}
