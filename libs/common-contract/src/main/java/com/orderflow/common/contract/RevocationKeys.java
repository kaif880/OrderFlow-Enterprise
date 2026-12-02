package com.orderflow.common.contract;

/**
 * Canonical Redis key prefixes for access token revocation and login rate limiting.
 */
public final class RevocationKeys {

    public static final String REVOKED_JTI_PREFIX = "orderflow:auth:revoked:jti:";
    public static final String REVOKED_SESSION_PREFIX = "orderflow:auth:revoked:session:";
    public static final String USER_MIN_IAT_PREFIX = "orderflow:auth:user:min_iat:";
    public static final String LOGIN_RATE_LIMIT_PREFIX = "orderflow:auth:ratelimit:login:";

    private RevocationKeys() {
    }

    public static String jtiKey(String jti) {
        return REVOKED_JTI_PREFIX + jti;
    }

    public static String sessionKey(String sessionId) {
        return REVOKED_SESSION_PREFIX + sessionId;
    }

    public static String userMinIatKey(String userId) {
        return USER_MIN_IAT_PREFIX + userId;
    }

    public static String loginRateLimitKey(String clientIp, String normalizedEmail) {
        return LOGIN_RATE_LIMIT_PREFIX + clientIp + ":" + normalizedEmail;
    }
}
