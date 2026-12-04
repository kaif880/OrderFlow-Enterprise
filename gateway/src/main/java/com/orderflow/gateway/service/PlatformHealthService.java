package com.orderflow.gateway.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.PlatformHealthSnapshot;
import com.orderflow.common.contract.ResilienceDtos.BulkheadSnapshot;
import com.orderflow.common.contract.ResilienceDtos.CircuitBreakerSnapshot;
import com.orderflow.common.contract.ResilienceDtos.PlatformResilienceSnapshot;
import com.orderflow.common.contract.ServiceHealthSummary;
import com.orderflow.gateway.config.GatewayPlatformProperties;
import com.orderflow.gateway.config.GatewayPlatformProperties.ServiceTarget;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cloud.circuitbreaker.resilience4j.ReactiveResilience4JCircuitBreakerFactory;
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
    private final ObjectProvider<ReactiveResilience4JCircuitBreakerFactory> cbFactoryProvider;

    public PlatformHealthService(WebClient.Builder webClientBuilder, GatewayPlatformProperties properties) {
        this(webClientBuilder, properties, null);
    }

    @Autowired
    public PlatformHealthService(
            WebClient.Builder webClientBuilder,
            GatewayPlatformProperties properties,
            ObjectProvider<ReactiveResilience4JCircuitBreakerFactory> cbFactoryProvider
    ) {
        this.webClient = webClientBuilder.build();
        this.properties = properties;
        this.cbFactoryProvider = cbFactoryProvider;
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
                "Live downstream service health probes, gateway circuit breakers, and distributed telemetry.",
                Instant.now()
        );
    }

    public Mono<PlatformResilienceSnapshot> collectResilience(String correlationId, String authorizationHeader) {
        Mono<PlatformHealthSnapshot> healthMono = collectHealth(correlationId, authorizationHeader);
        Mono<List<ServiceResiliencePayload>> serviceTelemetryMono = Flux.fromIterable(properties.getServices())
                .flatMapSequential(target -> fetchServiceResilience(target, correlationId, authorizationHeader))
                .collectList();

        return Mono.zip(healthMono, serviceTelemetryMono)
                .map(tuple -> {
                    PlatformHealthSnapshot health = tuple.getT1();
                    List<CircuitBreakerSnapshot> circuitBreakers = new ArrayList<>();
                    ReactiveResilience4JCircuitBreakerFactory factory =
                            cbFactoryProvider != null ? cbFactoryProvider.getIfAvailable() : null;
                    if (factory != null) {
                        for (CircuitBreaker cb : factory.getCircuitBreakerRegistry().getAllCircuitBreakers()) {
                            CircuitBreaker.Metrics metrics = cb.getMetrics();
                            circuitBreakers.add(new CircuitBreakerSnapshot(
                                    "api-gateway",
                                    cb.getName(),
                                    cb.getState().name(),
                                    metrics.getFailureRate(),
                                    metrics.getSlowCallRate(),
                                    metrics.getNumberOfBufferedCalls(),
                                    metrics.getNumberOfFailedCalls(),
                                    metrics.getNumberOfNotPermittedCalls()
                            ));
                        }
                    }

                    List<BulkheadSnapshot> bulkheads = new ArrayList<>();
                    for (ServiceResiliencePayload payload : tuple.getT2()) {
                        circuitBreakers.addAll(payload.circuitBreakers());
                        bulkheads.addAll(payload.bulkheads());
                    }

                    return new PlatformResilienceSnapshot(
                            health.gatewayStatus(),
                            Instant.now(),
                            health.services(),
                            circuitBreakers,
                            bulkheads
                    );
                });
    }

    private Mono<ServiceResiliencePayload> fetchServiceResilience(
            ServiceTarget target,
            String correlationId,
            String authorizationHeader
    ) {
        Duration timeout = Duration.ofMillis(properties.getHealthProbeTimeoutMs());
        return webClient.get()
                .uri(target.getBaseUrl() + "/api/v1/system/resilience")
                .headers(h -> {
                    h.set(CorrelationConstants.CORRELATION_ID_HEADER, correlationId);
                    if (authorizationHeader != null && !authorizationHeader.isBlank()) {
                        h.set(HttpHeaders.AUTHORIZATION, authorizationHeader);
                    }
                })
                .retrieve()
                .bodyToMono(JsonNode.class)
                .timeout(timeout)
                .map(root -> parseServiceResilience(target.getId(), root))
                .onErrorResume(ex -> Mono.just(new ServiceResiliencePayload(List.of(), List.of())));
    }

    private ServiceResiliencePayload parseServiceResilience(String fallbackServiceId, JsonNode root) {
        JsonNode data = root != null ? root.path("data") : null;
        if (data == null || !data.isObject()) {
            return new ServiceResiliencePayload(List.of(), List.of());
        }
        String serviceId = data.path("serviceId").asText(fallbackServiceId);
        List<CircuitBreakerSnapshot> cbs = new ArrayList<>();
        if (data.has("circuitBreakers") && data.get("circuitBreakers").isArray()) {
            for (JsonNode n : data.get("circuitBreakers")) {
                cbs.add(new CircuitBreakerSnapshot(
                        n.path("service").asText(serviceId),
                        n.path("name").asText(),
                        n.path("state").asText("UNKNOWN"),
                        (float) n.path("failureRate").asDouble(-1.0),
                        (float) n.path("slowCallRate").asDouble(-1.0),
                        n.path("bufferedCalls").asInt(0),
                        n.path("failedCalls").asInt(0),
                        n.path("notPermittedCalls").asLong(0)
                ));
            }
        }
        List<BulkheadSnapshot> bhs = new ArrayList<>();
        if (data.has("bulkheads") && data.get("bulkheads").isArray()) {
            for (JsonNode n : data.get("bulkheads")) {
                bhs.add(new BulkheadSnapshot(
                        n.path("service").asText(serviceId),
                        n.path("name").asText(),
                        n.path("availableConcurrentCalls").asInt(0),
                        n.path("maxAllowedConcurrentCalls").asInt(0)
                ));
            }
        }
        return new ServiceResiliencePayload(cbs, bhs);
    }

    private record ServiceResiliencePayload(
            List<CircuitBreakerSnapshot> circuitBreakers,
            List<BulkheadSnapshot> bulkheads
    ) {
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
