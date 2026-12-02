package com.orderflow.common.contract;

import java.time.Instant;
import java.util.List;

/**
 * Honest runtime service metadata exposed by each service's system info endpoint.
 */
public record ServiceSystemInfo(
        String serviceName,
        String displayName,
        String phase,
        String status,
        String version,
        int port,
        String javaVersion,
        List<String> activeProfiles,
        String infrastructureMode,
        List<String> capabilities,
        Instant timestamp
) {
}
