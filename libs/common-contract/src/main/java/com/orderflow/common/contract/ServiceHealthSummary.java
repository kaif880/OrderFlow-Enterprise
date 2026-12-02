package com.orderflow.common.contract;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Live probe status for an individual downstream OrderFlow service.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ServiceHealthSummary(
        String serviceId,
        String displayName,
        int port,
        String baseUrl,
        String status,
        Integer httpStatus,
        Long latencyMs,
        List<String> activeProfiles,
        String infrastructureMode,
        Map<String, String> components,
        String error,
        Instant checkedAt
) {
}
