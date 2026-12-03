package com.orderflow.payment.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.payment.client.OrderClientException.FailureCategory;
import com.orderflow.payment.config.PaymentProperties;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

@Component
public class ServiceTokenClient {

    private final PaymentProperties.ServiceAuthProperties properties;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final ReentrantLock lock = new ReentrantLock();

    private volatile String cachedToken;
    private volatile Instant expiresAt = Instant.EPOCH;

    public ServiceTokenClient(PaymentProperties paymentProperties, ObjectMapper objectMapper) {
        this.properties = paymentProperties.getServiceAuth();
        this.objectMapper = objectMapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) properties.getConnectTimeoutMs());
        factory.setReadTimeout((int) properties.getReadTimeoutMs());
        this.restClient = RestClient.builder()
                .baseUrl(properties.getAuthBaseUrl())
                .requestFactory(factory)
                .build();
    }

    public String getServiceToken() {
        Instant now = Instant.now();
        String existing = cachedToken;
        if (existing != null && now.isBefore(expiresAt.minusSeconds(properties.getEarlyRefreshSeconds()))) {
            return existing;
        }
        lock.lock();
        try {
            now = Instant.now();
            if (cachedToken != null && now.isBefore(expiresAt.minusSeconds(properties.getEarlyRefreshSeconds()))) {
                return cachedToken;
            }
            return fetchNewToken();
        } finally {
            lock.unlock();
        }
    }

    public void invalidate() {
        cachedToken = null;
        expiresAt = Instant.EPOCH;
    }

    private String fetchNewToken() {
        if (properties.getClientSecret() == null || properties.getClientSecret().isBlank()) {
            throw new OrderClientException(
                    FailureCategory.TERMINAL_AUTH, ErrorCode.DOWNSTREAM_UNAVAILABLE, 503,
                    "Payment service-to-service client secret is not configured"
            );
        }
        try {
            RestClient.RequestBodySpec req = restClient.post()
                    .uri("/api/v1/auth/internal/service-token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "clientId", properties.getClientId(),
                            "clientSecret", properties.getClientSecret()
                    ));
            String corrId = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);
            if (corrId != null && !corrId.isBlank()) {
                req.header(CorrelationConstants.CORRELATION_ID_HEADER, corrId);
            }
            String raw = req.retrieve().body(String.class);
            JsonNode data = objectMapper.readTree(raw).path("data");
            String token = data.path("accessToken").asText(null);
            long ttl = data.path("expiresInSeconds").asLong(300);
            if (token == null || token.isBlank()) {
                throw new OrderClientException(
                        FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 502,
                        "Auth Service returned empty internal service token"
                );
            }
            this.cachedToken = token;
            this.expiresAt = Instant.now().plusSeconds(Math.max(30, ttl));
            return token;
        } catch (RestClientResponseException ex) {
            throw new OrderClientException(
                    ex.getStatusCode().value() == 401 || ex.getStatusCode().value() == 403
                            ? FailureCategory.TERMINAL_AUTH : FailureCategory.TRANSIENT_UNAVAILABLE,
                    ErrorCode.DOWNSTREAM_UNAVAILABLE,
                    ex.getStatusCode().value(),
                    "Failed to obtain payment service token: HTTP " + ex.getStatusCode().value(),
                    ex
            );
        } catch (ResourceAccessException ex) {
            throw new OrderClientException(
                    FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 503,
                    "Auth Service unavailable issuing payment token: " + ex.getMessage(),
                    ex
            );
        } catch (OrderClientException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new OrderClientException(
                    FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 502,
                    "Invalid JSON from Auth Service",
                    ex
            );
        }
    }
}
