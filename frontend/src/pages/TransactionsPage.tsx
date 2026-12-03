import { PageHeader } from '../components/ui/PageHeader';
import { StatusBadge } from '../components/ui/StatusBadge';
import { PaymentTransactionsTab } from './payments/PaymentTransactionsTab';

export function TransactionsPage() {
  return (
    <div>
      <PageHeader
        title="Financial Transaction Ledger"
        description="Append-only cross-order payment authorization, capture, void, cancellation, and refund ledger."
        breadcrumbs={[{ label: 'Operations' }, { label: 'Transactions' }]}
        badge={<StatusBadge status="ACTIVE" label="Phase 5 Live" />}
      />
      <PaymentTransactionsTab />
    </div>
  );
}
