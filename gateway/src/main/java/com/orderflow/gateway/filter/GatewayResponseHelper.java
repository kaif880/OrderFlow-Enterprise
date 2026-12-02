package com.orderflow.gateway.filter;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderflow.common.contract.ApiError;
import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.ResponseMeta;
import com.orderflow.gateway.config.GatewayPlatformProperties;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;

/**
 * Shared reactive response builder for Gateway controllers, security handlers, and error handling.
 */
@Component
public class GatewayResponseHelper {

    private static final String GATEWAY_SERVICE_ID = "api-gateway";

    private final ObjectMapper objectMapper;
    private final GatewayPlatformProperties properties;

    public GatewayResponseHelper(ObjectMapper objectMapper, GatewayPlatformProperties properties) {
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    public <T> ApiResponse<T> ok(T data, ServerWebExchange exchange) {
        return ApiResponse.ok(data, buildMeta(exchange));
    }

    public ResponseMeta buildMeta(ServerWebExchange exchange) {
        String correlationId = resolveCorrelationId(exchange);
        String path = exchange.getRequest().getURI().getPath();
        return ResponseMeta.now(correlationId, GATEWAY_SERVICE_ID, properties.getVersion(), path);
    }

    public String resolveCorrelationId(ServerWebExchange exchange) {
        Object attr = exchange.getAttribute(CorrelationConstants.CORRELATION_ID_MDC_KEY);
        if (attr instanceof String str && StringUtils.hasText(str)) {
            return str;
        }
        String header = exchange.getRequest().getHeaders().getFirst(CorrelationConstants.CORRELATION_ID_HEADER);
        return StringUtils.hasText(header) ? header.trim() : "unassigned";
    }

    public Mono<Void> writeJsonError(
            ServerWebExchange exchange,
            HttpStatus status,
            ErrorCode errorCode,
            String details
    ) {
        ServerHttpResponse response = exchange.getResponse();
        if (response.isCommitted()) {
            return Mono.empty();
        }
        String correlationId = resolveCorrelationId(exchange);
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        response.getHeaders().set(CorrelationConstants.CORRELATION_ID_HEADER, correlationId);

        ApiError error = ApiError.of(errorCode, errorCode.getDefaultMessage(), details);
        ApiResponse<Void> payload = ApiResponse.failure(error, buildMeta(exchange));

        byte[] bytes;
        try {
            bytes = objectMapper.writeValueAsBytes(payload);
        } catch (JsonProcessingException ex) {
            bytes = ("{\"success\":false,\"error\":{\"code\":\"" + errorCode.name() + "\"}}")
                    .getBytes(StandardCharsets.UTF_8);
        }

        DataBuffer buffer = response.bufferFactory().wrap(bytes);
        return response.writeWith(Mono.just(buffer));
    }
}
