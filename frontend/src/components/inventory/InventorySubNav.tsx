import { NavLink } from 'react-router-dom';

export interface InventoryTabItem {
  label: string;
  path: string;
  end?: boolean;
}

const INVENTORY_TABS: InventoryTabItem[] = [
  { label: 'Overview & Stock', path: '/inventory', end: true },
  { label: 'Product Catalog', path: '/inventory/products' },
  { label: 'Categories', path: '/inventory/categories' },
  { label: 'Receive Stock', path: '/inventory/receive' },
  { label: 'Adjustments', path: '/inventory/adjust' },
  { label: 'Transfers', path: '/inventory/transfers' },
  { label: 'Reservations', path: '/inventory/reservations' },
  { label: 'Movements', path: '/inventory/movements' },
];

export function InventorySubNav() {
  return (
    <div className="mb-5 flex flex-wrap gap-1.5 rounded-lg border border-slate-200 bg-white p-1.5">
      {INVENTORY_TABS.map((tab) => (
        <NavLink
          key={tab.path}
          to={tab.path}
          end={tab.end}
          className={({ isActive }) =>
            `rounded-md px-3 py-1.5 text-xs font-medium transition-colors ${
              isActive
                ? 'bg-blue-600 text-white shadow-xs'
                : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900'
            }`
          }
        >
          {tab.label}
        </NavLink>
      ))}
    </div>
  );
}
