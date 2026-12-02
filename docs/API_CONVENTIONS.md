# OrderFlow Enterprise — API Conventions

## 1. Base URL & Versioning

- External client entry point: API Gateway at `http://localhost:8080`
- Versioned API prefix: `/api/v1/...`
- Gateway service proxy routes (Phase 1 diagnostics & OpenAPI):
  - `/services/auth/**` -> `auth-service:8081`
  - `/services/orders/**` -> `order-service:8082`
  - `/services/inventory/**` -> `inventory-service:8083`
  - `/services/payments/**` -> `payment-service:8084`
  - `/services/notifications/**` -> `notification-service:8085`
  - `/api/v1/{auth|orders|inventory|payments|notifications}/system/**` -> `/api/v1/system/**`

## 2. Standard Response Envelope (`ApiResponse<T>`)

Every OrderFlow HTTP controller and error handler returns a uniform JSON structure:

### Success Response

```json
{
  "success": true,
  "data": {
    "serviceName": "order-service",
    "status": "OPERATIONAL"
  },
  "meta": {
    "timestamp": "2026-12-02T13:15:00Z",
    "correlationId": "a7f2c90b-4f83-4e2f-89c8-2f43188d3a1c",
    "service": "order-service",
    "version": "0.1.0-SNAPSHOT",
    "path": "/api/v1/system/info"
  }
}
```

### Error Response

```json
{
  "success": false,
  "error": {
    "code": "UNAUTHORIZED",
    "message": "Authentication is required to access this resource",
    "details": "JWT authentication will be enforced in Phase 2"
  },
  "meta": {
    "timestamp": "2026-12-02T13:15:00Z",
    "correlationId": "a7f2c90b-4f83-4e2f-89c8-2f43188d3a1c",
    "service": "api-gateway",
    "version": "0.1.0-SNAPSHOT",
    "path": "/api/v1/orders"
  }
}
```

## 3. Canonical Error Codes

| Code | HTTP Status | Usage |
| --- | --- | --- |
| `VALIDATION_ERROR` | `400` | Bean Validation or parameter constraint failures (`fieldErrors` populated) |
| `MALFORMED_REQUEST` | `400` | Unreadable or invalid JSON request body |
| `UNAUTHORIZED` | `401` | Missing or invalid authentication credentials |
| `FORBIDDEN` | `403` | Authenticated principal lacks required RBAC permission |
| `RESOURCE_NOT_FOUND` | `404` | Entity or endpoint does not exist |
| `CONFLICT` | `409` | Optimistic lock conflict, duplicate idempotency key mismatch, or invalid state transition |
| `NOT_IMPLEMENTED` | `501` | Endpoint reserved for an upcoming delivery phase |
| `DOWNSTREAM_UNAVAILABLE` | `503` | Downstream microservice unreachable or timed out at API Gateway |
| `INTERNAL_ERROR` | `500` | Unexpected unhandled server failure (internal stack traces are never returned) |

## 4. Distributed Correlation Header

- Header name: `X-Correlation-Id`
- If provided by the caller, the API Gateway and every microservice preserve it in SLF4J MDC (`correlationId`) and return it on the response header and `meta.correlationId`.
- If omitted, the edge filter generates a UUID v4 automatically.

## 5. OpenAPI & Operational Endpoints

- OpenAPI JSON specification: `/v3/api-docs`
- Swagger UI: `/swagger-ui.html`
- Actuator Health (liveness/readiness enabled): `/actuator/health`
- Prometheus Metrics Scrape: `/actuator/prometheus`
