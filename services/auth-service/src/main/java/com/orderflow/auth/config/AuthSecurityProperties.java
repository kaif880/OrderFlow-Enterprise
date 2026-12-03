package com.orderflow.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Auth-service specific asymmetric JWT signing, cookie, rate-limit, and first-admin bootstrap configuration.
 */
@ConfigurationProperties(prefix = "orderflow.auth")
public class AuthSecurityProperties {

    private String privateKeyPem;
    private String privateKeyPath;
    private String keyId = "orderflow-rsa-1";
    private long accessTokenTtlSeconds = 900;
    private long refreshTokenTtlSeconds = 604800;
    private boolean cookieSecure = false;
    private String cookieSameSite = "Lax";
    private RateLimitProperties rateLimit = new RateLimitProperties();
    private BootstrapAdminProperties bootstrapAdmin = new BootstrapAdminProperties();
    private ServiceClientProperties serviceClient = new ServiceClientProperties();
    private ServiceClientProperties paymentServiceClient = new ServiceClientProperties("payment-service");

    public String getPrivateKeyPem() { return privateKeyPem; }
    public void setPrivateKeyPem(String privateKeyPem) { this.privateKeyPem = privateKeyPem; }
    public String getPrivateKeyPath() { return privateKeyPath; }
    public void setPrivateKeyPath(String privateKeyPath) { this.privateKeyPath = privateKeyPath; }
    public String getKeyId() { return keyId; }
    public void setKeyId(String keyId) { this.keyId = keyId; }
    public long getAccessTokenTtlSeconds() { return accessTokenTtlSeconds; }
    public void setAccessTokenTtlSeconds(long accessTokenTtlSeconds) { this.accessTokenTtlSeconds = accessTokenTtlSeconds; }
    public long getRefreshTokenTtlSeconds() { return refreshTokenTtlSeconds; }
    public void setRefreshTokenTtlSeconds(long refreshTokenTtlSeconds) { this.refreshTokenTtlSeconds = refreshTokenTtlSeconds; }
    public boolean isCookieSecure() { return cookieSecure; }
    public void setCookieSecure(boolean cookieSecure) { this.cookieSecure = cookieSecure; }
    public String getCookieSameSite() { return cookieSameSite; }
    public void setCookieSameSite(String cookieSameSite) { this.cookieSameSite = cookieSameSite; }
    public RateLimitProperties getRateLimit() { return rateLimit; }
    public void setRateLimit(RateLimitProperties rateLimit) { this.rateLimit = rateLimit; }
    public BootstrapAdminProperties getBootstrapAdmin() { return bootstrapAdmin; }
    public void setBootstrapAdmin(BootstrapAdminProperties bootstrapAdmin) { this.bootstrapAdmin = bootstrapAdmin; }
    public ServiceClientProperties getServiceClient() { return serviceClient; }
    public void setServiceClient(ServiceClientProperties serviceClient) { this.serviceClient = serviceClient; }
    public ServiceClientProperties getPaymentServiceClient() { return paymentServiceClient; }
    public void setPaymentServiceClient(ServiceClientProperties paymentServiceClient) { this.paymentServiceClient = paymentServiceClient; }

    public enum RedisFailureMode {
        FALLBACK_LOCAL,
        FAIL_CLOSED
    }

    public static class RateLimitProperties {
        private boolean enabled = true;
        private int maxAttempts = 5;
        private long windowSeconds = 60;
        private RedisFailureMode redisFailureMode = RedisFailureMode.FALLBACK_LOCAL;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public int getMaxAttempts() { return maxAttempts; }
        public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
        public long getWindowSeconds() { return windowSeconds; }
        public void setWindowSeconds(long windowSeconds) { this.windowSeconds = windowSeconds; }
        public RedisFailureMode getRedisFailureMode() { return redisFailureMode; }
        public void setRedisFailureMode(RedisFailureMode redisFailureMode) { this.redisFailureMode = redisFailureMode; }
    }

    public static class BootstrapAdminProperties {
        private String email;
        private String password;
        private String fullName = "Platform Administrator";

        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
        public String getFullName() { return fullName; }
        public void setFullName(String fullName) { this.fullName = fullName; }
    }

    public static class ServiceClientProperties {
        private String clientId = "order-service";
        private String clientSecret = "";
        private long tokenTtlSeconds = 300;

        public ServiceClientProperties() {
        }

        public ServiceClientProperties(String clientId) {
            this.clientId = clientId;
        }

        public String getClientId() { return clientId; }
        public void setClientId(String clientId) { this.clientId = clientId; }
        public String getClientSecret() { return clientSecret; }
        public void setClientSecret(String clientSecret) { this.clientSecret = clientSecret; }
        public long getTokenTtlSeconds() { return tokenTtlSeconds; }
        public void setTokenTtlSeconds(long tokenTtlSeconds) { this.tokenTtlSeconds = tokenTtlSeconds; }
    }
}
