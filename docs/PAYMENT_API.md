# OrderFlow Enterprise — Payment & Refund REST API Reference (Phase 5)

All client requests enter through API Gateway (`http://localhost:8080`) with a valid `Authorization: Bearer <accessToken>` RS256 JWT and wrap responses in `ApiResponse<T>` (`success`, `data`, `error`, `meta`). Internal endpoints under `/api/v1/payments/internal/**` and `/api/v1/orders/internal/**` are explicitly blocked (`403 Forbidden`) at the Gateway edge and require scoped service tokens (`SCOPE_ORDER_ORCHESTRATION` / `SCOPE_PAYMENT_ORCHESTRATION`).

---

## 1. Public Gateway Endpoints (`/api/v1/payments/**`)

### Metrics & Simulation Capabilities
| Method | Path | Allowed Roles | Description |
| --- | --- | --- | --- |
| `GET` | `/api/v1/payments/summary` | `ADMIN`, `FINANCE_MANAGER`, `OPERATIONS_MANAGER` | Returns real-time counts (`totalPayments`, `pendingPaymentsCount`, `authorizedPaymentsCount`, `capturedPaymentsCount`, `failedPaymentsCount`, `partiallyRefundedCount`, `refundedCount`, `voidedOrCancelledCount`, `totalRefundCount`, `recoverableAttemptCount`) and totals (`totalCapturedAmount`, `totalRefundedAmount`, `netCapturedAmount`, `pendingOrAuthorizedAmount`). |
| `GET` | `/api/v1/payments/simulation-capabilities` | `ADMIN`, `FINANCE_MANAGER`, `OPERATIONS_MANAGER` | Returns `{ controlsEnabled, supportedScenarios }`. Only `[SUCCESS]` when `orderflow.payment.simulation.controls-enabled=false`. |

### Queries (Payments, Transactions, Refunds)
| Method | Path | Allowed Roles | Key Query Parameters |
| --- | --- | --- | --- |
| `GET` | `/api/v1/payments` | `ADMIN`, `FINANCE_MANAGER`, `OPERATIONS_MANAGER` | `status`, `syncStatus`, `orderId`, `search`, `failedOnly`, `page`, `size`, `sortBy`, `sortDir` |
| `GET` | `/api/v1/payments/{paymentId}` | `ADMIN`, `FINANCE_MANAGER`, `OPERATIONS_MANAGER` | Full `PaymentDetailResponse` including `attempts`, `transactions`, `refunds`, and `statusHistory`. |
| `GET` | `/api/v1/payments/by-order/{orderId}` | `ADMIN`, `FINANCE_MANAGER`, `OPERATIONS_MANAGER` | Latest payment record and trail associated with `orderId`. |
| `GET` | `/api/v1/payments/transactions` | `ADMIN`, `FINANCE_MANAGER`, `OPERATIONS_MANAGER` | `paymentId`, `orderId`, `transactionType`, `status`, `search`, `page`, `size`, `sortBy`, `sortDir` |
| `GET` | `/api/v1/payments/refunds` | `ADMIN`, `FINANCE_MANAGER`, `OPERATIONS_MANAGER` | `paymentId`, `orderId`, `status`, `refundType`, `search`, `page`, `size`, `sortBy`, `sortDir` |

### Payment & Recovery Mutations (`ADMIN`, `FINANCE_MANAGER` only)

#### Initiate Payment (`POST /api/v1/payments`) -> `201 Created`
Authoritative `amount` and `currency` are fetched server-side from `order-service`. Raw card PANs, CVVs, and banking credentials are rejected.

```json
{
  "orderId": "fcb2b8b8-3917-44a5-8203-231499e05999",
  "idempotencyKey": "pay-ui-order-452451C0-1",
  "paymentMethod": "SIMULATED_CARD",
  "paymentTokenRef": "tok_ui_e2e_1",
  "captureImmediately": true,
  "simulationScenario": "SUCCESS"
}
```

- Supported `SimulationScenario` values (when `controlsEnabled=true` in `dev`/`test`): `SUCCESS`, `INSUFFICIENT_FUNDS`, `DECLINED`, `TIMEOUT`, `TEMPORARY_FAILURE`, `LOST_RESPONSE`, `DUPLICATE_REQUEST`.
- Duplicate `idempotencyKey` with identical payload returns the persisted `PaymentDetailResponse`; conflicting payload returns `409 CONFLICT`.

#### Lifecycle Actions & Recovery
| Method | Path | Body (`PaymentDtos`) | Behavior |
| --- | --- | --- | --- |
| `POST` | `/api/v1/payments/{paymentId}/capture` | `{ idempotencyKey?, simulationScenario?, reason? }` | Captures an `AUTHORIZED` payment and confirms order inventory (`409` on duplicate/invalid state). |
| `POST` | `/api/v1/payments/{paymentId}/cancel` | `{ reason? }` | Cancels a `PENDING` payment when no settlement exists on the provider and releases the order lock. |
| `POST` | `/api/v1/payments/{paymentId}/void` | `{ reason? }` | Voids an `AUTHORIZED` payment and returns the order to `AWAITING_PAYMENT`. |
| `POST` | `/api/v1/payments/{paymentId}/retry` | `{ simulationScenario?, reason? }` | Retries a `FAILED` payment or recovers an interrupted attempt / order sync. |
| `POST` | `/api/v1/payments/{paymentId}/refunds` | `{ idempotencyKey, amount, reason, simulationScenario? }` | Issues an idempotent partial or full refund bounded strictly by `capturedAmount - refundedAmount` (`409 CONFLICT` on over-refund). Returns `201 Created`. |
| `POST` | `/api/v1/payments/reconcile` | _None_ | Triggers on-demand sweep of retryable attempts, `LOST_RESPONSE` lookups, `CONFIRM_PENDING`, and `COMPENSATION_PENDING` syncs. |

---

## 2. Internal Service Endpoints (Blocked at Gateway Edge)

- `payment-service` (`SCOPE_ORDER_ORCHESTRATION` required):
  - `GET /api/v1/payments/internal/by-order/{orderId}`
  - `POST /api/v1/payments/internal/{paymentId}/compensate`
- `order-service` (`SCOPE_PAYMENT_ORCHESTRATION` required):
  - `GET /api/v1/orders/internal/{orderId}/payment-context`
  - `POST /api/v1/orders/internal/{orderId}/payment-lock`
  - `POST /api/v1/orders/internal/{orderId}/payment-authorized`
  - `POST /api/v1/orders/internal/{orderId}/payment-failed`
  - `POST /api/v1/orders/internal/{orderId}/payment-released`
  - `POST /api/v1/orders/internal/{orderId}/payment-captured-confirm`
  - `POST /api/v1/orders/internal/{orderId}/payment-compensated`
  - `POST /api/v1/orders/internal/{orderId}/payment-refund-sync`
