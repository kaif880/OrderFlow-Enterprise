# OrderFlow Enterprise — Authentication & Session Flows

## 1. Asymmetric RS256 Login, CSRF & HttpOnly Refresh Issuance

```mermaid
sequenceDiagram
    autonumber
    actor Op as Operator Browser
    participant UI as React Operations Console
    participant GW as API Gateway (:8080)
    participant Auth as Auth Service (:8081)
    participant PG as PostgreSQL (orderflow_auth)
    participant Redis as Redis (:6380)

    Op->>UI: Submit email + password on /login
    UI->>GW: POST /api/v1/auth/login (credentials: include)
    GW->>Auth: Proxy login request (X-User-* stripped)
    Auth->>Redis: Check rate limit key (ip:email)
    Auth->>PG: Fetch user + roles & verify BCrypt(12) hash
    alt Valid active user
        Auth->>Redis: Clear rate limit window
        Auth->>PG: Store SHA-256(refreshToken) + family_id
        Auth->>Auth: Sign RS256 JWT (iss, aud, sub, jti, sid, roles, exp=900s)
        Auth->>PG: Commit LOGIN_SUCCESS audit event
        Auth-->>GW: 200 OK + Set-Cookie orderflow_refresh_token (HttpOnly), XSRF-TOKEN
        GW-->>UI: JSON TokenSessionResponse (accessToken in React memory only)
    else Invalid credentials / disabled / rate-limited
        Auth->>Redis: Increment failure window (5 max / 60s)
        Auth->>PG: Commit LOGIN_FAILURE or RATE_LIMIT_EXCEEDED (REQUIRES_NEW tx)
        Auth-->>GW: 401 UNAUTHORIZED / 403 FORBIDDEN / 429 RATE_LIMIT_EXCEEDED
        GW-->>UI: Error envelope
    end
```

## 2. Silent Refresh Rotation, Concurrency Lock & Reuse Compromise Revocation

```mermaid
sequenceDiagram
    autonumber
    participant UI as Operations Console (In-Memory Token Expired / Reload)
    participant GW as API Gateway (:8080)
    participant Auth as Auth Service (:8081)
    participant PG as PostgreSQL (PESSIMISTIC_WRITE)
    participant Redis as Redis (:6380)

    UI->>GW: POST /api/v1/auth/refresh (Cookie + X-XSRF-TOKEN header)
    GW->>Auth: Forward POST /api/v1/auth/refresh
    Auth->>Auth: Constant-time verify XSRF-TOKEN == X-XSRF-TOKEN
    Auth->>PG: SELECT ... FOR UPDATE BY SHA-256(refreshToken)
    alt Fresh unused & non-revoked refresh token
        Auth->>PG: Mark old token usedAt + replacedByTokenId, insert new rotated hash
        Auth->>Auth: Issue new RS256 JWT (same family sid, new jti)
        Auth-->>UI: 200 OK + rotated cookies + new in-memory accessToken
    else Replay of already used token (REUSE DETECTED)
        Auth->>PG: Revoke entire family_id (same txn, noRollbackFor)
        Auth->>Redis: SET orderflow:auth:revoked:session:<family_id>
        Auth->>PG: Record TOKEN_REUSE_DETECTED audit event (REQUIRES_NEW)
        Auth-->>UI: 401 UNAUTHORIZED + clear cookies
    end
```

## 3. Logout, Logout-All, Deactivation & Immediate Downstream Enforcement

When an operator clicks **Sign Out**, **Sign Out All Sessions**, or **Change Password**, or an administrator calls `PATCH /users/{id}/deactivate` or `PUT /users/{id}/roles`:
1. `auth-service` revokes affected rows in `refresh_tokens`.
2. `RedisRevocationService` publishes `orderflow:auth:revoked:jti:*`, `orderflow:auth:revoked:session:*`, or `orderflow:auth:user:min_iat:*` with appropriate TTL.
3. Subsequent requests carrying previously issued access tokens hit `ReactiveTokenRevocationService` at the API Gateway **and** `RedisTokenRevocationChecker` at every downstream microservice — rejecting stale tokens immediately with `401 UNAUTHORIZED` even if called directly on port `8081..8085`.

## 4. Secure First-Admin Provisioning (No Hardcoded Credentials)

1. Generate RSA keys and gitignored `.env` secrets:
   ```powershell
   pwsh ./scripts/init-env.ps1
   ```
   To append missing Phase 2 keys to an existing Phase 1 `.env` and generate `.local/keys/jwt-private.pem` + `.local/keys/jwt-public.pem`:
   ```powershell
   pwsh -NoProfile -File ./scripts/init-env.ps1 -AppendMissing
   ```
2. `init-env.ps1` generates a 2048-bit RSA keypair inside gitignored `.local/keys/` and configures `ORDERFLOW_BOOTSTRAP_ADMIN_EMAIL`, `ORDERFLOW_BOOTSTRAP_ADMIN_NAME`, and a randomized `ORDERFLOW_BOOTSTRAP_ADMIN_PASSWORD` in `.env` (never committed).
3. On first startup of `auth-service`, `AdminBootstrapRunner` runs transactionally inside `dev` / non-empty `ADMIN` check:
   - If zero `ADMIN` users exist and valid bootstrap env vars are present, it validates password strength via `PasswordPolicyValidator`, encodes via `BCryptPasswordEncoder(12)`, saves the `ADMIN` account, and logs `ADMIN_BOOTSTRAP` in `security_audit_events`.
   - If an `ADMIN` already exists, bootstrap is idempotently skipped without error.
