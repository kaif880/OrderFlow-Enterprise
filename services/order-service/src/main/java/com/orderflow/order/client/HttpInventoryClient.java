package com.orderflow.order.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.order.client.InventoryClientException.FailureCategory;
import com.orderflow.order.config.OrderProperties;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.core.IntervalFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Authenticated HTTP client calling Inventory Service with explicit timeouts,
 * bounded retries on transient faults, and idempotent recovery after lost HTTP responses.
 */
@Component
public class HttpInventoryClient implements InventoryClient {

    private static final Logger log = LoggerFactory.getLogger(HttpInventoryClient.class);

    private final OrderProperties.InventoryClientProperties properties;
    private final ServiceTokenClient serviceTokenClient;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final CircuitBreaker circuitBreaker;
    private final Bulkhead bulkhead;
    private final IntervalFunction retryBackoff;

    public HttpInventoryClient(
            OrderProperties orderProperties,
            ServiceTokenClient serviceTokenClient,
            ObjectMapper objectMapper
    ) {
        this(orderProperties, serviceTokenClient, objectMapper, null, null);
    }

    @Autowired
    public HttpInventoryClient(
            OrderProperties orderProperties,
            ServiceTokenClient serviceTokenClient,
            ObjectMapper objectMapper,
            ObjectProvider<CircuitBreakerRegistry> cbRegistryProvider,
            ObjectProvider<BulkheadRegistry> bulkheadRegistryProvider
    ) {
        this.properties = orderProperties.getInventory();
        this.serviceTokenClient = serviceTokenClient;
        this.objectMapper = objectMapper;

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) properties.getConnectTimeoutMs());
        factory.setReadTimeout((int) properties.getReadTimeoutMs());
        this.restClient = RestClient.builder()
                .baseUrl(properties.getBaseUrl())
                .requestFactory(factory)
                .build();

        CircuitBreakerRegistry cbReg = cbRegistryProvider != null ? cbRegistryProvider.getIfAvailable() : null;
        if (cbReg == null) {
            cbReg = CircuitBreakerRegistry.ofDefaults();
        }
        CircuitBreakerConfig cbCfg = CircuitBreakerConfig.from(cbReg.getDefaultConfig())
                .recordException(ex -> !(ex instanceof InventoryClientException ice)
                        || ice.getCategory() == FailureCategory.TRANSIENT_UNAVAILABLE)
                .build();
        this.circuitBreaker = cbReg.circuitBreaker("inventory-service", cbCfg);

        BulkheadRegistry bhReg = bulkheadRegistryProvider != null ? bulkheadRegistryProvider.getIfAvailable() : null;
        if (bhReg == null) {
            bhReg = BulkheadRegistry.ofDefaults();
        }
        this.bulkhead = bhReg.bulkhead("inventory-service");
        long baseMs = Math.max(10L, properties.getSyncRetryDelayMs());
        this.retryBackoff = IntervalFunction.ofExponentialRandomBackoff(baseMs, 2.0, 0.25, Math.max(500L, baseMs * 8));
    }

    @Override
    public ProductSnapshot getProduct(UUID productId) {
        JsonNode data = executeWithAuthAndRetry("GET product " + productId, true,
                token -> getJson("/api/v1/inventory/products/" + productId, token));
        return new ProductSnapshot(
                UUID.fromString(data.path("id").asText()),
                data.path("sku").asText(),
                data.path("name").asText(),
                new BigDecimal(data.path("unitPrice").asText()),
                data.path("currency").asText("USD"),
                data.path("active").asBoolean(false)
        );
    }

    @Override
    public WarehouseSnapshot getWarehouse(UUID warehouseId) {
        JsonNode data = executeWithAuthAndRetry("GET warehouse " + warehouseId, true,
                token -> getJson("/api/v1/inventory/warehouses/" + warehouseId, token));
        return new WarehouseSnapshot(
                UUID.fromString(data.path("id").asText()),
                data.path("code").asText(),
                data.path("name").asText(),
                data.path("status").asText()
        );
    }

    @Override
    public InventoryReservationSnapshot reserveStock(
            UUID productId,
            UUID warehouseId,
            int quantity,
            String idempotencyKey,
            String orderReference,
            Integer ttlMinutes
    ) {
        Map<String, Object> body = new HashMap<>();
        body.put("productId", productId);
        body.put("warehouseId", warehouseId);
        body.put("quantity", quantity);
        body.put("idempotencyKey", idempotencyKey);
        if (orderReference != null) {
            body.put("orderReference", orderReference);
        }
        if (ttlMinutes != null) {
            body.put("ttlMinutes", ttlMinutes);
        }

        int maxAttempts = Math.max(1, properties.getSyncMaxAttempts());
        InventoryClientException lastTransient = null;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                JsonNode data = executeSingleWithTokenRefresh(
                        token -> postJson("/api/v1/inventory/reservations", body, token));
                return parseReservation(data);
            } catch (InventoryClientException ex) {
                if (!ex.isRetryable()) {
                    throw ex;
                }
                lastTransient = ex;
                log.warn("Transient failure calling Inventory reserve [attempt={}/{}, key={}]: {}",
                        attempt, maxAttempts, idempotencyKey, ex.getMessage());

                // Lost-response protection: verify whether Inventory actually committed before timeout/drop
                Optional<InventoryReservationSnapshot> recovered = tryProbeByKey(idempotencyKey);
                if (recovered.isPresent()) {
                    log.info("Recovered lost reservation response via by-key lookup [key={}, reservationId={}]",
                            idempotencyKey, recovered.get().id());
                    return recovered.get();
                }

                if (attempt < maxAttempts) {
                    sleepQuietly(retryBackoff.apply(attempt));
                }
            }
        }
        throw lastTransient != null ? lastTransient : new InventoryClientException(
                FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 503,
                "Inventory reservation failed after bounded retries");
    }

    @Override
    public Optional<InventoryReservationSnapshot> findReservationByKey(String idempotencyKey) {
        try {
            JsonNode data = executeSingleWithTokenRefresh(
                    token -> getJson("/api/v1/inventory/reservations/by-key/" + idempotencyKey, token));
            return Optional.of(parseReservation(data));
        } catch (InventoryClientException ex) {
            if (ex.getCategory() == FailureCategory.TERMINAL_NOT_FOUND) {
                return Optional.empty();
            }
            throw ex;
        }
    }

    @Override
    public Optional<InventoryReservationSnapshot> getReservation(UUID reservationId) {
        try {
            JsonNode data = executeSingleWithTokenRefresh(
                    token -> getJson("/api/v1/inventory/reservations/" + reservationId, token));
            return Optional.of(parseReservation(data));
        } catch (InventoryClientException ex) {
            if (ex.getCategory() == FailureCategory.TERMINAL_NOT_FOUND) {
                return Optional.empty();
            }
            throw ex;
        }
    }

    @Override
    public InventoryReservationSnapshot releaseReservation(UUID reservationId, String reason) {
        Map<String, Object> body = Map.of("reason", reason != null ? reason : "Order compensation release");
        int maxAttempts = Math.max(1, properties.getSyncMaxAttempts());
        InventoryClientException lastTransient = null;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                JsonNode data = executeSingleWithTokenRefresh(
                        token -> postJson("/api/v1/inventory/reservations/" + reservationId + "/release", body, token));
                return parseReservation(data);
            } catch (InventoryClientException ex) {
                // Reconcile if Inventory returned 409 or dropped response after already releasing/expiring
                if (ex.getCategory() == FailureCategory.TERMINAL_CONFLICT || ex.isRetryable()) {
                    Optional<InventoryReservationSnapshot> remote = tryProbeById(reservationId);
                    if (remote.isPresent() && ("RELEASED".equals(remote.get().status()) || "EXPIRED".equals(remote.get().status()))) {
                        log.info("Idempotent release verified from Inventory state [reservationId={}, status={}]",
                                reservationId, remote.get().status());
                        return remote.get();
                    }
                }
                if (!ex.isRetryable()) {
                    throw ex;
                }
                lastTransient = ex;
                if (attempt < maxAttempts) {
                    sleepQuietly(retryBackoff.apply(attempt));
                }
            }
        }
        throw lastTransient != null ? lastTransient : new InventoryClientException(
                FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 503,
                "Inventory release failed after bounded retries");
    }

    @Override
    public InventoryReservationSnapshot confirmReservation(UUID reservationId, String reason) {
        Map<String, Object> body = Map.of("reason", reason != null ? reason : "Payment captured; confirming order inventory");
        int maxAttempts = Math.max(1, properties.getSyncMaxAttempts());
        InventoryClientException lastTransient = null;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                JsonNode data = executeSingleWithTokenRefresh(
                        token -> postJson("/api/v1/inventory/reservations/" + reservationId + "/confirm", body, token));
                return parseReservation(data);
            } catch (InventoryClientException ex) {
                if (ex.getCategory() == FailureCategory.TERMINAL_CONFLICT || ex.isRetryable()) {
                    Optional<InventoryReservationSnapshot> remote = tryProbeById(reservationId);
                    if (remote.isPresent()) {
                        String st = remote.get().status();
                        if ("CONFIRMED".equals(st)) {
                            log.info("Recovered lost confirmation response from Inventory [reservationId={}]", reservationId);
                            return remote.get();
                        }
                        if ("EXPIRED".equals(st)) {
                            throw new InventoryClientException(
                                    FailureCategory.TERMINAL_CONFLICT, ErrorCode.CONFLICT, 409,
                                    "Inventory reservation has already expired before confirmation");
                        }
                    }
                }
                if (!ex.isRetryable()) {
                    throw ex;
                }
                lastTransient = ex;
                if (attempt < maxAttempts) {
                    sleepQuietly(retryBackoff.apply(attempt));
                }
            }
        }
        throw lastTransient != null ? lastTransient : new InventoryClientException(
                FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 503,
                "Inventory confirmation failed after bounded retries");
    }

    @Override
    public InventoryReservationSnapshot reverseConfirmation(UUID reservationId, String reason) {
        Map<String, Object> body = Map.of("reason", reason != null ? reason : "Compensating partial confirmation failure");
        int maxAttempts = Math.max(1, properties.getSyncMaxAttempts());
        InventoryClientException lastTransient = null;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                JsonNode data = executeSingleWithTokenRefresh(
                        token -> postJson("/api/v1/inventory/reservations/" + reservationId + "/reverse-confirmation", body, token));
                return parseReservation(data);
            } catch (InventoryClientException ex) {
                if (ex.getCategory() == FailureCategory.TERMINAL_CONFLICT || ex.isRetryable()) {
                    Optional<InventoryReservationSnapshot> remote = tryProbeById(reservationId);
                    if (remote.isPresent()) {
                        String st = remote.get().status();
                        if ("REVERSED".equals(st) || "RELEASED".equals(st) || "EXPIRED".equals(st)) {
                            log.info("Idempotent confirmation reversal verified [reservationId={}, status={}]", reservationId, st);
                            return remote.get();
                        }
                    }
                }
                if (!ex.isRetryable()) {
                    throw ex;
                }
                lastTransient = ex;
                if (attempt < maxAttempts) {
                    sleepQuietly(retryBackoff.apply(attempt));
                }
            }
        }
        throw lastTransient != null ? lastTransient : new InventoryClientException(
                FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 503,
                "Inventory confirmation reversal failed after bounded retries");
    }

    private Optional<InventoryReservationSnapshot> tryProbeByKey(String idempotencyKey) {
        try {
            return findReservationByKey(idempotencyKey);
        } catch (Exception ex) {
            log.debug("Probe by idempotency key unavailable [key={}]: {}", idempotencyKey, ex.getMessage());
            return Optional.empty();
        }
    }

    private Optional<InventoryReservationSnapshot> tryProbeById(UUID reservationId) {
        try {
            return getReservation(reservationId);
        } catch (Exception ex) {
            log.debug("Probe reservation by id unavailable [id={}]: {}", reservationId, ex.getMessage());
            return Optional.empty();
        }
    }

    private JsonNode executeWithAuthAndRetry(String label, boolean retryTransient, CheckedJsonCall call) {
        int maxAttempts = retryTransient ? Math.max(1, properties.getSyncMaxAttempts()) : 1;
        InventoryClientException lastTransient = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return executeSingleWithTokenRefresh(call);
            } catch (InventoryClientException ex) {
                if (!ex.isRetryable()) {
                    throw ex;
                }
                lastTransient = ex;
                log.warn("Transient Inventory error on {} [attempt={}/{}]: {}", label, attempt, maxAttempts, ex.getMessage());
                if (attempt < maxAttempts) {
                    sleepQuietly(retryBackoff.apply(attempt));
                }
            }
        }
        throw lastTransient;
    }

    private JsonNode executeSingleWithTokenRefresh(CheckedJsonCall call) {
        try {
            return Bulkhead.decorateSupplier(
                    bulkhead,
                    CircuitBreaker.decorateSupplier(circuitBreaker, () -> executeSingleRaw(call))
            ).get();
        } catch (CallNotPermittedException ex) {
            throw new InventoryClientException(
                    FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 503,
                    "Inventory service circuit breaker is OPEN (fail-fast)", ex, true);
        } catch (BulkheadFullException ex) {
            throw new InventoryClientException(
                    FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 503,
                    "Inventory client bulkhead capacity exceeded (fail-fast)", ex, true);
        }
    }

    private JsonNode executeSingleRaw(CheckedJsonCall call) {
        try {
            return call.execute(serviceTokenClient.getServiceToken());
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 401) {
                serviceTokenClient.invalidate();
                try {
                    return call.execute(serviceTokenClient.getServiceToken());
                } catch (RestClientResponseException retryEx) {
                    throw mapResponseException(retryEx);
                } catch (ResourceAccessException accessEx) {
                    throw new InventoryClientException(
                            FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 503,
                            "Inventory service connection/timeout failure: " + accessEx.getMessage(), accessEx);
                }
            }
            throw mapResponseException(ex);
        } catch (ResourceAccessException ex) {
            throw new InventoryClientException(
                    FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 503,
                    "Inventory service connection/timeout failure: " + ex.getMessage(), ex);
        }
    }

    private JsonNode getJson(String path, String bearerToken) {
        String raw = withStandardHeaders(restClient.get().uri(path), bearerToken)
                .retrieve()
                .body(String.class);
        return unwrapData(raw);
    }

    private JsonNode postJson(String path, Object payload, String bearerToken) {
        String raw = withStandardHeaders(restClient.post().uri(path), bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(String.class);
        return unwrapData(raw);
    }

    private <S extends RestClient.RequestHeadersSpec<?>> S withStandardHeaders(S spec, String bearerToken) {
        spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken);
        String corrId = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);
        if (corrId != null && !corrId.isBlank()) {
            spec.header(CorrelationConstants.CORRELATION_ID_HEADER, corrId);
        }
        return spec;
    }

    private JsonNode unwrapData(String raw) {
        try {
            JsonNode root = objectMapper.readTree(raw);
            if (!root.path("success").asBoolean(true)) {
                String errCode = root.path("error").path("code").asText("INTERNAL_ERROR");
                String msg = root.path("error").path("message").asText("Inventory call failed");
                throw new InventoryClientException(FailureCategory.TERMINAL_CONFLICT, ErrorCode.valueOf(errCode), 409, msg);
            }
            return root.path("data");
        } catch (InventoryClientException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new InventoryClientException(
                    FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 502,
                    "Invalid JSON payload from Inventory service", ex);
        }
    }

    private InventoryClientException mapResponseException(RestClientResponseException ex) {
        int status = ex.getStatusCode().value();
        String codeText = null;
        String msg = ex.getMessage();
        try {
            JsonNode root = objectMapper.readTree(ex.getResponseBodyAsString());
            if (root.has("error")) {
                codeText = root.path("error").path("code").asText(null);
                msg = root.path("error").path("message").asText(msg);
            }
        } catch (Exception ignored) {
        }

        if (status == 404) {
            return new InventoryClientException(FailureCategory.TERMINAL_NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND, status, msg, ex);
        }
        if (status == 400) {
            return new InventoryClientException(FailureCategory.TERMINAL_VALIDATION, ErrorCode.VALIDATION_ERROR, status, msg, ex);
        }
        if (status == 401 || status == 403) {
            return new InventoryClientException(FailureCategory.TERMINAL_AUTH, ErrorCode.FORBIDDEN, status, msg, ex);
        }
        if (status == 409) {
            if ("INSUFFICIENT_STOCK".equals(codeText)) {
                return new InventoryClientException(FailureCategory.TERMINAL_INSUFFICIENT_STOCK, ErrorCode.INSUFFICIENT_STOCK, status, msg, ex);
            }
            return new InventoryClientException(FailureCategory.TERMINAL_CONFLICT, ErrorCode.CONFLICT, status, msg, ex);
        }
        return new InventoryClientException(FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, status, msg, ex);
    }

    private InventoryReservationSnapshot parseReservation(JsonNode data) {
        String expStr = data.path("expiresAt").asText(null);
        Instant expiresAt = (expStr != null && !expStr.isBlank()) ? Instant.parse(expStr) : null;
        return new InventoryReservationSnapshot(
                UUID.fromString(data.path("id").asText()),
                data.path("idempotencyKey").asText(),
                data.path("orderReference").asText(null),
                UUID.fromString(data.path("productId").asText()),
                UUID.fromString(data.path("warehouseId").asText()),
                data.path("quantity").asInt(),
                data.path("status").asText(),
                expiresAt
        );
    }

    private static void sleepQuietly(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    @FunctionalInterface
    private interface CheckedJsonCall {
        JsonNode execute(String token);
    }
}
