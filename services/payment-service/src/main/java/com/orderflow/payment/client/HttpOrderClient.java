package com.orderflow.payment.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.payment.client.OrderClientException.FailureCategory;
import com.orderflow.payment.config.PaymentProperties;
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
import java.util.UUID;

@Component
public class HttpOrderClient implements OrderClient {

    private static final Logger log = LoggerFactory.getLogger(HttpOrderClient.class);

    private final PaymentProperties.OrderClientProperties properties;
    private final ServiceTokenClient serviceTokenClient;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final CircuitBreaker circuitBreaker;
    private final Bulkhead bulkhead;
    private final IntervalFunction retryBackoff;

    public HttpOrderClient(
            PaymentProperties paymentProperties,
            ServiceTokenClient serviceTokenClient,
            ObjectMapper objectMapper
    ) {
        this(paymentProperties, serviceTokenClient, objectMapper, null, null);
    }

    @Autowired
    public HttpOrderClient(
            PaymentProperties paymentProperties,
            ServiceTokenClient serviceTokenClient,
            ObjectMapper objectMapper,
            ObjectProvider<CircuitBreakerRegistry> cbRegistryProvider,
            ObjectProvider<BulkheadRegistry> bulkheadRegistryProvider
    ) {
        this.properties = paymentProperties.getOrder();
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
                .recordException(ex -> !(ex instanceof OrderClientException oce)
                        || oce.getCategory() == FailureCategory.TRANSIENT_UNAVAILABLE)
                .build();
        this.circuitBreaker = cbReg.circuitBreaker("order-service", cbCfg);

        BulkheadRegistry bhReg = bulkheadRegistryProvider != null ? bulkheadRegistryProvider.getIfAvailable() : null;
        if (bhReg == null) {
            bhReg = BulkheadRegistry.ofDefaults();
        }
        this.bulkhead = bhReg.bulkhead("order-service");
        long baseMs = Math.max(10L, properties.getSyncRetryDelayMs());
        this.retryBackoff = IntervalFunction.ofExponentialRandomBackoff(baseMs, 2.0, 0.25, Math.max(500L, baseMs * 8));
    }

    @Override
    public OrderPaymentContext getPaymentContext(UUID orderId) {
        JsonNode data = executeWithRetry("GET payment-context " + orderId,
                token -> getJson("/api/v1/orders/internal/" + orderId + "/payment-context", token));
        return parseContext(data);
    }

    @Override
    public OrderPaymentContext lockOrderForPayment(UUID orderId, UUID paymentId, String paymentStatus, String actorUserId, String actorEmail) {
        Map<String, Object> body = new HashMap<>();
        body.put("paymentId", paymentId);
        body.put("paymentStatus", paymentStatus);
        body.put("actorUserId", actorUserId);
        body.put("actorEmail", actorEmail);
        JsonNode data = executeWithRetry("POST payment-lock " + orderId,
                token -> postJson("/api/v1/orders/internal/" + orderId + "/payment-lock", body, token));
        return parseContext(data);
    }

    @Override
    public void notifyPaymentAuthorized(UUID orderId, UUID paymentId, String reason, String actorUserId, String actorEmail) {
        postStatusSync("/api/v1/orders/internal/" + orderId + "/payment-authorized",
                paymentId, "AUTHORIZED", reason, actorUserId, actorEmail);
    }

    @Override
    public void notifyPaymentFailed(UUID orderId, UUID paymentId, String reason, String actorUserId, String actorEmail) {
        postStatusSync("/api/v1/orders/internal/" + orderId + "/payment-failed",
                paymentId, "FAILED", reason, actorUserId, actorEmail);
    }

    @Override
    public void notifyPaymentReleased(UUID orderId, UUID paymentId, String paymentStatus, String reason, String actorUserId, String actorEmail) {
        postStatusSync("/api/v1/orders/internal/" + orderId + "/payment-released",
                paymentId, paymentStatus, reason, actorUserId, actorEmail);
    }

    @Override
    public OrderCaptureConfirmResult confirmOrderAfterCapture(
            UUID orderId,
            UUID paymentId,
            BigDecimal capturedAmount,
            String currency,
            String providerCaptureRef,
            String actorUserId,
            String actorEmail
    ) {
        Map<String, Object> body = new HashMap<>();
        body.put("paymentId", paymentId);
        body.put("capturedAmount", capturedAmount);
        body.put("currency", currency);
        body.put("paymentStatus", "CAPTURED");
        body.put("providerTransactionRef", providerCaptureRef);
        body.put("actorUserId", actorUserId);
        body.put("actorEmail", actorEmail);

        JsonNode data = executeWithRetry("POST payment-captured-confirm " + orderId,
                token -> postJson("/api/v1/orders/internal/" + orderId + "/payment-captured-confirm", body, token));
        return new OrderCaptureConfirmResult(
                UUID.fromString(data.path("orderId").asText()),
                data.path("orderNumber").asText(),
                data.path("orderStatus").asText(),
                data.path("outcome").asText(),
                data.path("expiredDuringConfirmation").asBoolean(false),
                data.path("reason").asText(null)
        );
    }

    @Override
    public void notifyOrderCompensated(
            UUID orderId,
            UUID paymentId,
            BigDecimal refundedAmount,
            boolean expiredDuringConfirmation,
            String reason,
            String actorUserId,
            String actorEmail
    ) {
        Map<String, Object> body = new HashMap<>();
        body.put("paymentId", paymentId);
        body.put("paymentStatus", "REFUNDED");
        body.put("refundedAmount", refundedAmount);
        body.put("compensationCompleted", true);
        body.put("expiredDuringConfirmation", expiredDuringConfirmation);
        body.put("reason", reason);
        body.put("actorUserId", actorUserId);
        body.put("actorEmail", actorEmail);
        executeWithRetry("POST payment-compensated " + orderId,
                token -> postJson("/api/v1/orders/internal/" + orderId + "/payment-compensated", body, token));
    }

    @Override
    public void syncConfirmedOrderRefund(
            UUID orderId,
            UUID paymentId,
            String paymentStatus,
            BigDecimal refundedAmount,
            String reason,
            String actorUserId,
            String actorEmail
    ) {
        Map<String, Object> body = new HashMap<>();
        body.put("paymentId", paymentId);
        body.put("paymentStatus", paymentStatus);
        body.put("refundedAmount", refundedAmount);
        body.put("compensationCompleted", false);
        body.put("expiredDuringConfirmation", false);
        body.put("reason", reason);
        body.put("actorUserId", actorUserId);
        body.put("actorEmail", actorEmail);
        executeWithRetry("POST payment-refund-sync " + orderId,
                token -> postJson("/api/v1/orders/internal/" + orderId + "/payment-refund-sync", body, token));
    }

    private void postStatusSync(String path, UUID paymentId, String paymentStatus, String reason, String actorUserId, String actorEmail) {
        Map<String, Object> body = new HashMap<>();
        body.put("paymentId", paymentId);
        body.put("paymentStatus", paymentStatus);
        body.put("reason", reason);
        body.put("actorUserId", actorUserId);
        body.put("actorEmail", actorEmail);
        executeWithRetry("POST " + path, token -> postJson(path, body, token));
    }

    private JsonNode executeWithRetry(String label, CheckedJsonCall call) {
        int maxAttempts = Math.max(1, properties.getSyncMaxAttempts());
        OrderClientException lastTransient = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return executeSingleWithTokenRefresh(call);
            } catch (OrderClientException ex) {
                if (!ex.isRetryable()) {
                    throw ex;
                }
                lastTransient = ex;
                log.warn("Transient Order Service error on {} [attempt={}/{}]: {}", label, attempt, maxAttempts, ex.getMessage());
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
            throw new OrderClientException(
                    FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 503,
                    "Order Service circuit breaker is OPEN (fail-fast)", ex, true);
        } catch (BulkheadFullException ex) {
            throw new OrderClientException(
                    FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 503,
                    "Order client bulkhead capacity exceeded (fail-fast)", ex, true);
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
                    throw new OrderClientException(
                            FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 503,
                            "Order Service connection/timeout failure: " + accessEx.getMessage(), accessEx);
                }
            }
            throw mapResponseException(ex);
        } catch (ResourceAccessException ex) {
            throw new OrderClientException(
                    FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 503,
                    "Order Service connection/timeout failure: " + ex.getMessage(), ex);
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
                String codeText = root.path("error").path("code").asText("CONFLICT");
                String msg = root.path("error").path("message").asText("Order Service call failed");
                throw new OrderClientException(FailureCategory.TERMINAL_CONFLICT, ErrorCode.valueOf(codeText), 409, msg);
            }
            return root.path("data");
        } catch (OrderClientException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new OrderClientException(
                    FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 502,
                    "Invalid JSON payload from Order Service", ex);
        }
    }

    private OrderClientException mapResponseException(RestClientResponseException ex) {
        int status = ex.getStatusCode().value();
        String msg = ex.getMessage();
        try {
            JsonNode root = objectMapper.readTree(ex.getResponseBodyAsString());
            if (root.has("error")) {
                msg = root.path("error").path("message").asText(msg);
            }
        } catch (Exception ignored) {
        }
        if (status == 404) {
            return new OrderClientException(FailureCategory.TERMINAL_NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND, status, msg, ex);
        }
        if (status == 400) {
            return new OrderClientException(FailureCategory.TERMINAL_VALIDATION, ErrorCode.VALIDATION_ERROR, status, msg, ex);
        }
        if (status == 401 || status == 403) {
            return new OrderClientException(FailureCategory.TERMINAL_AUTH, ErrorCode.FORBIDDEN, status, msg, ex);
        }
        if (status == 409) {
            return new OrderClientException(FailureCategory.TERMINAL_CONFLICT, ErrorCode.CONFLICT, status, msg, ex);
        }
        return new OrderClientException(FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, status, msg, ex);
    }

    private OrderPaymentContext parseContext(JsonNode d) {
        String expStr = d.path("reservationExpiresAt").asText(null);
        Instant exp = (expStr != null && !expStr.isBlank()) ? Instant.parse(expStr) : null;
        String payIdStr = d.path("paymentId").asText(null);
        UUID payId = (payIdStr != null && !payIdStr.isBlank()) ? UUID.fromString(payIdStr) : null;
        return new OrderPaymentContext(
                UUID.fromString(d.path("orderId").asText()),
                d.path("orderNumber").asText(),
                UUID.fromString(d.path("customerId").asText()),
                d.path("customerCode").asText(null),
                d.path("customerName").asText(null),
                d.path("customerEmail").asText(null),
                d.path("status").asText(),
                d.path("currency").asText("USD"),
                new BigDecimal(d.path("subtotalAmount").asText("0")),
                new BigDecimal(d.path("taxAmount").asText("0")),
                new BigDecimal(d.path("shippingAmount").asText("0")),
                new BigDecimal(d.path("totalAmount").asText("0")),
                exp,
                payId,
                d.path("paymentStatus").asText(null),
                new BigDecimal(d.path("paidAmount").asText("0")),
                new BigDecimal(d.path("refundedAmount").asText("0"))
        );
    }

    private static void sleepQuietly(long millis) {
        if (millis <= 0) return;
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
