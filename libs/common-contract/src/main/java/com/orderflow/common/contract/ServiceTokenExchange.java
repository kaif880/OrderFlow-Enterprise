package com.orderflow.common.contract;

/** Internal service-token wire contract. Descriptions are safe for HTTP debug logging. */
public final class ServiceTokenExchange {
    private ServiceTokenExchange() { }

    public record Request(String clientId, String clientSecret) {
        @Override
        public String toString() {
            return "ServiceTokenExchange.Request[REDACTED]";
        }
    }

    public record Response(String accessToken, Long expiresInSeconds) {
        @Override
        public String toString() {
            return "ServiceTokenExchange.Response[REDACTED]";
        }
    }
}
