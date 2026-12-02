package com.orderflow.common.contract;

/**
 * Shared HTTP header, MDC logging, and API routing constants across OrderFlow services.
 */
public final class CorrelationConstants {

    public static final String CORRELATION_ID_HEADER = "X-Correlation-Id";
    public static final String CORRELATION_ID_MDC_KEY = "correlationId";
    public static final String SERVICE_NAME_MDC_KEY = "service";
    public static final String API_V1_PREFIX = "/api/v1";

    private CorrelationConstants() {
    }
}
