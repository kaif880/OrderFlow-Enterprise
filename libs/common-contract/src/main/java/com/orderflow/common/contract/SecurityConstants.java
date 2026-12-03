package com.orderflow.common.contract;

import java.util.List;

/**
 * Shared JWT claims, cookie names, and untrusted header sanitization constants.
 */
public final class SecurityConstants {

    public static final String CLAIM_ROLES = "roles";
    public static final String CLAIM_SCOPES = "scopes";
    public static final String CLAIM_TOKEN_TYPE = "token_type";
    public static final String CLAIM_EMAIL = "email";
    public static final String CLAIM_FULL_NAME = "fullName";
    public static final String CLAIM_SESSION_ID = "sid";

    public static final String TOKEN_TYPE_SERVICE = "SERVICE";
    public static final String SCOPE_INVENTORY_ORCHESTRATION = "INVENTORY_ORCHESTRATION";
    public static final String SCOPE_PAYMENT_ORCHESTRATION = "PAYMENT_ORCHESTRATION";
    public static final String SCOPE_ORDER_ORCHESTRATION = "ORDER_ORCHESTRATION";

    public static final String REFRESH_COOKIE_NAME = "orderflow_refresh_token";
    public static final String CSRF_COOKIE_NAME = "XSRF-TOKEN";
    public static final String CSRF_HEADER_NAME = "X-XSRF-TOKEN";

    public static final String AUTH_COOKIE_PATH = "/api/v1/auth";

    /**
     * Headers that external callers must never be allowed to spoof downstream.
     */
    public static final List<String> UNTRUSTED_IDENTITY_HEADERS = List.of(
            "X-User-Id",
            "X-User-Email",
            "X-User-Roles",
            "X-Session-Id",
            "X-Forwarded-User",
            "X-Auth-User",
            "X-Remote-User"
    );

    private SecurityConstants() {
    }
}
