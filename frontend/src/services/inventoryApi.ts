import type {
  InventoryStockItem,
  InventorySummaryMetrics,
  MovementType,
  PageResponse,
  ProductCategoryItem,
  ProductItem,
  ReservationStatus,
  StockMovementItem,
  StockReservationItem,
  StockTransferResult,
  UpsertCategoryPayload,
  UpsertProductPayload,
  UpsertWarehousePayload,
  WarehouseItem,
  WarehouseStatus,
} from '../types/inventory';
import type { ApiResponse } from '../types/platform';
import { apiRequest } from './platformApi';

function toQuery(params: Record<string, string | number | boolean | undefined | null>): string {
  const qs = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined && v !== null && String(v).trim() !== '') {
      qs.set(k, String(v));
    }
  }
  const str = qs.toString();
  return str ? `?${str}` : '';
}

export function fetchInventorySummary(signal?: AbortSignal): Promise<ApiResponse<InventorySummaryMetrics>> {
  return apiRequest<InventorySummaryMetrics>('/api/v1/inventory/summary', { signal });
}

export function fetchLowStock(size: number, signal?: AbortSignal): Promise<ApiResponse<PageResponse<InventoryStockItem>>> {
  return apiRequest<PageResponse<InventoryStockItem>>(`/api/v1/inventory/low-stock?page=0&size=${size}`, { signal });
}

export function fetchCategories(params: {
  search?: string;
  active?: boolean;
  page?: number;
  size?: number;
  sortBy?: string;
  sortDir?: 'asc' | 'desc';
}): Promise<ApiResponse<PageResponse<ProductCategoryItem>>> {
  return apiRequest<PageResponse<ProductCategoryItem>>(`/api/v1/inventory/categories${toQuery(params)}`);
}

export function createCategory(payload: UpsertCategoryPayload): Promise<ApiResponse<ProductCategoryItem>> {
  return apiRequest<ProductCategoryItem>('/api/v1/inventory/categories', { method: 'POST', body: payload });
}

export function updateCategory(
  categoryId: string,
  payload: UpsertCategoryPayload
): Promise<ApiResponse<ProductCategoryItem>> {
  return apiRequest<ProductCategoryItem>(`/api/v1/inventory/categories/${categoryId}`, {
    method: 'PUT',
    body: payload,
  });
}

export function fetchProducts(params: {
  search?: string;
  categoryId?: string;
  active?: boolean;
  page?: number;
  size?: number;
  sortBy?: string;
  sortDir?: 'asc' | 'desc';
}): Promise<ApiResponse<PageResponse<ProductItem>>> {
  return apiRequest<PageResponse<ProductItem>>(`/api/v1/inventory/products${toQuery(params)}`);
}

export function createProduct(payload: UpsertProductPayload): Promise<ApiResponse<ProductItem>> {
  return apiRequest<ProductItem>('/api/v1/inventory/products', { method: 'POST', body: payload });
}

export function updateProduct(productId: string, payload: UpsertProductPayload): Promise<ApiResponse<ProductItem>> {
  return apiRequest<ProductItem>(`/api/v1/inventory/products/${productId}`, { method: 'PUT', body: payload });
}

export function setProductActive(productId: string, active: boolean): Promise<ApiResponse<ProductItem>> {
  return apiRequest<ProductItem>(
    `/api/v1/inventory/products/${productId}/${active ? 'activate' : 'deactivate'}`,
    { method: 'PATCH' }
  );
}

export function fetchWarehouses(params: {
  search?: string;
  status?: WarehouseStatus;
  region?: string;
  page?: number;
  size?: number;
  sortBy?: string;
  sortDir?: 'asc' | 'desc';
}): Promise<ApiResponse<PageResponse<WarehouseItem>>> {
  return apiRequest<PageResponse<WarehouseItem>>(`/api/v1/inventory/warehouses${toQuery(params)}`);
}

export function fetchWarehouseStock(
  warehouseId: string,
  params: { search?: string; lowStockOnly?: boolean; page?: number; size?: number }
): Promise<ApiResponse<PageResponse<InventoryStockItem>>> {
  return apiRequest<PageResponse<InventoryStockItem>>(
    `/api/v1/inventory/warehouses/${warehouseId}/stock${toQuery(params)}`
  );
}

export function createWarehouse(payload: UpsertWarehousePayload): Promise<ApiResponse<WarehouseItem>> {
  return apiRequest<WarehouseItem>('/api/v1/inventory/warehouses', { method: 'POST', body: payload });
}

export function updateWarehouse(
  warehouseId: string,
  payload: UpsertWarehousePayload
): Promise<ApiResponse<WarehouseItem>> {
  return apiRequest<WarehouseItem>(`/api/v1/inventory/warehouses/${warehouseId}`, { method: 'PUT', body: payload });
}

export function updateWarehouseStatus(
  warehouseId: string,
  status: WarehouseStatus
): Promise<ApiResponse<WarehouseItem>> {
  return apiRequest<WarehouseItem>(`/api/v1/inventory/warehouses/${warehouseId}/status`, {
    method: 'PATCH',
    body: { status },
  });
}

export function fetchInventoryStock(params: {
  productId?: string;
  warehouseId?: string;
  search?: string;
  lowStockOnly?: boolean;
  outOfStockOnly?: boolean;
  page?: number;
  size?: number;
  sortBy?: string;
  sortDir?: 'asc' | 'desc';
}): Promise<ApiResponse<PageResponse<InventoryStockItem>>> {
  return apiRequest<PageResponse<InventoryStockItem>>(`/api/v1/inventory/stock${toQuery(params)}`);
}

export function receiveStock(payload: {
  productId: string;
  warehouseId: string;
  quantity: number;
  reason: string;
  referenceCode?: string;
  idempotencyKey?: string;
}): Promise<ApiResponse<InventoryStockItem>> {
  return apiRequest<InventoryStockItem>('/api/v1/inventory/stock/receive', { method: 'POST', body: payload });
}

export function adjustStock(payload: {
  productId: string;
  warehouseId: string;
  quantityDelta: number;
  reason: string;
  referenceCode?: string;
  idempotencyKey?: string;
}): Promise<ApiResponse<InventoryStockItem>> {
  return apiRequest<InventoryStockItem>('/api/v1/inventory/stock/adjust', { method: 'POST', body: payload });
}

export function transferStock(payload: {
  productId: string;
  sourceWarehouseId: string;
  targetWarehouseId: string;
  quantity: number;
  reason: string;
  referenceCode?: string;
  idempotencyKey?: string;
}): Promise<ApiResponse<StockTransferResult>> {
  return apiRequest<StockTransferResult>('/api/v1/inventory/stock/transfer', { method: 'POST', body: payload });
}

export function fetchReservations(params: {
  status?: ReservationStatus;
  productId?: string;
  warehouseId?: string;
  search?: string;
  page?: number;
  size?: number;
  sortBy?: string;
  sortDir?: 'asc' | 'desc';
}): Promise<ApiResponse<PageResponse<StockReservationItem>>> {
  return apiRequest<PageResponse<StockReservationItem>>(`/api/v1/inventory/reservations${toQuery(params)}`);
}

export function reserveStock(payload: {
  productId: string;
  warehouseId: string;
  quantity: number;
  idempotencyKey: string;
  orderReference?: string;
  ttlMinutes?: number;
}): Promise<ApiResponse<StockReservationItem>> {
  return apiRequest<StockReservationItem>('/api/v1/inventory/reservations', { method: 'POST', body: payload });
}

export function confirmReservation(reservationId: string, reason?: string): Promise<ApiResponse<StockReservationItem>> {
  return apiRequest<StockReservationItem>(`/api/v1/inventory/reservations/${reservationId}/confirm`, {
    method: 'POST',
    body: reason ? { reason } : {},
  });
}

export function releaseReservation(reservationId: string, reason?: string): Promise<ApiResponse<StockReservationItem>> {
  return apiRequest<StockReservationItem>(`/api/v1/inventory/reservations/${reservationId}/release`, {
    method: 'POST',
    body: reason ? { reason } : {},
  });
}

export function fetchStockMovements(params: {
  productId?: string;
  warehouseId?: string;
  movementType?: MovementType;
  search?: string;
  page?: number;
  size?: number;
  sortDir?: 'asc' | 'desc';
}): Promise<ApiResponse<PageResponse<StockMovementItem>>> {
  return apiRequest<PageResponse<StockMovementItem>>(`/api/v1/inventory/movements${toQuery(params)}`);
}
