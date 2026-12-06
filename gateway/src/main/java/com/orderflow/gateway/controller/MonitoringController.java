package com.orderflow.gateway.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.orderflow.common.contract.ApiResponse;
import com.orderflow.gateway.filter.GatewayResponseHelper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;

@RestController
public class MonitoringController {
    private final GatewayResponseHelper responses;
    private final Mono<MonitoringStatus> availability;

    public MonitoringController(GatewayResponseHelper responses, WebClient.Builder builder,
                                @Value("${orderflow.monitoring.grafana-url:}") String configuredUrl) {
        this.responses = responses;
        if (configuredUrl.isBlank()) {
            this.availability = Mono.fromSupplier(() -> new MonitoringStatus("DISABLED", null, Instant.now()));
            return;
        }
        URI origin = URI.create(configuredUrl);
        if (!("http".equals(origin.getScheme()) || "https".equals(origin.getScheme()))
                || origin.getHost() == null || origin.getUserInfo() != null
                || origin.getRawQuery() != null || origin.getRawFragment() != null
                || !(origin.getPath().isEmpty() || "/".equals(origin.getPath()))) {
            throw new IllegalArgumentException("Grafana URL must be an HTTP(S) origin");
        }
        URI dashboard = origin.resolve("/d/orderflow-overview");
        WebClient web = builder.build();
        this.availability = Mono.defer(() -> web.get().uri(origin.resolve("/api/health"))
                        .retrieve().bodyToMono(JsonNode.class)
                        .map(health -> status("ok".equals(health.path("database").asText()), dashboard))
                        .defaultIfEmpty(status(false, dashboard))
                        .timeout(Duration.ofSeconds(2))
                        .onErrorReturn(status(false, dashboard)))
                .cache(Duration.ofSeconds(15));
    }

    @GetMapping("/api/v1/platform/monitoring")
    public Mono<ApiResponse<MonitoringStatus>> getStatus(ServerWebExchange exchange) {
        return availability.map(status -> responses.ok(status, exchange));
    }

    private static MonitoringStatus status(boolean available, URI dashboard) {
        return new MonitoringStatus(available ? "AVAILABLE" : "UNREACHABLE", dashboard.toString(), Instant.now());
    }

    public record MonitoringStatus(String status, String dashboardUrl, Instant checkedAt) { }
}
