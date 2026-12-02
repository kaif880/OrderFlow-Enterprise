package com.orderflow.common.contract;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * Metadata attached to every HTTP response for observability and tracing.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ResponseMeta(
        Instant timestamp,
        String correlationId,
        String service,
        String version,
        String path
) {
    public static ResponseMeta now(String correlationId, String service, String version, String path) {
        return new ResponseMeta(Instant.now(), correlationId, service, version, path);
    }
}
