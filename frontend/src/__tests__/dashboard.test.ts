import assert from 'node:assert/strict';
import { test } from 'node:test';
import { findCommands } from '../config/commands';
import { orderStatusRows } from '../config/overviewMetrics';
import { paymentActions } from '../config/paymentActions';
import { canMutatePayments } from '../config/rbac';
import { getRecordSort, serializeCsv } from '../config/recordFilters';
import { validRecoveryReason } from '../config/recoveryReason';
import { parseTheme, resolveTheme } from '../config/theme';
import type { RoleName } from '../types/auth';
import type { OrderMetricsSummary } from '../types/order';
import type { PaymentDetailRecord } from '../types/payment';

test('payment actions enforce lifecycle and permissions through settlement and compensation', () => {
  const transitions: [PaymentDetailRecord['status'], PaymentDetailRecord['orderSyncStatus'], number, string[]][] = [
    ['PENDING', 'LOCKED', 0, ['canCancel', 'canRetry']],
    ['AUTHORIZED', 'LOCKED', 0, ['canCapture', 'canVoid']],
    ['CAPTURED', 'SYNCHRONIZED', 12, ['canRefund']],
    ['PARTIALLY_REFUNDED', 'SYNCHRONIZED', 0.01, ['canRefund']],
    ['PARTIALLY_REFUNDED', 'SYNCHRONIZED', 0, []],
    ['CAPTURED', 'COMPENSATION_PENDING', 0, ['canRetry']],
    ['FAILED', 'NONE', 0, ['canRetry']],
    ['REFUNDED', 'COMPENSATED', 0, []],
  ];
  for (const [status, orderSyncStatus, refundableAmount, expected] of transitions) {
    const payment = { status, orderSyncStatus, refundableAmount };
    for (const role of ['ADMIN', 'FINANCE_MANAGER']) {
      const enabled = Object.entries(paymentActions(payment, canMutatePayments([role])))
        .filter(([, available]) => available).map(([action]) => action);
      assert.deepEqual(enabled, expected);
    }
    for (const role of ['OPERATIONS_MANAGER', 'INVENTORY_MANAGER', 'VIEWER']) {
      assert.ok(Object.values(paymentActions(payment, canMutatePayments([role]))).every(value => !value));
    }
  }
});

test('search exposes only destinations allowed for each operator role', () => {
  const cases: [RoleName, string[], string[]][] = [
    ['ADMIN', ['/users-roles', '/payments/refunds', '/events/notifications'], []],
    ['OPERATIONS_MANAGER', ['/incidents', '/events/notifications'], ['/users-roles', '/payments/refunds']],
    ['INVENTORY_MANAGER', ['/inventory/products', '/incidents'], ['/users-roles', '/payments', '/events/notifications']],
    ['FINANCE_MANAGER', ['/payments/refunds', '/transactions'], ['/users-roles', '/events/notifications', '/incidents']],
    ['VIEWER', ['/orders/customers', '/inventory/products'], ['/payments', '/events', '/incidents', '/audit-logs']],
  ];
  for (const [role, included, excluded] of cases) {
    const paths = findCommands('', [role]).map((command) => command.path);
    for (const path of included) assert.ok(paths.includes(path), `${role} can open ${path}`);
    for (const path of excluded) assert.ok(!paths.includes(path), `${role} cannot open ${path}`);
  }
  assert.deepEqual(findCommands('', undefined), []);
});

test('search matches normalized multi-word queries and useful aliases', () => {
  assert.deepEqual(findCommands('  catalog PRODUCT ', ['VIEWER']).map(({ path }) => path), ['/inventory/products']);
  assert.deepEqual(findCommands('saga', ['OPERATIONS_MANAGER']).map(({ path }) => path), ['/events']);
  assert.deepEqual(findCommands('saga', ['VIEWER']), []);
});

test('list sorting sends supported field and direction pairs', () => {
  assert.deepEqual(getRecordSort('newest'), { sortBy: 'createdAt', sortDir: 'desc' });
  assert.deepEqual(getRecordSort('oldest'), { sortBy: 'createdAt', sortDir: 'asc' });
  assert.deepEqual(getRecordSort('updated'), { sortBy: 'updatedAt', sortDir: 'desc' });
});

test('CSV protects spreadsheet formulas and preserves quoted fields and numeric amounts', () => {
  const csv = serializeCsv(['Warehouse', 'Amount'], [['North, "Main"', -5], [' \t=1+1', 42], ['@employee', 0]]);
  assert.equal(csv, '"Warehouse","Amount"\r\n"North, ""Main""","-5"\r\n"\' \t=1+1","42"\r\n"\'@employee","0"\r\n');
});

test('recovery form validation trims the reason and enforces the existing contract', () => {
  assert.equal(validRecoveryReason('  '), null);
  assert.equal(validRecoveryReason('   note  '), null);
  assert.equal(validRecoveryReason('  Reconciled stock  '), 'Reconciled stock');
  assert.equal(validRecoveryReason('x'.repeat(500)), 'x'.repeat(500));
  assert.equal(validRecoveryReason('x'.repeat(501)), null);
});

test('invalid theme preferences fall back to the device and explicit choices take precedence', () => {
  assert.equal(parseTheme(null), 'system');
  assert.equal(parseTheme('invalid'), 'system');
  assert.equal(resolveTheme(parseTheme('dark'), false), 'dark');
  assert.equal(resolveTheme(parseTheme('light'), true), 'light');
  assert.equal(resolveTheme('system', true), 'dark');
  assert.equal(resolveTheme('system', false), 'light');
});

test('the overview chart reports returned counts and uses an explicit remainder for other states', () => {
  const empty: OrderMetricsSummary = {
    totalOrders: 0, awaitingPaymentCount: 0, inventoryPendingCount: 0, inventoryFailedCount: 0,
    cancellationPendingCount: 0, cancelledCount: 0, expiredCount: 0, activeCustomers: 0,
    recoverableIntentCount: 0, awaitingPaymentTotalValue: 0,
  };
  assert.deepEqual(orderStatusRows(empty), []);
  assert.deepEqual(orderStatusRows({ ...empty, totalOrders: 5, confirmedCount: 2, awaitingPaymentCount: 1 }), [
    { label: 'Confirmed', count: 2, tone: 'positive' },
    { label: 'Awaiting payment', count: 1, tone: 'blue' },
    { label: 'Other order states', count: 2, tone: 'neutral' },
  ]);
});
