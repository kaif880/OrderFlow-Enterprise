package com.orderflow.order.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;

@ConfigurationProperties(prefix = "orderflow.order")
public class OrderProperties {

    private BigDecimal taxRate = BigDecimal.ZERO;
    private BigDecimal shippingFee = BigDecimal.ZERO;
    private int reservationTtlMinutes = 15;
    private boolean reconciliationEnabled = true;
    private long reconciliationIntervalMs = 30000;
    private long paymentPendingStaleSeconds = 60;
    private long stuckSagaThresholdSeconds = 120;
    private boolean asyncSagaEnabled = false;
    private InventoryClientProperties inventory = new InventoryClientProperties();
    private PaymentClientProperties payment = new PaymentClientProperties();
    private ServiceAuthProperties serviceAuth = new ServiceAuthProperties();

    public BigDecimal getTaxRate() { return taxRate; }
    public void setTaxRate(BigDecimal taxRate) { this.taxRate = taxRate; }
    public BigDecimal getShippingFee() { return shippingFee; }
    public void setShippingFee(BigDecimal shippingFee) { this.shippingFee = shippingFee; }
    public int getReservationTtlMinutes() { return reservationTtlMinutes; }
    public void setReservationTtlMinutes(int reservationTtlMinutes) { this.reservationTtlMinutes = reservationTtlMinutes; }
    public boolean isReconciliationEnabled() { return reconciliationEnabled; }
    public void setReconciliationEnabled(boolean reconciliationEnabled) { this.reconciliationEnabled = reconciliationEnabled; }
    public long getReconciliationIntervalMs() { return reconciliationIntervalMs; }
    public void setReconciliationIntervalMs(long reconciliationIntervalMs) { this.reconciliationIntervalMs = reconciliationIntervalMs; }
    public long getPaymentPendingStaleSeconds() { return paymentPendingStaleSeconds; }
    public void setPaymentPendingStaleSeconds(long paymentPendingStaleSeconds) { this.paymentPendingStaleSeconds = paymentPendingStaleSeconds; }
    public long getStuckSagaThresholdSeconds() { return stuckSagaThresholdSeconds; }
    public void setStuckSagaThresholdSeconds(long stuckSagaThresholdSeconds) { this.stuckSagaThresholdSeconds = stuckSagaThresholdSeconds; }
    public boolean isAsyncSagaEnabled() { return asyncSagaEnabled; }
    public void setAsyncSagaEnabled(boolean asyncSagaEnabled) { this.asyncSagaEnabled = asyncSagaEnabled; }
    public InventoryClientProperties getInventory() { return inventory; }
    public void setInventory(InventoryClientProperties inventory) { this.inventory = inventory; }
    public PaymentClientProperties getPayment() { return payment; }
    public void setPayment(PaymentClientProperties payment) { this.payment = payment; }
    public ServiceAuthProperties getServiceAuth() { return serviceAuth; }
    public void setServiceAuth(ServiceAuthProperties serviceAuth) { this.serviceAuth = serviceAuth; }

    public static class InventoryClientProperties {
        private String baseUrl = "http://localhost:8083";
        private long connectTimeoutMs = 2000;
        private long readTimeoutMs = 4000;
        private int syncMaxAttempts = 3;
        private long syncRetryDelayMs = 150;
        private int intentMaxAttempts = 6;
        private long intentRetryBackoffSeconds = 10;

        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        public long getConnectTimeoutMs() { return connectTimeoutMs; }
        public void setConnectTimeoutMs(long connectTimeoutMs) { this.connectTimeoutMs = connectTimeoutMs; }
        public long getReadTimeoutMs() { return readTimeoutMs; }
        public void setReadTimeoutMs(long readTimeoutMs) { this.readTimeoutMs = readTimeoutMs; }
        public int getSyncMaxAttempts() { return syncMaxAttempts; }
        public void setSyncMaxAttempts(int syncMaxAttempts) { this.syncMaxAttempts = syncMaxAttempts; }
        public long getSyncRetryDelayMs() { return syncRetryDelayMs; }
        public void setSyncRetryDelayMs(long syncRetryDelayMs) { this.syncRetryDelayMs = syncRetryDelayMs; }
        public int getIntentMaxAttempts() { return intentMaxAttempts; }
        public void setIntentMaxAttempts(int intentMaxAttempts) { this.intentMaxAttempts = intentMaxAttempts; }
        public long getIntentRetryBackoffSeconds() { return intentRetryBackoffSeconds; }
        public void setIntentRetryBackoffSeconds(long intentRetryBackoffSeconds) { this.intentRetryBackoffSeconds = intentRetryBackoffSeconds; }
    }

    public static class PaymentClientProperties {
        private String baseUrl = "http://localhost:8084";
        private long connectTimeoutMs = 1500;
        private long readTimeoutMs = 3000;

        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        public long getConnectTimeoutMs() { return connectTimeoutMs; }
        public void setConnectTimeoutMs(long connectTimeoutMs) { this.connectTimeoutMs = connectTimeoutMs; }
        public long getReadTimeoutMs() { return readTimeoutMs; }
        public void setReadTimeoutMs(long readTimeoutMs) { this.readTimeoutMs = readTimeoutMs; }
    }

    public static class ServiceAuthProperties {
        private String authBaseUrl = "http://localhost:8081";
        private String clientId = "order-service";
        private String clientSecret = "";
        private long connectTimeoutMs = 2000;
        private long readTimeoutMs = 3000;
        private long earlyRefreshSeconds = 30;

        public String getAuthBaseUrl() { return authBaseUrl; }
        public void setAuthBaseUrl(String authBaseUrl) { this.authBaseUrl = authBaseUrl; }
        public String getClientId() { return clientId; }
        public void setClientId(String clientId) { this.clientId = clientId; }
        public String getClientSecret() { return clientSecret; }
        public void setClientSecret(String clientSecret) { this.clientSecret = clientSecret; }
        public long getConnectTimeoutMs() { return connectTimeoutMs; }
        public void setConnectTimeoutMs(long connectTimeoutMs) { this.connectTimeoutMs = connectTimeoutMs; }
        public long getReadTimeoutMs() { return readTimeoutMs; }
        public void setReadTimeoutMs(long readTimeoutMs) { this.readTimeoutMs = readTimeoutMs; }
        public long getEarlyRefreshSeconds() { return earlyRefreshSeconds; }
        public void setEarlyRefreshSeconds(long earlyRefreshSeconds) { this.earlyRefreshSeconds = earlyRefreshSeconds; }
    }
}
