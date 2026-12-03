import { NavLink } from 'react-router-dom';

const ORDER_TABS = [
  { label: 'Orders Overview', path: '/orders', end: true },
  { label: 'Create Order', path: '/orders/new' },
  { label: 'Customers', path: '/orders/customers' },
  { label: 'Recovery Queue', path: '/orders/recovery' },
];

export function OrderSubNav() {
  return (
    <div className="mb-5 flex flex-wrap gap-1.5 rounded-lg border border-slate-200 bg-white p-1.5">
      {ORDER_TABS.map((tab) => (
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
