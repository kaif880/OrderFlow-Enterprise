# OrderFlow Enterprise — RBAC Permission Matrix

OrderFlow enforces deny-by-default authorization across API Gateway (`SecurityConfig`), Auth Service (`AuthSecurityConfig` + `@PreAuthorize`), and every downstream microservice (`OrderFlowSecurityAutoConfiguration`), alongside role-aware UI filtering in [rbac.ts](../frontend/src/config/rbac.ts).

## 1. Canonical Roles (`roles` table & `SecurityRole`)

| Role | Responsibility Scope |
| --- | --- |
| `ADMIN` | Full platform security, user provisioning, role assignment, audit trail access, Actuator & OpenAPI introspection, and all operational modules |
| `OPERATIONS_MANAGER` | Operational oversight of orders, inventory, warehouses, transaction ledger, domain events, incidents, security audit visibility, and system settings |
| `INVENTORY_MANAGER` | Warehouse and inventory stock control, fulfillment visibility, incident triage, and read access to orders |
| `FINANCE_MANAGER` | Payment workflows, financial transaction ledgers, payment/order visibility, and audit log review |
| `VIEWER` | Read-only operational visibility into platform overview, orders, inventory, and warehouses |

## 2. Backend Endpoint Permission Matrix

| Endpoint Pattern | HTTP Method | Required Authentication / Role | Enforcement Point |
| --- | --- | --- | --- |
| `/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness` | `GET` | Public (`show-details: when_authorized`) | Gateway & Services |
| `/.well-known/jwks.json`, `/api/v1/auth/.well-known/jwks.json` | `GET` | Public (RSA public keys only) | Gateway & Auth Service |
| `/api/v1/auth/login` | `POST` | Public (rate-limited by IP + email) | Gateway & Auth Service |
| `/api/v1/auth/refresh`, `/api/v1/auth/logout` | `POST` | HttpOnly refresh cookie + `X-XSRF-TOKEN` double-submit CSRF | Gateway & Auth Service |
| `/api/v1/auth/me` | `GET` | Any authenticated valid RS256 user | Auth Service |
| `/api/v1/auth/logout-all`, `/api/v1/auth/change-password` | `POST` | Any authenticated active RS256 user | Auth Service |
| `/api/v1/auth/admin/users`, `/api/v1/auth/admin/roles` | `GET`, `POST` | `ROLE_ADMIN` | Gateway & Auth Service (`@PreAuthorize("hasRole('ADMIN')")`) |
| `/api/v1/auth/admin/users/{id}/activate`, `/deactivate` | `PATCH` | `ROLE_ADMIN` | Gateway & Auth Service (`@PreAuthorize("hasRole('ADMIN')")`) |
| `/api/v1/auth/admin/users/{id}/roles` | `PUT` | `ROLE_ADMIN` | Gateway & Auth Service (`@PreAuthorize("hasRole('ADMIN')")`) |
| `/api/v1/auth/admin/audit-events` | `GET` | `ROLE_ADMIN` (backend admin API) | Gateway & Auth Service (`@PreAuthorize("hasRole('ADMIN')")`) |
| `/api/v1/system/info`, `/api/v1/system/security-context` | `GET` | Any authenticated valid RS256 user | Gateway & Services |
| `/api/v1/platform/services-health` | `GET` | Any authenticated valid RS256 user (forwards Bearer token) | API Gateway |
| `/actuator/info`, `/actuator/prometheus`, `/v3/api-docs/**`, `/swagger-ui/**` | `GET` | `ROLE_ADMIN` | Gateway & Services |
| `/api/v1/orders/**`, `/api/v1/inventory/**`, `/api/v1/payments/**`, `/api/v1/notifications/**` | `ANY` | Deny-by-default (`authenticated()`, granular domain RBAC active in Phases 3–5) | Gateway & Domain Services |

> **No Public Registration:** No `/api/v1/auth/register` endpoint exists. Only an authenticated `ADMIN` can provision user accounts, activate/deactivate accounts, or modify RBAC role assignments.

## 3. Operations Console UI Route Matrix

Frontend navigation filtering mirrors least privilege cleanly while backend endpoints strictly re-enforce every permission:

| Console Module / Route | `ADMIN` | `OPERATIONS_MANAGER` | `INVENTORY_MANAGER` | `FINANCE_MANAGER` | `VIEWER` |
| --- | --- | --- | --- | --- | --- |
| Overview (`/`) | Yes | Yes | Yes | Yes | Yes |
| Orders (`/orders`) | Yes | Yes | Yes | Yes | Yes |
| Inventory (`/inventory`) | Yes | Yes | Yes | No | Yes |
| Warehouses (`/warehouses`) | Yes | Yes | Yes | No | Yes |
| Payments (`/payments`) | Yes | No | No | Yes | No |
| Transactions (`/transactions`) | Yes | Yes | No | Yes | No |
| Events (`/events`) | Yes | Yes | No | No | No |
| Incidents (`/incidents`) | Yes | Yes | Yes | No | No |
| Security Audit Logs (`/audit-logs`) | Yes | Yes (UI route)* | No | Yes (UI route)* | No |
| Users & Roles (`/users-roles`) | Yes | No | No | No | No |
| Settings (`/settings`) | Yes | Yes | No | No | No |

\* **Defense-in-Depth Note:** While `/audit-logs` route metadata in the UI permits `ADMIN`, `OPERATIONS_MANAGER`, and `FINANCE_MANAGER` visibility planning, the backend `/api/v1/auth/admin/audit-events` API strictly requires `ROLE_ADMIN`, returning HTTP `403 FORBIDDEN` to any non-admin caller who bypasses UI controls.
