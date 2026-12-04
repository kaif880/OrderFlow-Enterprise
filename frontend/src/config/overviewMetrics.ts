import type { OrderMetricsSummary } from '../types/order';

export function orderStatusRows(summary: OrderMetricsSummary) {
  const rows = [
    { label: 'Confirmed', count: summary.confirmedCount ?? 0, tone: 'positive' },
    { label: 'Awaiting payment', count: summary.awaitingPaymentCount, tone: 'blue' },
    { label: 'Payment in progress', count: summary.paymentPendingCount ?? 0, tone: 'blue' },
    { label: 'Inventory pending', count: summary.inventoryPendingCount, tone: 'neutral' },
    { label: 'Inventory failed', count: summary.inventoryFailedCount, tone: 'danger' },
    { label: 'Payment failed or compensation required', count: summary.compensationRequiredCount ?? 0, tone: 'danger' },
    { label: 'Cancellation pending', count: summary.cancellationPendingCount, tone: 'neutral' },
    { label: 'Cancelled', count: summary.cancelledCount, tone: 'neutral' },
    { label: 'Expired', count: summary.expiredCount, tone: 'neutral' },
  ];
  const reported = rows.reduce((sum, row) => sum + row.count, 0);
  if (summary.totalOrders > reported) {
    rows.push({ label: 'Other order states', count: summary.totalOrders - reported, tone: 'neutral' });
  }
  return rows.filter((row) => row.count > 0);
}
