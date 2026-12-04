package com.orderflow.gateway.controller;

import com.orderflow.common.contract.ApiError;
import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.gateway.filter.GatewayResponseHelper;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Controlled HTTP 503 fallback responses when a downstream circuit breaker opens or a route times out.
 * Never fabricates synthetic success payloads during outages.
 */
@RestController
@RequestMapping("/fallback")
public class GatewayFallbackController {

    private final GatewayResponseHelper responseHelper;

    public GatewayFallbackController(GatewayResponseHelper responseHelper) {
        this.responseHelper = responseHelper;
    }

    @RequestMapping("/{serviceName}")
    public Mono<ResponseEntity<ApiResponse<Void>>> serviceFallback(
            @PathVariable String serviceName,
            ServerWebExchange exchange
    ) {
        String safeService = serviceName.replaceAll("[^a-zA-Z0-9_-]", "");
        ApiError error = ApiError.of(
                ErrorCode.DOWNSTREAM_UNAVAILABLE,
                "Downstream service unavailable",
                "Service '" + safeService + "' is temporarily unavailable or its gateway circuit breaker is open."
        );
        ApiResponse<Void> body = ApiResponse.failure(error, responseHelper.buildMeta(exchange));
        return Mono.just(ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(body));
    }
}
