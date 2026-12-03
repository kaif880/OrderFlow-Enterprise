# OrderFlow Enterprise — Order & Customer REST API Reference (Phase 4)

All external requests enter through the API Gateway (`http://localhost:8080`) with `Authorization: Bearer <accessToken>` and use the canonical `ApiResponse<T>` envelope defined in [API_CONVENTIONS.md](API_CONVENTIONS.md). Internal service token issuance (`/api/v1/auth/internal/**`) is denied (`403`) at the Gateway edge.

---

## 1. RBAC Permission Summary

| Endpoint Group | Allowed Roles | Denied Roles (`403`) |
| --- | --- | --- |
| Read endpoints (`GET /summary`, `GET /`, `GET /{orderId}`, `GET /customers`, `GET /customers/{id}`) | `ADMIN`, `OPERATIONS_MANAGER`, `INVENTORY_MANAGER`, `FINANCE_MANAGER`, `VIEWER` | Anonymous (`401`) |
| Write endpoints (`POST`/`PUT`/`PATCH` customers, `POST /orders`, `/cancel`, `/retry`, `/reconcile`) | `ADMIN`, `OPERATIONS_MANAGER` | `INVENTORY_MANAGER`, `FINANCE_MANAGER`, `VIEWER` (`403`) |

---

## 2. Customer Management Endpoints (`/api/v1/orders/customers`)

| Method & Path | Query / Body | Success Status | Description |
| --- | --- | --- | --- |
| `GET /api/v1/orders/customers` | `search`, `active`, `page=0`, `size=20`, `sortBy=createdAt`, `sortDir=desc` | `200 OK` | Paginated customer search (`customerCode`, `fullName`, `email`, `companyName`) |
| `GET /api/v1/orders/customers/{customerId}` | Path `UUID` | `200 OK` | Retrieve single customer profile |
| `POST /api/v1/orders/customers` | `UpsertCustomerRequest` | `201 Created` | Create customer (`uk_customers_code` & `uk_customers_email` -> `409`) |
| `PUT /api/v1/orders/customers/{customerId}` | `UpsertCustomerRequest` | `200 OK` | Update customer details |
| `PATCH /api/v1/orders/customers/{customerId}/activate` | Path `UUID` | `200 OK` | Activate customer for order placement |
| `PATCH /api/v1/orders/customers/{customerId}/deactivate` | Path `UUID` | `200 OK` | Deactivate customer |

### Example Request (`POST /api/v1/orders/customers`)

```json
{
  "customerCode": "CUST-ACME-01",
  "fullName": "Elena Vance",
  "email": "elena.vance@acme.example",
  "phone": "+1-212-555-0140",
  "companyName": "Acme Cloud Systems",
  "shippingAddress": "350 Hudson St, New York, NY",
  "billingAddress": "350 Hudson St, New York, NY",
  "active": true
}
```

---

## 3. Order Lifecycle & Orchestration Endpoints (`/api/v1/orders`)

| Method & Path | Query / Body | Success Status | Description |
| --- | --- | --- | --- |
| `GET /api/v1/orders/summary` | — | `200 OK` | Counts across order states, `activeCustomers`, `recoverableIntentCount`, `awaitingPaymentTotalValue` |
| `GET /api/v1/orders` | `status`, `customerId`, `warehouseId`, `search`, `failedOnly=false`, `page=0`, `size=20`, `sortBy=createdAt`, `sortDir=desc` | `200 OK` | Filterable/searchable paginated order list (`failedOnly=true` returns `INVENTORY_FAILED`, `INVENTORY_PENDING`, `CANCELLATION_PENDING`) |
| `GET /api/v1/orders/{orderId}` | Path `UUID` | `200 OK` | Full `OrderDetailResponse` including customer snapshot, line items, `statusHistory[]`, and `operationIntents[]` |
| `POST /api/v1/orders` | `CreateOrderRequest` | `201 Created` | Idempotent multi-item order creation + inventory reservation orchestration |
| `POST /api/v1/orders/{orderId}/cancel` | Optional `CancelOrderRequest` (`reason`) | `200 OK` | Cancels non-terminal order and releases active stock reservations |
| `POST /api/v1/orders/{orderId}/retry` | Path `UUID` | `200 OK` | Retries/recovers `INVENTORY_FAILED`, `INVENTORY_PENDING`, or `CANCELLATION_PENDING` orders |
| `POST /api/v1/orders/reconcile` | — | `200 OK` | On-demand sweep returning `intentsProcessed`, `ordersReconciled`, `expiredOrdersClosed`, `sweptAt` |

### Example Request (`POST /api/v1/orders`)

```json
{
  "customerId": "7d1b9c20-1c4f-4444-8888-111111111111",
  "warehouseId": "9a8e7f12-2222-4444-8888-222222222222",
  "idempotencyKey": "ord-ui-019023ab",
  "notes": "Priority enterprise rack deployment",
  "items": [
    { "productId": "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbb1", "warehouseId": "9a8e7f12-2222-4444-8888-222222222222", "quantity": 2 },
    { "productId": "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbb2", "quantity": 3 }
  ]
}
```

### Example Conflict Envelope (Reused Idempotency Key with Different Payload — `409 CONFLICT`)

```json
{
  "success": false,
  "error": {
    "code": "CONFLICT",
    "message": "Idempotency key already used with different order payload"
  },
  "timestamp": "2026-12-03T09:15:02Z",
  "correlationId": "4f8c2a9d-...",
  "path": "/api/v1/orders"
}
```

### Related Internal Inventory Orchestration Support (`inventory-service`)

- `GET /api/v1/inventory/reservations/by-key/{idempotencyKey}` — Allows `order-service` (with `SCOPE_INVENTORY_ORCHESTRATION` or user read roles) to check whether a timed-out `POST /api/v1/inventory/reservations` actually succeeded before re-sending or cancelling.
