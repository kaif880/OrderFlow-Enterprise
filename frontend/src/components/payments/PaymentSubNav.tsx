import { NavLink } from 'react-router-dom';

const PAYMENT_TABS = [
  { label: 'Payments Overview', path: '/payments', end: true },
  { label: 'Process Payment', path: '/payments/new' },
  { label: 'Transaction Ledger', path: '/payments/transactions' },
  { label: 'Refunds', path: '/payments/refunds' },
  { label: 'Failure Recovery', path: '/payments/recovery' },
];

export function PaymentSubNav() {
  return (
    <nav className="workspace-tabs" aria-label="Payment navigation">
      {PAYMENT_TABS.map((tab) => (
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
