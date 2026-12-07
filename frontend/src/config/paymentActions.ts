import type { PaymentDetailRecord } from '../types/payment';

export function paymentActions(
  payment: Pick<PaymentDetailRecord, 'status' | 'orderSyncStatus' | 'refundableAmount'>,
  canManage: boolean,
) {
  const authorized = canManage && payment.status === 'AUTHORIZED';
  return {
    canCapture: authorized,
    canVoid: authorized,
    canCancel: canManage && payment.status === 'PENDING',
    canRetry: canManage && (
      payment.status === 'FAILED' || payment.status === 'PENDING' ||
      payment.orderSyncStatus === 'CONFIRM_PENDING' ||
      payment.orderSyncStatus === 'COMPENSATION_PENDING' ||
      payment.orderSyncStatus === 'SYNC_FAILED'
    ),
    canRefund: canManage &&
      (payment.status === 'CAPTURED' || payment.status === 'PARTIALLY_REFUNDED') &&
      Number(payment.refundableAmount) > 0,
  };
}
