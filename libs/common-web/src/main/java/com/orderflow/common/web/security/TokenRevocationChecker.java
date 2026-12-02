package com.orderflow.common.web.security;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Verifies whether a cryptographically valid JWT has been revoked via Redis or session invalidation.
 */
public interface TokenRevocationChecker {

    OAuth2Error REVOKED_TOKEN_ERROR = new OAuth2Error("invalid_token", "Token or session has been revoked", null);
    OAuth2Error REVOCATION_UNAVAILABLE_ERROR = new OAuth2Error("revocation_unavailable", "Token revocation store is unavailable", null);

    /**
     * Returns null if active, or an {@link OAuth2Error} describing revocation or store unavailability.
     */
    OAuth2Error validate(Jwt jwt);
}
