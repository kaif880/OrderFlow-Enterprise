package com.orderflow.order.client;

import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.ServiceTokenExchange;
import com.orderflow.order.config.OrderProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Instant;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Obtains and caches short-lived least-privilege RS256 service JWTs from Auth Service
 * using client credentials. Never stores or forwards human user access tokens.
 */
@Component
public class ServiceTokenClient {

    private static final Logger log = LoggerFactory.getLogger(ServiceTokenClient.class);

    private final OrderProperties.ServiceAuthProperties properties;
    private final RestClient restClient;
    private final ReentrantLock lock = new ReentrantLock();

    private volatile String cachedToken;
    private volatile Instant expiresAt = Instant.EPOCH;

    public ServiceTokenClient(OrderProperties orderProperties) {
        this.properties = orderProperties.getServiceAuth();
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
            throw new InventoryClientException(
                    InventoryClientException.FailureCategory.TERMINAL_AUTH,
                    ErrorCode.DOWNSTREAM_UNAVAILABLE,
                    503,
                    "Order service-to-service client secret is not configured"
            );
        }

        try {
            RestClient.RequestBodySpec req = restClient.post()
                    .uri("/api/v1/auth/internal/service-token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ServiceTokenExchange.Request(properties.getClientId(), properties.getClientSecret()));
            String corrId = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);
            if (corrId != null && !corrId.isBlank()) {
                req.header(CorrelationConstants.CORRELATION_ID_HEADER, corrId);
            }

            ApiResponse<ServiceTokenExchange.Response> response = req.retrieve()
                    .body(new ParameterizedTypeReference<>() { });
            ServiceTokenExchange.Response data = response != null && response.success() ? response.data() : null;
            String token = data == null ? null : data.accessToken();
            long ttl = data == null || data.expiresInSeconds() == null ? 300 : data.expiresInSeconds();
            if (token == null || token.isBlank()) {
                throw new InventoryClientException(
                        InventoryClientException.FailureCategory.TRANSIENT_UNAVAILABLE,
                        ErrorCode.DOWNSTREAM_UNAVAILABLE,
                        502,
                        "Auth Service returned empty internal service token"
                );
            }
            this.cachedToken = token;
            this.expiresAt = Instant.now().plusSeconds(ttl);
            return token;
        } catch (RestClientResponseException ex) {
            int code = ex.getStatusCode().value();
            InventoryClientException.FailureCategory cat = (code == 401 || code == 403)
                    ? InventoryClientException.FailureCategory.TERMINAL_AUTH
                    : InventoryClientException.FailureCategory.TRANSIENT_UNAVAILABLE;
            log.error("Service token acquisition failed [status={}]", code);
            throw new InventoryClientException(cat, ErrorCode.DOWNSTREAM_UNAVAILABLE, code,
                    "Unable to authenticate service principal with Auth Service (" + code + ")");
        } catch (ResourceAccessException ex) {
            throw new InventoryClientException(
                    InventoryClientException.FailureCategory.TRANSIENT_UNAVAILABLE,
                    ErrorCode.DOWNSTREAM_UNAVAILABLE,
                    503,
                    "Auth Service unreachable during service token issuance: " + ex.getMessage(),
                    ex
            );
        } catch (InventoryClientException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new InventoryClientException(
                    InventoryClientException.FailureCategory.TRANSIENT_UNAVAILABLE,
                    ErrorCode.DOWNSTREAM_UNAVAILABLE,
                    502,
                    "Failed parsing service token response"
            );
        }
    }
}
