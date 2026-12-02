package com.orderflow.gateway.exception;

import com.orderflow.common.contract.ErrorCode;
import com.orderflow.gateway.filter.GatewayResponseHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.ConnectException;
import java.util.concurrent.TimeoutException;

/**
 * Handles reactive gateway routing failures (such as offline downstream services) with canonical JSON envelopes.
 */
@Component
@Order(-2)
public class GatewayExceptionHandler implements ErrorWebExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GatewayExceptionHandler.class);

    private final GatewayResponseHelper responseHelper;

    public GatewayExceptionHandler(GatewayResponseHelper responseHelper) {
        this.responseHelper = responseHelper;
    }

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        String path = exchange.getRequest().getURI().getPath();

        if (isConnectionFailure(ex)) {
            log.warn("Downstream connection failure on path={}: {}", path, ex.getMessage());
            return responseHelper.writeJsonError(
                    exchange,
                    HttpStatus.SERVICE_UNAVAILABLE,
                    ErrorCode.DOWNSTREAM_UNAVAILABLE,
                    "Target microservice is currently offline or unreachable"
            );
        }

        if (ex instanceof ResponseStatusException statusEx) {
            HttpStatus status = HttpStatus.resolve(statusEx.getStatusCode().value());
            if (status == HttpStatus.NOT_FOUND) {
                return responseHelper.writeJsonError(
                        exchange,
                        HttpStatus.NOT_FOUND,
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Route " + path + " is not registered in Phase 1"
                );
            }
            if (status != null && status.is5xxServerError()) {
                log.error("Gateway upstream error [status={}, path={}]", status.value(), path, ex);
                return responseHelper.writeJsonError(
                        exchange,
                        status,
                        ErrorCode.DOWNSTREAM_UNAVAILABLE,
                        "Upstream error encountered while routing request"
                );
            }
        }

        log.error("Unhandled Gateway error on path={}", path, ex);
        return responseHelper.writeJsonError(
                exchange,
                HttpStatus.INTERNAL_SERVER_ERROR,
                ErrorCode.INTERNAL_ERROR,
                null
        );
    }

    private boolean isConnectionFailure(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof ConnectException || cursor instanceof TimeoutException) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }
}
