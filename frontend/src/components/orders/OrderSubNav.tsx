import { NavLink } from 'react-router-dom';

const ORDER_TABS = [
  { label: 'Orders Overview', path: '/orders', end: true },
  { label: 'Create Order', path: '/orders/new' },
  { label: 'Customers', path: '/orders/customers' },
  { label: 'Recovery Queue', path: '/orders/recovery' },
];

export function OrderSubNav() {
  return (
    <nav className="workspace-tabs" aria-label="Order navigation">
      {ORDER_TABS.map((tab) => (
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
