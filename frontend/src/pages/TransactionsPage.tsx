import { PageHeader } from '../components/ui/PageHeader';
import { PaymentTransactionsTab } from './payments/PaymentTransactionsTab';

export function TransactionsPage() {
  return (
    <div className="space-y-5">
      <PageHeader
        title="Transactions"
        description="Append-only cross-order payment authorization, capture, void, cancellation, and refund ledger."
        breadcrumbs={[{ label: 'Operations' }, { label: 'Transactions' }]}
      />
      <PaymentTransactionsTab />
    </div>
  );
}
