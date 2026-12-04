import { NAV_ITEMS } from './navigation';
import { hasAllowedRole, MODULE_ALLOWED_ROLES } from './rbac';

const shortcuts = [
  { label: 'Customers', path: '/orders/customers', module: 'orders', keywords: 'directory buyer' },
  { label: 'Product catalog', path: '/inventory/products', module: 'inventory', keywords: 'sku products' },
  { label: 'Refunds', path: '/payments/refunds', module: 'payments', keywords: 'credit reimbursement' },
  { label: 'Notifications', path: '/events/notifications', module: 'events', keywords: 'alerts inbox' },
];

export function findCommands(query: string, roles: string[] | undefined) {
  const words = query.toLowerCase().trim().split(/\s+/);
  return [
    ...NAV_ITEMS.map((item) => ({ label: item.label, path: item.path, module: item.id, keywords: item.id === 'events' ? 'saga executions workflow steps' : '' })),
    ...shortcuts,
  ].filter((item) => {
    const allowed = MODULE_ALLOWED_ROLES[item.module];
    return allowed && hasAllowedRole(roles, allowed)
      && words.every((word) => `${item.label} ${item.keywords}`.toLowerCase().includes(word));
  });
}
