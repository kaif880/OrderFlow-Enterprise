import type { RoleName } from '../types/auth';

export const MODULE_ALLOWED_ROLES: Record<string, RoleName[]> = {
  overview: ['ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER', 'FINANCE_MANAGER', 'VIEWER'],
  orders: ['ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER', 'FINANCE_MANAGER', 'VIEWER'],
  inventory: ['ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER', 'VIEWER'],
  warehouses: ['ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER', 'VIEWER'],
  payments: ['ADMIN', 'FINANCE_MANAGER'],
  transactions: ['ADMIN', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER'],
  events: ['ADMIN', 'OPERATIONS_MANAGER'],
  incidents: ['ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER'],
  'audit-logs': ['ADMIN', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER'],
  'users-roles': ['ADMIN'],
  settings: ['ADMIN', 'OPERATIONS_MANAGER'],
};

export function hasAllowedRole(userRoles: string[] | undefined, allowedRoles?: RoleName[]): boolean {
  if (!allowedRoles || allowedRoles.length === 0) {
    return true;
  }
  if (!userRoles || userRoles.length === 0) {
    return false;
  }
  return allowedRoles.some((role) => userRoles.includes(role));
}
