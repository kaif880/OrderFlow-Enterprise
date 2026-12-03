export interface PageResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  first: boolean;
  last: boolean;
}

export type WarehouseStatus = 'ACTIVE' | 'MAINTENANCE' | 'INACTIVE';
export type ReservationStatus = 'RESERVED' | 'CONFIRMED' | 'RELEASED' | 'EXPIRED';
export type MovementType =
  | 'RECEIVE'
  | 'ADJUSTMENT_IN'
  | 'ADJUSTMENT_OUT'
  | 'TRANSFER_OUT'
  | 'TRANSFER_IN'
  | 'RESERVE'
  | 'CONFIRM'
  | 'RELEASE'
  | 'EXPIRE';

export interface ProductCategoryItem {
  id: string;
  code: string;
  name: string;
  description?: string | null;
  active: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface UpsertCategoryPayload {
  code: string;
  name: string;
  description?: string;
  active: boolean;
}

export interface ProductItem {
  id: string;
  sku: string;
  name: string;
  description?: string | null;
  categoryId: string;
  categoryCode: string;
  categoryName: string;
  unitPrice: number;
  currency: string;
  reorderThreshold: number;
  active: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface UpsertProductPayload {
  sku: string;
  name: string;
  description?: string;
  categoryId: string;
  unitPrice: number;
  currency: string;
  reorderThreshold: number;
  active: boolean;
}

export interface WarehouseItem {
  id: string;
  code: string;
  name: string;
  region: string;
  city: string;
  country: string;
  address?: string | null;
  status: WarehouseStatus;
  capacityUnits?: number | null;
  totalOnHandUnits: number;
  activeReservationCount: number;
  createdAt: string;
  updatedAt: string;
}

export interface UpsertWarehousePayload {
  code: string;
  name: string;
  region: string;
  city: string;
  country: string;
  address?: string;
  status: WarehouseStatus;
  capacityUnits?: number | null;
}

export interface InventoryStockItem {
  id: string;
  productId: string;
  sku: string;
  productName: string;
  categoryName: string;
  productActive: boolean;
  unitPrice: number;
  currency: string;
  reorderThreshold: number;
  warehouseId: string;
  warehouseCode: string;
  warehouseName: string;
  warehouseStatus: WarehouseStatus;
  onHandQuantity: number;
  reservedQuantity: number;
  availableQuantity: number;
  lowStock: boolean;
  outOfStock: boolean;
  updatedAt: string;
}

export interface StockTransferResult {
  sourceStock: InventoryStockItem;
  targetStock: InventoryStockItem;
  operationType: 'TRANSFER';
  transferredQuantity: number;
  referenceCode?: string | null;
  occurredAt: string;
}

export interface StockReservationItem {
  id: string;
  idempotencyKey: string;
  orderReference?: string | null;
  productId: string;
  sku: string;
  productName: string;
  warehouseId: string;
  warehouseCode: string;
  warehouseName: string;
  quantity: number;
  status: ReservationStatus;
  expiresAt: string;
  confirmedAt?: string | null;
  releasedAt?: string | null;
  expiredAt?: string | null;
  createdBy?: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface StockMovementItem {
  id: string;
  movementType: MovementType;
  productId: string;
  sku: string;
  productName: string;
  warehouseId: string;
  warehouseCode: string;
  relatedWarehouseId?: string | null;
  relatedWarehouseCode?: string | null;
  reservationId?: string | null;
  quantityDelta: number;
  onHandAfter: number;
  reservedAfter: number;
  availableAfter: number;
  referenceCode?: string | null;
  reason?: string | null;
  actorUserId?: string | null;
  actorEmail?: string | null;
  correlationId?: string | null;
  createdAt: string;
}

export interface InventorySummaryMetrics {
  activeProducts: number;
  totalProducts: number;
  activeWarehouses: number;
  totalWarehouses: number;
  totalOnHand: number;
  totalReserved: number;
  totalAvailable: number;
  lowStockProducts: number;
  outOfStockProducts: number;
  activeReservations: number;
}
