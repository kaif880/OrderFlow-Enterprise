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
        title="Access Restricted"
        description="Your assigned RBAC roles do not permit access to the requested operational module."
        breadcrumbs={[{ label: 'OrderFlow Enterprise', to: '/' }, { label: 'Unauthorized' }]}
        badge={<StatusBadge status="DOWN" label="403 Forbidden" />}
      />

      <div className="rounded-lg border border-slate-200 bg-white p-8">
        <div className="mx-auto max-w-xl text-center">
          <div className="mx-auto mb-4 flex h-12 w-12 items-center justify-center rounded-lg border border-rose-200 bg-rose-50 text-rose-600">
            <ShieldOff className="h-6 w-6" />
          </div>
          <h2 className="text-base font-semibold text-slate-900">Insufficient RBAC Permissions</h2>
          <p className="mt-1.5 text-sm text-slate-600">
            Signed in as <span className="font-mono text-slate-900">{user?.email ?? 'unknown'}</span> with roles{' '}
            <span className="font-mono text-slate-900">
              {user?.roles.length ? user.roles.join(', ') : 'none'}
            </span>
            . Contact an <span className="font-mono">ADMIN</span> if you require elevated privileges.
          </p>
          <div className="mt-6">
            <Link
              to="/"
              className="inline-flex items-center rounded-md bg-blue-600 px-4 py-2 text-xs font-medium text-white hover:bg-blue-700"
            >
              Return to Overview
            </Link>
          </div>
        </div>
      </div>
    </div>
  );
}
