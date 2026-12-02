package com.orderflow.gateway.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.PlatformHealthSnapshot;
import com.orderflow.common.contract.ServiceHealthSummary;
import com.orderflow.gateway.config.GatewayPlatformProperties;
import com.orderflow.gateway.config.GatewayPlatformProperties.ServiceTarget;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Concurrently probes configured microservices for live Actuator health and runtime metadata.
 * Never fabricates healthy status when a service is offline or degraded.
 */
@Service
public class PlatformHealthService {

    private final WebClient webClient;
    private final GatewayPlatformProperties properties;

    public PlatformHealthService(WebClient.Builder webClientBuilder, GatewayPlatformProperties properties) {
        this.webClient = webClientBuilder.build();
        this.properties = properties;
    }

    public Mono<PlatformHealthSnapshot> collectHealth(String correlationId, String authorizationHeader) {
        List<ServiceTarget> targets = properties.getServices();
        return Flux.fromIterable(targets)
                .flatMapSequential(target -> probeService(target, correlationId, authorizationHeader))
                .collectList()
                .map(this::buildSnapshot);
    }

    private Mono<ServiceHealthSummary> probeService(
            ServiceTarget target,
            String correlationId,
            String authorizationHeader
    ) {
        long startedNanos = System.nanoTime();
        Duration timeout = Duration.ofMillis(properties.getHealthProbeTimeoutMs());

        Mono<ProbeOutcome> healthMono = webClient.get()
                .uri(target.getBaseUrl() + "/actuator/health")
                .headers(h -> {
                    h.set(CorrelationConstants.CORRELATION_ID_HEADER, correlationId);
                    if (authorizationHeader != null && !authorizationHeader.isBlank()) {
                        h.set(HttpHeaders.AUTHORIZATION, authorizationHeader);
                    }
                })
                .exchangeToMono(response -> response.bodyToMono(JsonNode.class)
                        .defaultIfEmpty(com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode())
                        .map(body -> new ProbeOutcome(response.statusCode().value(), body, null)))
                .timeout(timeout)
                .onErrorResume(ex -> Mono.just(new ProbeOutcome(null, null, summarizeError(ex))));

        Mono<JsonNode> infoMono = webClient.get()
                .uri(target.getBaseUrl() + "/api/v1/system/info")
                .headers(h -> {
                    h.set(CorrelationConstants.CORRELATION_ID_HEADER, correlationId);
                    if (authorizationHeader != null && !authorizationHeader.isBlank()) {
                        h.set(HttpHeaders.AUTHORIZATION, authorizationHeader);
                    }
                })
                .retrieve()
                .bodyToMono(JsonNode.class)
                .timeout(timeout)
                .onErrorResume(ex -> Mono.empty());

        return Mono.zip(healthMono, infoMono.map(java.util.Optional::of).defaultIfEmpty(java.util.Optional.empty()))
                .map(tuple -> {
                    long latencyMs = Math.max(1L, (System.nanoTime() - startedNanos) / 1_000_000L);
                    ProbeOutcome health = tuple.getT1();
                    JsonNode infoRoot = tuple.getT2().orElse(null);
                    return toSummary(target, health, infoRoot, latencyMs);
                });
    }

    private ServiceHealthSummary toSummary(
            ServiceTarget target,
            ProbeOutcome health,
            JsonNode infoRoot,
            long latencyMs
    ) {
        Instant now = Instant.now();
        if (health.error() != null) {
            return new ServiceHealthSummary(
                    target.getId(),
                    target.getDisplayName(),
                    target.getPort(),
                    target.getBaseUrl(),
                    "UNREACHABLE",
                    null,
                    null,
                    List.of(),
                    null,
                    Map.of(),
                    health.error(),
                    now
            );
        }

        JsonNode body = health.body();
        String rawStatus = body != null && body.hasNonNull("status")
                ? body.get("status").asText("UNKNOWN")
                : "UNKNOWN";

        String normalizedStatus = switch (rawStatus.toUpperCase()) {
            case "UP" -> "UP";
            case "OUT_OF_SERVICE", "DOWN" -> "DOWN";
            default -> "DEGRADED";
        };

        Map<String, String> components = new LinkedHashMap<>();
        if (body != null && body.has("components") && body.get("components").isObject()) {
            body.get("components").fields().forEachRemaining(entry -> {
                String compStatus = entry.getValue().hasNonNull("status")
                        ? entry.getValue().get("status").asText("UNKNOWN")
                        : "UNKNOWN";
                components.put(entry.getKey(), compStatus);
            });
        }

        List<String> profiles = new ArrayList<>();
        String infraMode = null;
        if (infoRoot != null && infoRoot.has("data") && infoRoot.get("data").isObject()) {
            JsonNode data = infoRoot.get("data");
            if (data.has("activeProfiles") && data.get("activeProfiles").isArray()) {
                data.get("activeProfiles").forEach(node -> profiles.add(node.asText()));
            }
            if (data.hasNonNull("infrastructureMode")) {
                infraMode = data.get("infrastructureMode").asText();
            }
        }

        return new ServiceHealthSummary(
                target.getId(),
                target.getDisplayName(),
                target.getPort(),
                target.getBaseUrl(),
                normalizedStatus,
                health.httpStatus(),
                latencyMs,
                profiles,
                infraMode,
                components,
                null,
                now
        );
    }

    private PlatformHealthSnapshot buildSnapshot(List<ServiceHealthSummary> services) {
        int total = services.size();
        int healthy = (int) services.stream().filter(s -> "UP".equals(s.status())).count();
        int unreachable = (int) services.stream().filter(s -> "UNREACHABLE".equals(s.status())).count();
        int degraded = total - healthy - unreachable;

        List<Long> latencies = services.stream()
                .map(ServiceHealthSummary::latencyMs)
                .filter(java.util.Objects::nonNull)
                .toList();

        Double averageLatency = latencies.isEmpty()
                ? null
                : Math.round(latencies.stream().mapToLong(Long::longValue).average().orElse(0.0) * 100.0) / 100.0;

        return new PlatformHealthSnapshot(
                "UP",
                total,
                healthy,
                degraded,
                unreachable,
                averageLatency,
                services,
                properties.getPhase(),
                false,
                "Phase 1 reports real downstream health probes only. Order, inventory, payment, and event telemetry begin in Phase 2.",
                Instant.now()
        );
    }

    private String summarizeError(Throwable ex) {
        Throwable root = ex;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        String message = root.getMessage();
        return message != null && !message.isBlank()
                ? root.getClass().getSimpleName() + ": " + message
                : root.getClass().getSimpleName();
    }

    private record ProbeOutcome(Integer httpStatus, JsonNode body, String error) {
    }
}
