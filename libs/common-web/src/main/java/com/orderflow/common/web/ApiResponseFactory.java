package com.orderflow.common.web;

import com.orderflow.common.contract.ApiError;
import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.ResponseMeta;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.MDC;
import org.springframework.util.StringUtils;

/**
 * Builds consistent {@link ApiResponse} envelopes for Servlet controllers and exception handlers.
 */
public final class ApiResponseFactory {

    private final ServiceMetadataProperties metadata;

    public ApiResponseFactory(ServiceMetadataProperties metadata) {
        this.metadata = metadata;
    }

    public <T> ApiResponse<T> ok(T data, HttpServletRequest request) {
        return ApiResponse.ok(data, buildMeta(request));
    }

    public ApiResponse<Void> failure(ApiError error, HttpServletRequest request) {
        return ApiResponse.failure(error, buildMeta(request));
    }

    public ResponseMeta buildMeta(HttpServletRequest request) {
        String correlationId = resolveCorrelationId(request);
        String path = request != null ? request.getRequestURI() : null;
        return ResponseMeta.now(correlationId, metadata.getId(), metadata.getVersion(), path);
    }

    public static String resolveCorrelationId(HttpServletRequest request) {
        String fromMdc = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);
        if (StringUtils.hasText(fromMdc)) {
            return fromMdc;
        }
        if (request != null) {
            Object attr = request.getAttribute(CorrelationConstants.CORRELATION_ID_MDC_KEY);
            if (attr instanceof String str && StringUtils.hasText(str)) {
                return str;
            }
            String header = request.getHeader(CorrelationConstants.CORRELATION_ID_HEADER);
            if (StringUtils.hasText(header)) {
                return header.trim();
            }
        }
        return "unassigned";
    }
}
