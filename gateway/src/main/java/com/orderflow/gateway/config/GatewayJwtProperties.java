package com.orderflow.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Gateway RS256 JWT verification and Redis revocation properties.
 */
@ConfigurationProperties(prefix = "orderflow.security.jwt")
public class GatewayJwtProperties {

    private boolean enabled = true;
    private String issuer = "https://auth.orderflow.local";
    private String audience = "orderflow-api";
    private String publicKeyPem;
    private String publicKeyPath;
    private boolean allowEphemeralTestKey = false;
    private long clockSkewSeconds = 30;
    private Revocation revocation = new Revocation();

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getIssuer() { return issuer; }
    public void setIssuer(String issuer) { this.issuer = issuer; }
    public String getAudience() { return audience; }
    public void setAudience(String audience) { this.audience = audience; }
    public String getPublicKeyPem() { return publicKeyPem; }
    public void setPublicKeyPem(String publicKeyPem) { this.publicKeyPem = publicKeyPem; }
    public String getPublicKeyPath() { return publicKeyPath; }
    public void setPublicKeyPath(String publicKeyPath) { this.publicKeyPath = publicKeyPath; }
    public boolean isAllowEphemeralTestKey() { return allowEphemeralTestKey; }
    public void setAllowEphemeralTestKey(boolean allowEphemeralTestKey) { this.allowEphemeralTestKey = allowEphemeralTestKey; }
    public long getClockSkewSeconds() { return clockSkewSeconds; }
    public void setClockSkewSeconds(long clockSkewSeconds) { this.clockSkewSeconds = clockSkewSeconds; }
    public Revocation getRevocation() { return revocation; }
    public void setRevocation(Revocation revocation) { this.revocation = revocation; }

    public static class Revocation {
        private boolean enabled = true;
        private boolean failClosed = true;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public boolean isFailClosed() { return failClosed; }
        public void setFailClosed(boolean failClosed) { this.failClosed = failClosed; }
    }
}
