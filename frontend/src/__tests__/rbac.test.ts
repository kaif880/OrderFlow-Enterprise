import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { NAV_ITEMS } from '../config/navigation';
import { hasAllowedRole, MODULE_ALLOWED_ROLES } from '../config/rbac';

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
  assert.equal(hasAllowedRole(['VIEWER'], MODULE_ALLOWED_ROLES.payments), false);
  assert.equal(hasAllowedRole(['OPERATIONS_MANAGER'], MODULE_ALLOWED_ROLES['audit-logs']), true);
  assert.equal(hasAllowedRole(['INVENTORY_MANAGER'], MODULE_ALLOWED_ROLES['audit-logs']), false);
  assert.equal(hasAllowedRole(['VIEWER'], MODULE_ALLOWED_ROLES.overview), true);
  assert.equal(hasAllowedRole(['VIEWER'], undefined), true);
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
    assert.equal(content.includes('localStorage'), false, `Unexpected localStorage in ${file}`);
    assert.equal(content.includes('sessionStorage'), false, `Unexpected sessionStorage in ${file}`);
  }
});
