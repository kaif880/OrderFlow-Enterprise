package com.orderflow.gateway.controller;

import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.PlatformHealthSnapshot;
import com.orderflow.common.contract.ResilienceDtos.PlatformResilienceSnapshot;
import com.orderflow.common.contract.ServiceSystemInfo;
import com.orderflow.gateway.config.GatewayPlatformProperties;
import com.orderflow.gateway.filter.GatewayResponseHelper;
import com.orderflow.gateway.service.PlatformHealthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.boot.autoconfigure.web.ServerProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

/**
 * Gateway operational endpoints for Phase 1 service metadata and live service health aggregation.
 */
@RestController
@RequestMapping(CorrelationConstants.API_V1_PREFIX)
@Tag(name = "Gateway Platform", description = "API Gateway runtime metadata and downstream service health probe aggregation")
public class PlatformController {

    private final GatewayPlatformProperties properties;
    private final Environment environment;
    private final ServerProperties serverProperties;
    private final GatewayResponseHelper responseHelper;
    private final PlatformHealthService platformHealthService;

    public PlatformController(
            GatewayPlatformProperties properties,
            Environment environment,
            ServerProperties serverProperties,
            GatewayResponseHelper responseHelper,
            PlatformHealthService platformHealthService
    ) {
        this.properties = properties;
        this.environment = environment;
        this.serverProperties = serverProperties;
        this.responseHelper = responseHelper;
        this.platformHealthService = platformHealthService;
    }

    @GetMapping("/system/info")
    @Operation(summary = "Get API Gateway runtime info")
    public Mono<ApiResponse<ServiceSystemInfo>> getGatewayInfo(ServerWebExchange exchange) {
        int port = serverProperties.getPort() != null ? serverProperties.getPort() : 8080;
        ServiceSystemInfo info = new ServiceSystemInfo(
                "api-gateway",
                "OrderFlow API Gateway",
                properties.getPhase(),
                "OPERATIONAL",
                properties.getVersion(),
                port,
                Runtime.version().toString(),
                Arrays.asList(environment.getActiveProfiles()),
                "REACTIVE_EDGE",
                List.of(
                        "spring-cloud-gateway-routing",
                        "correlation-id-propagation",
                        "live-downstream-health-probe",
                        "resilience4j-circuit-breaker",
                        "prometheus-actuator"
                ),
                Instant.now()
        );
        return Mono.just(responseHelper.ok(info, exchange));
    }

    @GetMapping("/platform/services-health")
    @Operation(summary = "Probe live downstream microservices", description = "Actively checks /actuator/health and /api/v1/system/info on registered microservices")
    public Mono<ApiResponse<PlatformHealthSnapshot>> getPlatformServicesHealth(ServerWebExchange exchange) {
        String correlationId = responseHelper.resolveCorrelationId(exchange);
        String authorization = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        return platformHealthService.collectHealth(correlationId, authorization)
                .map(snapshot -> responseHelper.ok(snapshot, exchange));
    }

    @GetMapping("/platform/resilience")
    @Operation(summary = "Aggregate live Resilience4j telemetry", description = "Returns Gateway circuit breakers, service health, and downstream Resilience4j circuit breaker and bulkhead states")
    public Mono<ApiResponse<PlatformResilienceSnapshot>> getPlatformResilience(ServerWebExchange exchange) {
        String correlationId = responseHelper.resolveCorrelationId(exchange);
        String authorization = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        return platformHealthService.collectResilience(correlationId, authorization)
                .map(snapshot -> responseHelper.ok(snapshot, exchange));
    }
}
