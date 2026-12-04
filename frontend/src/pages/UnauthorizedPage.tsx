import { ShieldOff } from 'lucide-react';
import { Link } from 'react-router-dom';
import { useAuth } from '../context/AuthContext';
import { PageHeader } from '../components/ui/PageHeader';
import { StatusBadge } from '../components/ui/StatusBadge';

export function UnauthorizedPage() {
  const { user } = useAuth();

  return (
    <div className="space-y-6">
      <PageHeader
        title="Access restricted"
        description="Your account is missing access to this workspace."
        breadcrumbs={[{ label: 'OrderFlow Enterprise', to: '/' }, { label: 'Unauthorized' }]}
        badge={<StatusBadge status="DOWN" label="403 Forbidden" />}
      />

      <div className="rounded-lg border border-slate-200 bg-white p-8">
        <div className="mx-auto max-w-xl text-center">
          <div className="mx-auto mb-4 flex h-12 w-12 items-center justify-center rounded-lg border border-rose-200 bg-rose-50 text-rose-600">
            <ShieldOff className="h-6 w-6" />
          </div>
          <h2 className="text-base font-semibold text-slate-900">Request access from an administrator</h2>
          <p className="mt-1.5 text-sm text-slate-600">
            Signed in as <span className="font-mono text-slate-900">{user?.email ?? 'unknown'}</span> with roles{' '}
            <span className="font-mono text-slate-900">
              {user?.roles.length ? user.roles.join(', ') : 'none'}
            </span>
            .
          </p>
          <div className="mt-6">
            <Link
              to="/"
              className="primary-button"
            >
              Return to overview
            </Link>
          </div>
        </div>
      </div>
    </div>
  );
}
