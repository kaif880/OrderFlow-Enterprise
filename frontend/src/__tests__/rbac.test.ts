import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { NAV_ITEMS } from '../config/navigation';
import {
  canMutateInventory,
  canMutateOrders,
  canMutatePayments,
  canRecoverIncidents,
  canReplayEvents,
  canMutateReservations,
  hasAllowedRole,
  MODULE_ALLOWED_ROLES,
} from '../config/rbac';

void test('every navigation item has an explicit RBAC policy matrix entry', () => {
  for (const item of NAV_ITEMS) {
    const allowed = MODULE_ALLOWED_ROLES[item.id];
    assert.ok(Array.isArray(allowed) && allowed.length > 0, `Missing RBAC roles for module ${item.id}`);
  }
});

void test('users-roles is restricted exclusively to ADMIN and denies other roles', () => {
  const allowed = MODULE_ALLOWED_ROLES['users-roles'];
  assert.deepEqual(allowed, ['ADMIN']);
  assert.equal(hasAllowedRole(['ADMIN'], allowed), true);
  assert.equal(hasAllowedRole(['OPERATIONS_MANAGER'], allowed), false);
  assert.equal(hasAllowedRole(['INVENTORY_MANAGER'], allowed), false);
  assert.equal(hasAllowedRole(['FINANCE_MANAGER'], allowed), false);
  assert.equal(hasAllowedRole(['VIEWER'], allowed), false);
  assert.equal(hasAllowedRole([], allowed), false);
  assert.equal(hasAllowedRole(undefined, allowed), false);
});

void test('domain module visibility respects least-privilege RBAC boundaries', () => {
  assert.equal(hasAllowedRole(['FINANCE_MANAGER'], MODULE_ALLOWED_ROLES.payments), true);
  assert.equal(hasAllowedRole(['FINANCE_MANAGER'], MODULE_ALLOWED_ROLES.inventory), true);
  assert.equal(hasAllowedRole(['FINANCE_MANAGER'], MODULE_ALLOWED_ROLES.warehouses), true);
  assert.equal(hasAllowedRole(['VIEWER'], MODULE_ALLOWED_ROLES.payments), false);
  assert.equal(hasAllowedRole(['OPERATIONS_MANAGER'], MODULE_ALLOWED_ROLES['audit-logs']), true);
  assert.equal(hasAllowedRole(['INVENTORY_MANAGER'], MODULE_ALLOWED_ROLES['audit-logs']), false);
  assert.equal(hasAllowedRole(['VIEWER'], MODULE_ALLOWED_ROLES.overview), true);
  assert.equal(hasAllowedRole(['ADMIN'], MODULE_ALLOWED_ROLES.monitoring), true);
  for (const role of ['VIEWER', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER', 'FINANCE_MANAGER']) {
    assert.equal(hasAllowedRole([role], MODULE_ALLOWED_ROLES.monitoring), false);
  }
  assert.equal(hasAllowedRole(['VIEWER'], undefined), true);
});

void test('inventory and reservation mutation helpers enforce Phase 3 RBAC boundaries', () => {
  assert.equal(canMutateInventory(['ADMIN']), true);
  assert.equal(canMutateInventory(['INVENTORY_MANAGER']), true);
  assert.equal(canMutateInventory(['OPERATIONS_MANAGER']), false);
  assert.equal(canMutateInventory(['FINANCE_MANAGER']), false);
  assert.equal(canMutateInventory(['VIEWER']), false);

  assert.equal(canMutateReservations(['ADMIN']), true);
  assert.equal(canMutateReservations(['INVENTORY_MANAGER']), true);
  assert.equal(canMutateReservations(['OPERATIONS_MANAGER']), true);
  assert.equal(canMutateReservations(['FINANCE_MANAGER']), false);
  assert.equal(canMutateReservations(['VIEWER']), false);

  assert.equal(canMutateOrders(['ADMIN']), true);
  assert.equal(canMutateOrders(['OPERATIONS_MANAGER']), true);
  assert.equal(canMutateOrders(['INVENTORY_MANAGER']), false);
  assert.equal(canMutateOrders(['FINANCE_MANAGER']), false);
  assert.equal(canMutateOrders(['VIEWER']), false);

  assert.equal(canMutatePayments(['ADMIN']), true);
  assert.equal(canMutatePayments(['FINANCE_MANAGER']), true);
  assert.equal(canMutatePayments(['OPERATIONS_MANAGER']), false);
  assert.equal(canMutatePayments(['INVENTORY_MANAGER']), false);
  assert.equal(canMutatePayments(['VIEWER']), false);

  assert.equal(canReplayEvents(['ADMIN']), true);
  assert.equal(canReplayEvents(['OPERATIONS_MANAGER']), true);
  assert.equal(canReplayEvents(['FINANCE_MANAGER']), false);
  assert.equal(canReplayEvents(['VIEWER']), false);

  assert.equal(canRecoverIncidents(['ADMIN']), true);
  assert.equal(canRecoverIncidents(['OPERATIONS_MANAGER']), true);
  assert.equal(canRecoverIncidents(['INVENTORY_MANAGER']), false);
  assert.equal(canRecoverIncidents(['FINANCE_MANAGER']), false);
  assert.equal(canRecoverIncidents(['VIEWER']), false);
});

void test('frontend never stores JWT or refresh secrets in browser web storage', () => {
  const srcRoot = path.resolve(process.cwd(), 'src');
  const files: string[] = [];

  function walk(dir: string): void {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const fullPath = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        if (entry.name !== '__tests__') {
          walk(fullPath);
        }
      } else if (entry.name.endsWith('.ts') || entry.name.endsWith('.tsx')) {
        files.push(fullPath);
      }
    }
  }

  walk(srcRoot);
  assert.ok(files.length > 0);
  for (const file of files) {
    const content = fs.readFileSync(file, 'utf8');
    if (file === path.join(srcRoot, 'context', 'themeStore.ts')) {
      const readsAndWrites = [...content.matchAll(/window\.localStorage\.(getItem|setItem)\(([^)]*)\)/g)];
      assert.deepEqual(readsAndWrites.map(([, action, args]) => [action, args]), [
        ['getItem', 'THEME_KEY'],
        ['setItem', 'THEME_KEY, preference'],
      ]);
      assert.doesNotMatch(content.replace(/window\.localStorage\.(getItem|setItem)\([^)]*\)/g, ''), /localStorage|sessionStorage/);
      continue;
    }
    assert.equal(content.includes('localStorage'), false, `Unexpected localStorage in ${file}`);
    assert.equal(content.includes('sessionStorage'), false, `Unexpected sessionStorage in ${file}`);
  }
});
