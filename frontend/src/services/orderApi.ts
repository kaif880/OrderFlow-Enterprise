import type { PageResponse } from '../types/inventory';
import type {
  CreateOrderPayload,
  CustomerItem,
  OrderDetailRecord,
  OrderMetricsSummary,
  OrderStatus,
  OrderSummaryRow,
  ReconciliationSweepResult,
  UpsertCustomerPayload,
} from '../types/order';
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

export function fetchOrderSummary(signal?: AbortSignal): Promise<ApiResponse<OrderMetricsSummary>> {
  return apiRequest<OrderMetricsSummary>('/api/v1/orders/summary', { signal });
}

export function fetchOrders(params: {
  status?: OrderStatus;
  customerId?: string;
  warehouseId?: string;
  search?: string;
  failedOnly?: boolean;
  page?: number;
  size?: number;
  sortBy?: string;
  sortDir?: 'asc' | 'desc';
}, signal?: AbortSignal): Promise<ApiResponse<PageResponse<OrderSummaryRow>>> {
  return apiRequest<PageResponse<OrderSummaryRow>>(`/api/v1/orders${toQuery(params)}`, { signal });
}

export function fetchOrderDetail(orderId: string): Promise<ApiResponse<OrderDetailRecord>> {
  return apiRequest<OrderDetailRecord>(`/api/v1/orders/${orderId}`);
}

export function createOrder(payload: CreateOrderPayload): Promise<ApiResponse<OrderDetailRecord>> {
  return apiRequest<OrderDetailRecord>('/api/v1/orders', { method: 'POST', body: payload });
}

export function cancelOrder(orderId: string, reason?: string): Promise<ApiResponse<OrderDetailRecord>> {
  return apiRequest<OrderDetailRecord>(`/api/v1/orders/${orderId}/cancel`, {
    method: 'POST',
    body: reason ? { reason } : {},
  });
}

export function retryOrder(orderId: string): Promise<ApiResponse<OrderDetailRecord>> {
  return apiRequest<OrderDetailRecord>(`/api/v1/orders/${orderId}/retry`, { method: 'POST' });
}

export function runOrderReconciliation(): Promise<ApiResponse<ReconciliationSweepResult>> {
  return apiRequest<ReconciliationSweepResult>('/api/v1/orders/reconcile', { method: 'POST' });
}

export function fetchCustomers(params: {
  search?: string;
  active?: boolean;
  page?: number;
  size?: number;
  sortBy?: string;
  sortDir?: 'asc' | 'desc';
}): Promise<ApiResponse<PageResponse<CustomerItem>>> {
  return apiRequest<PageResponse<CustomerItem>>(`/api/v1/orders/customers${toQuery(params)}`);
}

export function createCustomer(payload: UpsertCustomerPayload): Promise<ApiResponse<CustomerItem>> {
  return apiRequest<CustomerItem>('/api/v1/orders/customers', { method: 'POST', body: payload });
}

export function updateCustomer(
  customerId: string,
  payload: UpsertCustomerPayload
): Promise<ApiResponse<CustomerItem>> {
  return apiRequest<CustomerItem>(`/api/v1/orders/customers/${customerId}`, {
    method: 'PUT',
    body: payload,
  });
}

export function setCustomerActive(customerId: string, active: boolean): Promise<ApiResponse<CustomerItem>> {
  return apiRequest<CustomerItem>(
    `/api/v1/orders/customers/${customerId}/${active ? 'activate' : 'deactivate'}`,
    { method: 'PATCH' }
  );
}
