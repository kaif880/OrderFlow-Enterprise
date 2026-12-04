import { apiRequest } from './platformApi';
import type { PageResponse } from '../types/inventory';
import type {
  CapturePaymentPayload,
  CreatePaymentPayload,
  CreateRefundPayload,
  PaymentDetailRecord,
  PaymentMetricsSummary,
  PaymentOrderSyncStatus,
  PaymentReconciliationResult,
  PaymentStatus,
  PaymentSummaryRow,
  PaymentTransactionRecord,
  PaymentTransactionStatus,
  PaymentTransactionType,
  RefundRecord,
  RefundStatus,
  RefundType,
  SimulationCapabilities,
  SimulationScenario,
} from '../types/payment';
import type { ApiResponse } from '../types/platform';

function buildQuery(params: Record<string, string | number | boolean | undefined>): string {
  const sp = new URLSearchParams();
  Object.entries(params).forEach(([k, v]) => {
    if (v !== undefined && v !== '' && v !== null) {
      sp.set(k, String(v));
    }
  });
  const q = sp.toString();
  return q ? `?${q}` : '';
}

export function fetchPaymentSummary(signal?: AbortSignal): Promise<ApiResponse<PaymentMetricsSummary>> {
  return apiRequest<PaymentMetricsSummary>('/api/v1/payments/summary', { signal });
}

export function fetchSimulationCapabilities(): Promise<ApiResponse<SimulationCapabilities>> {
  return apiRequest<SimulationCapabilities>('/api/v1/payments/simulation-capabilities');
}

export function fetchPayments(query: {
  status?: PaymentStatus;
  syncStatus?: PaymentOrderSyncStatus;
  orderId?: string;
  search?: string;
  failedOnly?: boolean;
  page?: number;
  size?: number;
  sortBy?: string;
  sortDir?: 'asc' | 'desc';
}, signal?: AbortSignal): Promise<ApiResponse<PageResponse<PaymentSummaryRow>>> {
  return apiRequest<PageResponse<PaymentSummaryRow>>(`/api/v1/payments${buildQuery(query)}`, { signal });
}

export function fetchPaymentDetail(paymentId: string): Promise<ApiResponse<PaymentDetailRecord>> {
  return apiRequest<PaymentDetailRecord>(`/api/v1/payments/${paymentId}`);
}

export function fetchPaymentByOrder(orderId: string): Promise<ApiResponse<PaymentDetailRecord>> {
  return apiRequest<PaymentDetailRecord>(`/api/v1/payments/by-order/${orderId}`);
}

export function createPayment(payload: CreatePaymentPayload): Promise<ApiResponse<PaymentDetailRecord>> {
  return apiRequest<PaymentDetailRecord>('/api/v1/payments', {
    method: 'POST',
    body: payload,
  });
}

export function captureAuthorizedPayment(
  paymentId: string,
  payload?: CapturePaymentPayload
): Promise<ApiResponse<PaymentDetailRecord>> {
  return apiRequest<PaymentDetailRecord>(`/api/v1/payments/${paymentId}/capture`, {
    method: 'POST',
    body: payload ?? {},
  });
}

export function cancelPayment(paymentId: string, reason?: string): Promise<ApiResponse<PaymentDetailRecord>> {
  return apiRequest<PaymentDetailRecord>(`/api/v1/payments/${paymentId}/cancel`, {
    method: 'POST',
    body: reason ? { reason } : {},
  });
}

export function voidPayment(paymentId: string, reason?: string): Promise<ApiResponse<PaymentDetailRecord>> {
  return apiRequest<PaymentDetailRecord>(`/api/v1/payments/${paymentId}/void`, {
    method: 'POST',
    body: reason ? { reason } : {},
  });
}

export function retryPayment(
  paymentId: string,
  simulationScenario?: SimulationScenario,
  reason?: string
): Promise<ApiResponse<PaymentDetailRecord>> {
  return apiRequest<PaymentDetailRecord>(`/api/v1/payments/${paymentId}/retry`, {
    method: 'POST',
    body: { simulationScenario, reason },
  });
}

export function refundPayment(
  paymentId: string,
  payload: CreateRefundPayload
): Promise<ApiResponse<RefundRecord>> {
  return apiRequest<RefundRecord>(`/api/v1/payments/${paymentId}/refunds`, {
    method: 'POST',
    body: payload,
  });
}

export function fetchPaymentTransactions(query: {
  paymentId?: string;
  orderId?: string;
  transactionType?: PaymentTransactionType;
  status?: PaymentTransactionStatus;
  search?: string;
  page?: number;
  size?: number;
  sortBy?: string;
  sortDir?: 'asc' | 'desc';
}): Promise<ApiResponse<PageResponse<PaymentTransactionRecord>>> {
  return apiRequest<PageResponse<PaymentTransactionRecord>>(`/api/v1/payments/transactions${buildQuery(query)}`);
}

export function fetchPaymentRefunds(query: {
  paymentId?: string;
  orderId?: string;
  status?: RefundStatus;
  refundType?: RefundType;
  search?: string;
  page?: number;
  size?: number;
  sortBy?: string;
  sortDir?: 'asc' | 'desc';
}): Promise<ApiResponse<PageResponse<RefundRecord>>> {
  return apiRequest<PageResponse<RefundRecord>>(`/api/v1/payments/refunds${buildQuery(query)}`);
}

export function runPaymentReconciliation(): Promise<ApiResponse<PaymentReconciliationResult>> {
  return apiRequest<PaymentReconciliationResult>('/api/v1/payments/reconcile', {
    method: 'POST',
  });
}
