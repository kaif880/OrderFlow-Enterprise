package com.orderflow.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "orderflow.payment")
public class PaymentProperties {

    private boolean reconciliationEnabled = true;
    private long reconciliationIntervalMs = 30000;
    private long reconciliationInitialDelayMs = 12000;
    private int intentMaxAttempts = 5;
    private long intentRetryBackoffSeconds = 10;
    private int syncMaxAttempts = 2;
    private long syncRetryDelayMs = 120;
    private boolean asyncConfirmationEnabled = false;
    private SimulationProperties simulation = new SimulationProperties();
    private OrderClientProperties order = new OrderClientProperties();
    private ServiceAuthProperties serviceAuth = new ServiceAuthProperties();

    public boolean isReconciliationEnabled() { return reconciliationEnabled; }
    public void setReconciliationEnabled(boolean reconciliationEnabled) { this.reconciliationEnabled = reconciliationEnabled; }
    public long getReconciliationIntervalMs() { return reconciliationIntervalMs; }
    public void setReconciliationIntervalMs(long reconciliationIntervalMs) { this.reconciliationIntervalMs = reconciliationIntervalMs; }
    public long getReconciliationInitialDelayMs() { return reconciliationInitialDelayMs; }
    public void setReconciliationInitialDelayMs(long reconciliationInitialDelayMs) { this.reconciliationInitialDelayMs = reconciliationInitialDelayMs; }
    public int getIntentMaxAttempts() { return intentMaxAttempts; }
    public void setIntentMaxAttempts(int intentMaxAttempts) { this.intentMaxAttempts = intentMaxAttempts; }
    public long getIntentRetryBackoffSeconds() { return intentRetryBackoffSeconds; }
    public void setIntentRetryBackoffSeconds(long intentRetryBackoffSeconds) { this.intentRetryBackoffSeconds = intentRetryBackoffSeconds; }
    public int getSyncMaxAttempts() { return syncMaxAttempts; }
    public void setSyncMaxAttempts(int syncMaxAttempts) { this.syncMaxAttempts = syncMaxAttempts; }
    public long getSyncRetryDelayMs() { return syncRetryDelayMs; }
    public void setSyncRetryDelayMs(long syncRetryDelayMs) { this.syncRetryDelayMs = syncRetryDelayMs; }
    public boolean isAsyncConfirmationEnabled() { return asyncConfirmationEnabled; }
    public void setAsyncConfirmationEnabled(boolean asyncConfirmationEnabled) { this.asyncConfirmationEnabled = asyncConfirmationEnabled; }
    public SimulationProperties getSimulation() { return simulation; }
    public void setSimulation(SimulationProperties simulation) { this.simulation = simulation; }
    public OrderClientProperties getOrder() { return order; }
    public void setOrder(OrderClientProperties order) { this.order = order; }
    public ServiceAuthProperties getServiceAuth() { return serviceAuth; }
    public void setServiceAuth(ServiceAuthProperties serviceAuth) { this.serviceAuth = serviceAuth; }

    public static class SimulationProperties {
        private boolean controlsEnabled = false;
        private int temporaryFailureCount = 1;
        private long simulatedLatencyMs = 15;

        public boolean isControlsEnabled() { return controlsEnabled; }
        public void setControlsEnabled(boolean controlsEnabled) { this.controlsEnabled = controlsEnabled; }
        public int getTemporaryFailureCount() { return temporaryFailureCount; }
        public void setTemporaryFailureCount(int temporaryFailureCount) { this.temporaryFailureCount = temporaryFailureCount; }
        public long getSimulatedLatencyMs() { return simulatedLatencyMs; }
        public void setSimulatedLatencyMs(long simulatedLatencyMs) { this.simulatedLatencyMs = simulatedLatencyMs; }
    }

    public static class OrderClientProperties {
        private String baseUrl = "http://localhost:8082";
        private long connectTimeoutMs = 2000;
        private long readTimeoutMs = 5000;
        private int syncMaxAttempts = 3;
        private long syncRetryDelayMs = 150;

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
    }

    public static class ServiceAuthProperties {
        private String authBaseUrl = "http://localhost:8081";
        private String clientId = "payment-service";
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
