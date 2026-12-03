# OrderFlow Enterprise — Inventory Service API Reference (`/api/v1/inventory/**`)

All endpoints below are routed through the API Gateway (`http://localhost:8080/api/v1/inventory/**` -> `http://localhost:8083`) and require a valid non-revoked RS256 Bearer JWT (`Authorization: Bearer <token>`). Responses use the canonical `ApiResponse<T>` / `PageResponse<T>` envelopes defined in [API Conventions](API_CONVENTIONS.md).

---

## 1. Role-Based Access Control (RBAC) Matrix

| Capability | `ADMIN` | `INVENTORY_MANAGER` | `OPERATIONS_MANAGER` | `FINANCE_MANAGER` | `VIEWER` |
| --- | :---: | :---: | :---: | :---: | :---: |
| Read Categories, Products, Warehouses, Stock, Low-Stock, Summary, Movements, Reservations (`GET`) | Allow | Allow | Allow | Allow | Allow |
| Create / Update / Activate / Deactivate Categories & Products | Allow | Allow | 403 | 403 | 403 |
| Create / Update Warehouses & Transition Status | Allow | Allow | 403 | 403 | 403 |
| Receive, Adjust, or Transfer Stock (`POST /stock/*`) | Allow | Allow | 403 | 403 | 403 |
| Create / Confirm / Release Reservations | Allow | Allow | Allow | 403 | 403 |
| Trigger Manual Expiration Sweep (`POST /reservations/expire-due`) | Allow | Allow | 403 | 403 | 403 |

---

## 2. Endpoint Reference

### Product Categories & Catalog (`CatalogController`)
| Method & Path | Summary | Roles |
| --- | --- | --- |
| `GET /api/v1/inventory/categories` | Paginated categories (`search`, `active`, `page`, `size`, `sortBy`, `sortDir`) | All 5 roles |
| `POST /api/v1/inventory/categories` | Create category (`201 Created`) | `ADMIN`, `INVENTORY_MANAGER` |
| `PUT /api/v1/inventory/categories/{categoryId}` | Update category details | `ADMIN`, `INVENTORY_MANAGER` |
| `GET /api/v1/inventory/products` | Paginated products (`search`, `categoryId`, `active`, `page`, `size`, `sortBy`, `sortDir`) | All 5 roles |
| `GET /api/v1/inventory/products/{productId}` | Get product detail | All 5 roles |
| `POST /api/v1/inventory/products` | Create product with unique SKU (`201 Created`) | `ADMIN`, `INVENTORY_MANAGER` |
| `PUT /api/v1/inventory/products/{productId}` | Update product metadata/price/reorderThreshold | `ADMIN`, `INVENTORY_MANAGER` |
| `PATCH /api/v1/inventory/products/{productId}/activate` | Activate catalog SKU | `ADMIN`, `INVENTORY_MANAGER` |
| `PATCH /api/v1/inventory/products/{productId}/deactivate` | Deactivate catalog SKU | `ADMIN`, `INVENTORY_MANAGER` |

### Warehouses (`WarehouseController`)
| Method & Path | Summary | Roles |
| --- | --- | --- |
| `GET /api/v1/inventory/warehouses` | Paginated warehouses (`search`, `status`, `region`, `page`, `size`, `sortBy`, `sortDir`) | All 5 roles |
| `GET /api/v1/inventory/warehouses/{warehouseId}` | Get warehouse details & occupancy | All 5 roles |
| `GET /api/v1/inventory/warehouses/{warehouseId}/stock` | Stock breakdown within warehouse (`search`, `lowStockOnly`, pagination) | All 5 roles |
| `POST /api/v1/inventory/warehouses` | Create warehouse (`201 Created`) | `ADMIN`, `INVENTORY_MANAGER` |
| `PUT /api/v1/inventory/warehouses/{warehouseId}` | Update warehouse details and capacity | `ADMIN`, `INVENTORY_MANAGER` |
| `PATCH /api/v1/inventory/warehouses/{warehouseId}/status` | Set `ACTIVE` / `MAINTENANCE` / `INACTIVE` (blocks deactivation if `RESERVED` exists) | `ADMIN`, `INVENTORY_MANAGER` |

### Stock Balances, Operations & Movements (`StockController`)
| Method & Path | Summary | Roles |
| --- | --- | --- |
| `GET /api/v1/inventory/summary` | Live multi-warehouse KPI totals (`totalOnHand`, `totalReserved`, `totalAvailable`, low/out-of-stock, active reservations) | All 5 roles |
| `GET /api/v1/inventory/stock` | Paginated stock rows (`productId`, `warehouseId`, `search`, `lowStockOnly`, `outOfStockOnly`, pagination) | All 5 roles |
| `GET /api/v1/inventory/low-stock` | Low-stock replenishment view (`warehouseId`, pagination) | All 5 roles |
| `GET /api/v1/inventory/movements` | Immutable stock movement audit trail (`productId`, `warehouseId`, `movementType`, `search`, pagination) | All 5 roles |
| `POST /api/v1/inventory/stock/receive` | Receive positive units (`productId`, `warehouseId`, `quantity`, `reason`, `referenceCode`, `idempotencyKey`) | `ADMIN`, `INVENTORY_MANAGER` |
| `POST /api/v1/inventory/stock/adjust` | Apply positive or negative adjustment (`quantityDelta != 0`, validates non-negative & capacity) | `ADMIN`, `INVENTORY_MANAGER` |
| `POST /api/v1/inventory/stock/transfer` | Atomic transfer (`productId`, `sourceWarehouseId`, `targetWarehouseId`, `quantity`, `reason`, `referenceCode`, `idempotencyKey`) | `ADMIN`, `INVENTORY_MANAGER` |

### Stock Reservations (`ReservationController`)
| Method & Path | Summary | Roles |
| --- | --- | --- |
| `GET /api/v1/inventory/reservations` | List reservations (`status`, `productId`, `warehouseId`, `search`, pagination) | All 5 roles |
| `GET /api/v1/inventory/reservations/{reservationId}` | Get reservation detail | All 5 roles |
| `POST /api/v1/inventory/reservations` | Idempotent pessimistic-locked reservation (`201 Created`) | `ADMIN`, `INVENTORY_MANAGER`, `OPERATIONS_MANAGER` |
| `POST /api/v1/inventory/reservations/{reservationId}/confirm` | Confirm reservation (`RESERVED -> CONFIRMED`, permanently deducts on-hand & reserved) | `ADMIN`, `INVENTORY_MANAGER`, `OPERATIONS_MANAGER` |
| `POST /api/v1/inventory/reservations/{reservationId}/release` | Release reservation (`RESERVED -> RELEASED`, restores available stock) | `ADMIN`, `INVENTORY_MANAGER`, `OPERATIONS_MANAGER` |
| `POST /api/v1/inventory/reservations/expire-due` | Trigger immediate expiration sweep batch | `ADMIN`, `INVENTORY_MANAGER` |

---

## 3. Sample Requests & Error Envelopes

### Create Reservation (`POST /api/v1/inventory/reservations`)
```json
{
  "productId": "7f3c8b21-4d55-4f66-8e77-001122334455",
  "warehouseId": "8a123456-7890-4abc-def0-123456789abc",
  "quantity": 10,
  "idempotencyKey": "ord-2026-0001-line-1",
  "orderReference": "ORD-2026-0001",
  "ttlMinutes": 15
}
```

### Insufficient Stock Conflict (`409 Conflict` / `INSUFFICIENT_STOCK`)
```json
{
  "success": false,
  "error": {
    "code": "INSUFFICIENT_STOCK",
    "message": "Insufficient available stock for reservation: available=0, requested=10"
  },
  "meta": {
    "timestamp": "2026-12-03T07:56:00Z",
    "correlationId": "...",
    "service": "inventory-service",
    "version": "0.1.0-SNAPSHOT",
    "path": "/api/v1/inventory/reservations"
  }
}
```
