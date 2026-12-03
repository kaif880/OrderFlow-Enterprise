export type OrderStatus =
  | 'CREATED'
  | 'INVENTORY_PENDING'
  | 'INVENTORY_RESERVED'
  | 'INVENTORY_FAILED'
  | 'AWAITING_PAYMENT'
  | 'PAYMENT_PENDING'
  | 'PAYMENT_AUTHORIZED'
  | 'PAYMENT_FAILED'
  | 'PAYMENT_CONFIRMING_INVENTORY'
  | 'CONFIRMED'
  | 'COMPENSATION_REQUIRED'
  | 'CANCELLATION_PENDING'
  | 'CANCELLED'
  | 'EXPIRED';

export type OrderItemReservationStatus =
  | 'PENDING'
  | 'RESERVED'
  | 'RELEASE_PENDING'
  | 'RELEASED'
  | 'CONFIRMED'
  | 'REVERSED'
  | 'FAILED'
  | 'EXPIRED';

export type OperationIntentType =
  | 'RESERVE_ITEM'
  | 'RELEASE_ITEM'
  | 'RECONCILE_EXPIRY'
  | 'CONFIRM_ITEM'
  | 'REVERSE_CONFIRMATION';

export type OperationIntentStatus =
  | 'PENDING'
  | 'IN_PROGRESS'
  | 'SUCCEEDED'
  | 'FAILED_RETRYABLE'
  | 'FAILED_TERMINAL'
  | 'COMPENSATED';

export interface CustomerItem {
  id: string;
  customerCode: string;
  fullName: string;
  email: string;
  phone?: string | null;
  companyName?: string | null;
  shippingAddress?: string | null;
  billingAddress?: string | null;
  active: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface UpsertCustomerPayload {
  customerCode: string;
  fullName: string;
  email: string;
  phone?: string;
  companyName?: string;
  shippingAddress?: string;
  billingAddress?: string;
  active: boolean;
}

export interface CreateOrderLinePayload {
  productId: string;
  warehouseId?: string;
  quantity: number;
}

export interface CreateOrderPayload {
  customerId: string;
  warehouseId: string;
  idempotencyKey: string;
  notes?: string;
  items: CreateOrderLinePayload[];
}

export interface OrderItemDetail {
  id: string;
  lineNumber: number;
  productId: string;
  warehouseId: string;
  warehouseCode: string;
  sku: string;
  productName: string;
  unitPrice: number;
  currency: string;
  quantity: number;
  lineTotalAmount: number;
  reservationIdempotencyKey: string;
  reservationId?: string | null;
  reservationStatus: OrderItemReservationStatus;
  reservationExpiresAt?: string | null;
  failureReason?: string | null;
}

export interface OrderStatusHistoryItem {
  id: string;
  fromStatus?: OrderStatus | null;
  toStatus: OrderStatus;
  reason?: string | null;
  actorUserId?: string | null;
  actorEmail?: string | null;
  correlationId?: string | null;
  occurredAt: string;
}

export interface OrderOperationIntentItem {
  id: string;
  orderItemId?: string | null;
  operationType: OperationIntentType;
  status: OperationIntentStatus;
  idempotencyKey: string;
  targetProductId?: string | null;
  targetWarehouseId?: string | null;
  targetReservationId?: string | null;
  requestedQuantity?: number | null;
  attemptCount: number;
  maxAttempts: number;
  nextRetryAt?: string | null;
  lastHttpStatus?: number | null;
  lastErrorCode?: string | null;
  lastErrorMessage?: string | null;
  createdAt: string;
  updatedAt: string;
  completedAt?: string | null;
}

export interface OrderSummaryRow {
  id: string;
  orderNumber: string;
  customerId: string;
  customerCode: string;
  customerName: string;
  customerEmail: string;
  warehouseId: string;
  warehouseCode: string;
  status: OrderStatus;
  currency: string;
  subtotalAmount: number;
  taxAmount: number;
  shippingAmount: number;
  totalAmount: number;
  itemCount: number;
  failureReason?: string | null;
  reservationExpiresAt?: string | null;
  paymentId?: string | null;
  paymentStatus?: string | null;
  paidAmount?: number | null;
  refundedAmount?: number | null;
  createdByEmail?: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface OrderDetailRecord {
  id: string;
  orderNumber: string;
  customer: CustomerItem;
  warehouseId: string;
  warehouseCode: string;
  status: OrderStatus;
  currency: string;
  subtotalAmount: number;
  taxAmount: number;
  shippingAmount: number;
  totalAmount: number;
  failureReason?: string | null;
  cancellationReason?: string | null;
  notes?: string | null;
  reservationExpiresAt?: string | null;
  paymentId?: string | null;
  paymentStatus?: string | null;
  paidAmount?: number | null;
  refundedAmount?: number | null;
  paymentUpdatedAt?: string | null;
  createdByUserId?: string | null;
  createdByEmail?: string | null;
  correlationId?: string | null;
  createdAt: string;
  updatedAt: string;
  items: OrderItemDetail[];
  statusHistory: OrderStatusHistoryItem[];
  operationIntents: OrderOperationIntentItem[];
}

export interface OrderMetricsSummary {
  totalOrders: number;
  awaitingPaymentCount: number;
  paymentPendingCount?: number;
  confirmedCount?: number;
  compensationRequiredCount?: number;
  inventoryPendingCount: number;
  inventoryFailedCount: number;
  cancellationPendingCount: number;
  cancelledCount: number;
  expiredCount: number;
  activeCustomers: number;
  recoverableIntentCount: number;
  awaitingPaymentTotalValue: number;
}

export interface ReconciliationSweepResult {
  intentsProcessed: number;
  ordersReconciled: number;
  expiredOrdersClosed: number;
  sweptAt: string;
}
