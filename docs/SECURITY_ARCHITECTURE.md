# OrderFlow Enterprise — Security Architecture (Phase 2)

## 1. Security Objectives & Defense-in-Depth Model

OrderFlow Enterprise enforces zero-trust identity verification at both the reactive API Gateway edge (`:8080`) and every downstream Servlet microservice (`auth-service :8081`, `order-service :8082`, `inventory-service :8083`, `payment-service :8084`, `notification-service :8085`). Compromising or bypassing the Gateway never bypasses authentication or RBAC authorization because downstream services independently verify signed RS256 JWTs, enforce Redis-backed revocation checks, and strip untrusted identity headers.

```mermaid
flowchart TB
    Browser["Operations Console (React + TS :5174)<br/>Access token in React memory only<br/>HttpOnly Refresh Cookie + X-XSRF-TOKEN"]
    Gateway["API Gateway (:8080, WebFlux)<br/>1. UntrustedIdentityHeaderWebFilter<br/>2. CORS Allowlist (withCredentials)<br/>3. RS256 JWT + iss/aud/exp/sub/sid check<br/>4. ReactiveTokenRevocationService (Redis fail-closed)"]
    Auth["Auth Service (:8081)<br/>BCrypt(12) + LoginRateLimiter<br/>RS256 Signer + JWKS + Pessimistic Refresh Lock<br/>REQUIRES_NEW SecurityAuditService"]
    Downstream["Downstream Services (:8082..:8085)<br/>Order / Inventory / Payment / Notification<br/>1. UntrustedIdentityHeaderFilter<br/>2. Independent RS256 NimbusJwtDecoder<br/>3. RedisTokenRevocationChecker (fail-closed)<br/>4. Method & URL RBAC (@EnableMethodSecurity)"]
    PG_Auth[("PostgreSQL orderflow_auth :5434<br/>users, roles, user_roles, refresh_tokens, security_audit_events")]
    Redis[("Redis :6380<br/>Revoked JTI / Session / User Cutoff<br/>Login Rate-Limit Windows")]

    Browser -->|"HTTPS/HTTP + Bearer + Credentials"| Gateway
    Gateway --> Auth
    Gateway --> Downstream
    Auth --> PG_Auth
    Auth --> Redis
    Gateway --> Redis
    Downstream --> Redis
```

## 2. Cryptographic & Token Design

| Mechanism | Configuration / Standard | Rationale |
| --- | --- | --- |
| Access Token Signature | Asymmetric `RS256` (2048-bit RSA) via `RsaKeyProvider` & `NimbusJwtEncoder` | Private signing key stays exclusively inside `auth-service`; verifiers only hold the public key or JWKS |
| Access Token Claims | `iss`, `aud`, `sub`, `jti`, `sid`, `email`, `fullName`, `roles`, `iat`, `nbf`, `exp` | Short-lived (`900s` default); binds every JWT to a user ID, JTI, and refresh family session ID (`sid`) |
| Strict Validation Rules | `JwtTimestampValidator(30s skew)`, `JwtIssuerValidator`, required audience (`orderflow-api`), required `sub`/`jti`/`sid`/`roles` | Rejects expired tokens, algorithm substitution (`HS256`), untrusted issuers, and cross-service audience confusion |
| Refresh Token Storage | CSPRNG opaque token delivered in `HttpOnly`, `SameSite=Lax` cookie scoped to `/api/v1/auth`; SHA-256 hex digest persisted in PostgreSQL `refresh_tokens` | Plaintext refresh tokens are never persisted in database columns or logs; JS code cannot read the refresh cookie |
| Refresh Concurrency & Reuse Detection | `@Lock(LockModeType.PESSIMISTIC_WRITE)` (`SELECT ... FOR UPDATE`) on `token_hash` | Serializes concurrent refresh attempts; replaying a rotated token revokes the entire `family_id` in DB + Redis and audits `TOKEN_REUSE_DETECTED` |
| Password Storage & Policy | `BCryptPasswordEncoder(12)` + `PasswordPolicyValidator` | Requires length >= 12, upper, lower, digit, and special characters; no default fallback passwords in repo or runtime |

## 3. Revocation, Rate Limiting & Failure Semantics

### Redis Access Token Revocation (`RevocationKeys`)
Because short-lived access tokens remain cryptographically valid until `exp`, immediate invalidation uses Redis keys with bounded TTLs:
- `orderflow:auth:revoked:jti:<jti>`: individual JWT revoked on logout / password rotation (`TTL = remaining lifetime`).
- `orderflow:auth:revoked:session:<familyId>`: entire session family revoked on logout or refresh-token reuse (`TTL = accessTokenTtl + 60s`).
- `orderflow:auth:user:min_iat:<userId>`: epoch-ms cutoff watermark invalidated across all sessions on `logout-all`, `change-password`, `deactivateUser`, or `updateRoles`.

**Fail-Closed Revocation Guarantee:** Both `ReactiveTokenRevocationService` (Gateway) and `RedisTokenRevocationChecker` (Servlet services) default to `fail-closed: true`. When Redis is unavailable during verification while revocation is enabled, the service rejects the request with `503 Service Unavailable` (`DOWNSTREAM_UNAVAILABLE`) rather than silently accepting potentially revoked JWTs. `OrderFlowSecurityAutoConfiguration` explicitly orders after `RedisAutoConfiguration` (`afterName = "...RedisAutoConfiguration"`) and fails closed if `StringRedisTemplate` is unexpectedly absent while revocation is enabled.

### Redis Login Rate Limiting (`LoginRateLimiter`)
- Keyed per client IP + normalized email (`orderflow:auth:ratelimit:login:<ip>:<email>`), default 5 failed attempts per 60-second window.
- Successful authentication clears the failure counter immediately (`clearFailures`).
- Exceeding threshold returns `429 Too Many Requests` (`RATE_LIMIT_EXCEEDED`) and records a `RATE_LIMIT_EXCEEDED` audit event.
- Explicit Redis outage policy via `orderflow.auth.rate-limit.redis-failure-mode`:
  - `FALLBACK_LOCAL` (default): enforces bounded in-memory sliding-window throttling on the `auth-service` instance while logging warnings.
  - `FAIL_CLOSED`: fails login attempts cleanly with `503 Service Unavailable` (`DOWNSTREAM_UNAVAILABLE`) when distributed rate state is unreachable.

## 4. Network Edge & Untrusted Header Protection

1. **Identity Header Sanitization:** `UntrustedIdentityHeaderWebFilter` (Gateway) and `UntrustedIdentityHeaderFilter` (Servlet services) strip external `X-User-Id`, `X-User-Email`, `X-User-Roles`, `X-Session-Id`, `X-Forwarded-User`, `X-Auth-User`, and `X-Remote-User` before Spring Security filter chains evaluate authorization.
2. **Restrictive CORS:** Gateway allows only configured console origins (`http://localhost:5174`, `http://127.0.0.1:5174`), `allowCredentials = true`, explicit methods, and explicit headers (`Authorization`, `Content-Type`, `X-Correlation-Id`, `X-Requested-With`, `X-XSRF-TOKEN`).
3. **Double-Submit CSRF Protection:** Cookie-authenticated endpoints (`POST /api/v1/auth/refresh` and `POST /api/v1/auth/logout` when refresh cookie is present) validate constant-time equality between cookie `XSRF-TOKEN` and request header `X-XSRF-TOKEN`.
4. **Actuator & OpenAPI Hardening:** Only minimal `/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness` (`show-details: when_authorized`) and `/.well-known/jwks.json` are unauthenticated. `/actuator/**`, `/v3/api-docs/**`, and `/swagger-ui/**` require `ROLE_ADMIN`. Default Spring Boot generated security passwords are completely disabled across every service.
5. **Immutable Audit Trail:** `SecurityAuditService` writes security events (`LOGIN_SUCCESS`, `LOGIN_FAILURE`, `RATE_LIMIT_EXCEEDED`, `TOKEN_REUSE_DETECTED`, `LOGOUT`, `LOGOUT_ALL`, `PASSWORD_CHANGED`, `USER_CREATED`, `USER_ACTIVATED`, `USER_DEACTIVATED`, `USER_ROLES_UPDATED`, `ADMIN_BOOTSTRAP`, `AUTHZ_DENIED`) using `Propagation.REQUIRES_NEW` so failed attempts commit reliably without logging passwords, secrets, or tokens.
