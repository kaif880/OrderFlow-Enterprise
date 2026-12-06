import type { RoleName } from '../types/auth';

export const MODULE_ALLOWED_ROLES: Record<string, RoleName[]> = {
  overview: ['ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER', 'FINANCE_MANAGER', 'VIEWER'],
  orders: ['ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER', 'FINANCE_MANAGER', 'VIEWER'],
  inventory: ['ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER', 'FINANCE_MANAGER', 'VIEWER'],
  warehouses: ['ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER', 'FINANCE_MANAGER', 'VIEWER'],
  payments: ['ADMIN', 'FINANCE_MANAGER'],
  transactions: ['ADMIN', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER'],
  events: ['ADMIN', 'OPERATIONS_MANAGER'],
  incidents: ['ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER'],
  'audit-logs': ['ADMIN', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER'],
  'users-roles': ['ADMIN'],
  monitoring: ['ADMIN'],
  settings: ['ADMIN', 'OPERATIONS_MANAGER'],
};

export const INVENTORY_MUTATION_ROLES: RoleName[] = ['ADMIN', 'INVENTORY_MANAGER'];
export const RESERVATION_MUTATION_ROLES: RoleName[] = ['ADMIN', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER'];
export const ORDER_MUTATION_ROLES: RoleName[] = ['ADMIN', 'OPERATIONS_MANAGER'];
export const PAYMENT_MUTATION_ROLES: RoleName[] = ['ADMIN', 'FINANCE_MANAGER'];
export const EVENT_REPLAY_ROLES: RoleName[] = ['ADMIN', 'OPERATIONS_MANAGER'];

export function hasAllowedRole(userRoles: string[] | undefined, allowedRoles?: RoleName[]): boolean {
  if (!allowedRoles || allowedRoles.length === 0) {
    return true;
  }
  if (!userRoles || userRoles.length === 0) {
    return false;
  }
  return allowedRoles.some((role) => userRoles.includes(role));
}

export function canMutateInventory(userRoles: string[] | undefined): boolean {
  return hasAllowedRole(userRoles, INVENTORY_MUTATION_ROLES);
}

export function canMutateReservations(userRoles: string[] | undefined): boolean {
  return hasAllowedRole(userRoles, RESERVATION_MUTATION_ROLES);
}

export function canMutateOrders(userRoles: string[] | undefined): boolean {
  return hasAllowedRole(userRoles, ORDER_MUTATION_ROLES);
}

export function canMutatePayments(userRoles: string[] | undefined): boolean {
  return hasAllowedRole(userRoles, PAYMENT_MUTATION_ROLES);
}

export function canReplayEvents(userRoles: string[] | undefined): boolean {
  return hasAllowedRole(userRoles, EVENT_REPLAY_ROLES);
}

export function canRecoverIncidents(userRoles: string[] | undefined): boolean {
  return hasAllowedRole(userRoles, EVENT_REPLAY_ROLES);
}
