package com.orderflow.common.web;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Metadata properties describing a running OrderFlow microservice.
 */
@ConfigurationProperties(prefix = "orderflow.service")
public class ServiceMetadataProperties {

    private String id = "unknown-service";
    private String displayName = "OrderFlow Service";
    private String version = "0.1.0-SNAPSHOT";
    private String phase = "Phase 1 - Project Foundation";
    private String description = "OrderFlow Enterprise Microservice";
    private String infrastructureMode = "STANDALONE";
    private List<String> capabilities = List.of();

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

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getInfrastructureMode() {
        return infrastructureMode;
    }

    public void setInfrastructureMode(String infrastructureMode) {
        this.infrastructureMode = infrastructureMode;
    }

    public List<String> getCapabilities() {
        return capabilities;
    }

    public void setCapabilities(List<String> capabilities) {
        this.capabilities = capabilities;
    }
}
