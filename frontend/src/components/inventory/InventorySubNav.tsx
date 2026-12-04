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
    <nav className="workspace-tabs" aria-label="Inventory navigation">
      {INVENTORY_TABS.map((tab) => (
        <NavLink
          key={tab.path}
          to={tab.path}
          end={tab.end}

        >
          {tab.label}
        </NavLink>
      ))}
    </nav>
  );
}
