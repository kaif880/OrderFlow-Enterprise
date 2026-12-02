package com.orderflow.common.web.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Shared RS256 JWT verification and Redis revocation settings for OrderFlow services.
 */
@ConfigurationProperties(prefix = "orderflow.security.jwt")
public class OrderFlowJwtProperties {

    private boolean enabled = true;
    private String issuer = "https://auth.orderflow.local";
    private String audience = "orderflow-api";
    private String publicKeyPem;
    private String publicKeyPath;
    private String jwkSetUri;
    private boolean allowEphemeralTestKey = false;
    private long clockSkewSeconds = 30;
    private RevocationProperties revocation = new RevocationProperties();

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
    public String getJwkSetUri() { return jwkSetUri; }
    public void setJwkSetUri(String jwkSetUri) { this.jwkSetUri = jwkSetUri; }
    public boolean isAllowEphemeralTestKey() { return allowEphemeralTestKey; }
    public void setAllowEphemeralTestKey(boolean allowEphemeralTestKey) { this.allowEphemeralTestKey = allowEphemeralTestKey; }
    public long getClockSkewSeconds() { return clockSkewSeconds; }
    public void setClockSkewSeconds(long clockSkewSeconds) { this.clockSkewSeconds = clockSkewSeconds; }
    public RevocationProperties getRevocation() { return revocation; }
    public void setRevocation(RevocationProperties revocation) { this.revocation = revocation; }

    public static class RevocationProperties {
        private boolean enabled = true;
        private boolean failClosed = true;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public boolean isFailClosed() { return failClosed; }
        public void setFailClosed(boolean failClosed) { this.failClosed = failClosed; }
    }
}
