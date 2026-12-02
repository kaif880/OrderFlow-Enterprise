package com.orderflow.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Configuration properties for API Gateway service discovery, probe timeouts, and CORS origins.
 */
@ConfigurationProperties(prefix = "orderflow.gateway")
public class GatewayPlatformProperties {

    private String version = "0.1.0-SNAPSHOT";
    private String phase = "Phase 1 - Project Foundation";
    private long healthProbeTimeoutMs = 2000;
    private List<String> corsAllowedOrigins = List.of("http://localhost:5174", "http://127.0.0.1:5174");
    private List<ServiceTarget> services = new ArrayList<>();

    public String getVersion() {
        return version;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public String getPhase() {
        return phase;
    }

    public void setPhase(String phase) {
        this.phase = phase;
    }

    public long getHealthProbeTimeoutMs() {
        return healthProbeTimeoutMs;
    }

    public void setHealthProbeTimeoutMs(long healthProbeTimeoutMs) {
        this.healthProbeTimeoutMs = healthProbeTimeoutMs;
    }

    public List<String> getCorsAllowedOrigins() {
        return corsAllowedOrigins;
    }

    public void setCorsAllowedOrigins(List<String> corsAllowedOrigins) {
        this.corsAllowedOrigins = corsAllowedOrigins;
    }

    public List<ServiceTarget> getServices() {
        return services;
    }

    public void setServices(List<ServiceTarget> services) {
        this.services = services;
    }

    public static class ServiceTarget {
        private String id;
        private String displayName;
        private int port;
        private String baseUrl;

        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }

        public String getDisplayName() {
            return displayName;
        }

        public void setDisplayName(String displayName) {
            this.displayName = displayName;
        }

        public int getPort() {
            return port;
        }

        public void setPort(int port) {
            this.port = port;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }
    }
}
