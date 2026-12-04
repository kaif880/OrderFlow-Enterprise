package com.orderflow.order.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.order.config.OrderProperties;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Component
public class HttpPaymentLookupClient implements PaymentLookupClient {

    private static final Logger log = LoggerFactory.getLogger(HttpPaymentLookupClient.class);

    private final ServiceTokenClient serviceTokenClient;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final CircuitBreaker circuitBreaker;
    private final Bulkhead bulkhead;

    public HttpPaymentLookupClient(
            OrderProperties orderProperties,
            ServiceTokenClient serviceTokenClient,
            ObjectMapper objectMapper
    ) {
        this(orderProperties, serviceTokenClient, objectMapper, null, null);
    }

    @Autowired
    public HttpPaymentLookupClient(
            OrderProperties orderProperties,
            ServiceTokenClient serviceTokenClient,
            ObjectMapper objectMapper,
            ObjectProvider<CircuitBreakerRegistry> cbRegistryProvider,
            ObjectProvider<BulkheadRegistry> bulkheadRegistryProvider
    ) {
        this.serviceTokenClient = serviceTokenClient;
        this.objectMapper = objectMapper;
        OrderProperties.PaymentClientProperties cfg = orderProperties.getPayment();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) cfg.getConnectTimeoutMs());
        factory.setReadTimeout((int) cfg.getReadTimeoutMs());
        this.restClient = RestClient.builder()
                .baseUrl(cfg.getBaseUrl())
                .requestFactory(factory)
                .build();
        CircuitBreakerRegistry cbReg = cbRegistryProvider != null ? cbRegistryProvider.getIfAvailable() : null;
        if (cbReg == null) {
            cbReg = CircuitBreakerRegistry.ofDefaults();
        }
        CircuitBreakerConfig cbCfg = CircuitBreakerConfig.from(cbReg.getDefaultConfig())
                .recordException(ex -> !(ex instanceof RestClientResponseException rre && rre.getStatusCode().is4xxClientError()))
                .build();
        this.circuitBreaker = cbReg.circuitBreaker("payment-service", cbCfg);

        BulkheadRegistry bhReg = bulkheadRegistryProvider != null ? bulkheadRegistryProvider.getIfAvailable() : null;
        if (bhReg == null) {
            bhReg = BulkheadRegistry.ofDefaults();
        }
        this.bulkhead = bhReg.bulkhead("payment-service");
    }

    @Override
    public Optional<OrderPaymentSnapshot> findLatestPaymentForOrder(UUID orderId) {
        try {
            String raw = Bulkhead.decorateSupplier(
                    bulkhead,
                    CircuitBreaker.decorateSupplier(circuitBreaker, () -> {
                        String token = serviceTokenClient.getServiceToken();
                        RestClient.RequestHeadersSpec<?> spec = restClient.get()
                                .uri("/api/v1/payments/internal/by-order/" + orderId)
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
                        applyCorrelation(spec);
                        return spec.retrieve().body(String.class);
                    })
            ).get();
            JsonNode data = objectMapper.readTree(raw).path("data");
            if (data.isMissingNode() || data.isNull() || data.path("id").asText("").isBlank()) {
                return Optional.empty();
            }
            return Optional.of(new OrderPaymentSnapshot(
                    UUID.fromString(data.path("id").asText()),
                    data.path("status").asText(),
                    new BigDecimal(data.path("amount").asText("0")),
                    new BigDecimal(data.path("capturedAmount").asText("0")),
                    new BigDecimal(data.path("refundedAmount").asText("0")),
                    data.path("currency").asText("USD"),
                    data.path("providerCaptureRef").asText(null),
                    data.path("failureReason").asText(null)
            ));
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 404) {
                return Optional.empty();
            }
            log.debug("Payment lookup failed for order {}: status={}", orderId, ex.getStatusCode().value());
            return Optional.empty();
        } catch (Exception ex) {
            log.debug("Payment lookup unavailable for order {}: {}", orderId, ex.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public boolean requestCompensationRefund(UUID paymentId, String reason, boolean expiredDuringConfirmation) {
        try {
            String raw = Bulkhead.decorateSupplier(
                    bulkhead,
                    CircuitBreaker.decorateSupplier(circuitBreaker, () -> {
                        String token = serviceTokenClient.getServiceToken();
                        RestClient.RequestBodySpec spec = restClient.post()
                                .uri("/api/v1/payments/internal/" + paymentId + "/compensate")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                                .contentType(MediaType.APPLICATION_JSON);
                        applyCorrelation(spec);
                        return spec.body(Map.of(
                                "reason", reason != null ? reason : "Order confirmation failure compensation",
                                "expiredDuringConfirmation", expiredDuringConfirmation
                        )).retrieve().body(String.class);
                    })
            ).get();
            JsonNode root = objectMapper.readTree(raw);
            return root.path("success").asBoolean(false);
        } catch (Exception ex) {
            log.debug("Compensation trigger to Payment Service skipped [paymentId={}]: {}", paymentId, ex.getMessage());
            return false;
        }
    }

    private static void applyCorrelation(RestClient.RequestHeadersSpec<?> spec) {
        String corrId = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);
        if (corrId != null && !corrId.isBlank()) {
            spec.header(CorrelationConstants.CORRELATION_ID_HEADER, corrId);
        }
    }
}
