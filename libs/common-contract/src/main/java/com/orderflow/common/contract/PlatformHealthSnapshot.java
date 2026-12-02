package com.orderflow.common.contract;

import java.time.Instant;
import java.util.List;

/**
 * Aggregated live platform health response served by the API Gateway.
 */
public record PlatformHealthSnapshot(
        String gatewayStatus,
        int totalServices,
        int healthyServices,
        int degradedServices,
        int unreachableServices,
        Double averageLatencyMs,
        List<ServiceHealthSummary> services,
        String phase,
        boolean businessTelemetryAvailable,
        String note,
        Instant checkedAt
) {
}
