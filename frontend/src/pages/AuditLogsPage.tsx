import { useCallback, useEffect, useState } from 'react';
import { FileText, RefreshCw } from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import { fetchSecurityAuditEvents } from '../services/authApi';
import { ApiClientError } from '../services/platformApi';
import type { SecurityAuditEventItem } from '../types/auth';
import { Card } from '../components/ui/Card';
import { DataTable, type DataColumn } from '../components/ui/DataTable';
import { EmptyState } from '../components/ui/EmptyState';
import { ErrorState } from '../components/ui/ErrorState';
import { LoadingState } from '../components/ui/LoadingState';
import { PageHeader } from '../components/ui/PageHeader';
import { StatusBadge } from '../components/ui/StatusBadge';

export function AuditLogsPage() {
  const { user } = useAuth();
  const isAdmin = user?.roles.includes('ADMIN') ?? false;

  const [events, setEvents] = useState<SecurityAuditEventItem[]>([]);
  const [loading, setLoading] = useState(isAdmin);
  const [error, setError] = useState<string | null>(null);

  const loadEvents = useCallback(async () => {
    if (!isAdmin) return;
    setLoading(true);
    setError(null);
    try {
      const res = await fetchSecurityAuditEvents(50);
      setEvents(res.data ?? []);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Failed to load security audit events.');
    } finally {
      setLoading(false);
    }
  }, [isAdmin]);

  useEffect(() => {
    void loadEvents();
  }, [loadEvents]);

  if (!isAdmin) {
    return (
      <div className="space-y-6">
        <PageHeader
          title="Audit Logs"
          description="Immutable administrative, security, and state-transition audit trails."
          breadcrumbs={[
            { label: 'OrderFlow Enterprise', to: '/' },
            { label: 'Platform & Governance' },
            { label: 'Audit Logs' },
          ]}
          badge={<StatusBadge status="PLANNED" label="Phase 6 (Business Audit)" />}
        />
        <EmptyState
          icon={FileText}
          title="Security Audit Stream Restricted to ADMIN"
          description="Full identity and security audit event inspection requires the ADMIN role. Business order and inventory audit streams will be added in Phase 6."
          phaseLabel="ADMIN / Phase 6"
          ownerService="auth-service (:8081)"
        />
      </div>
    );
  }

  const columns: DataColumn<SecurityAuditEventItem>[] = [
    {
      key: 'time',
      header: 'Timestamp',
      render: (row) => (
        <span className="font-mono text-xs text-slate-600">
          {new Date(row.occurredAt).toLocaleString()}
        </span>
      ),
    },
    {
      key: 'event',
      header: 'Event Type',
      render: (row) => (
        <span className="font-mono text-xs font-semibold text-slate-900">{row.eventType}</span>
      ),
    },
    {
      key: 'outcome',
      header: 'Outcome',
      render: (row) => (
        <StatusBadge
          status={
            row.outcome === 'SUCCESS'
              ? 'UP'
              : row.outcome === 'BLOCKED' || row.outcome === 'DENIED'
                ? 'DOWN'
                : 'DEGRADED'
          }
          label={row.outcome}
        />
      ),
    },
    {
      key: 'actor',
      header: 'Actor / Target',
      render: (row) => (
        <div className="text-xs">
          <p className="font-mono text-slate-800">{row.actorEmail ?? 'anonymous'}</p>
          {row.targetEmail && row.targetEmail !== row.actorEmail && (
            <p className="font-mono text-slate-500">Target: {row.targetEmail}</p>
          )}
        </div>
      ),
    },
    {
      key: 'reason',
      header: 'Details & Correlation',
      render: (row) => (
        <div className="text-xs">
          <p className="text-slate-700">{row.reason ?? '—'}</p>
          {row.correlationId && (
            <p className="font-mono text-[11px] text-slate-400">corr: {row.correlationId}</p>
          )}
        </div>
      ),
    },
  ];

  return (
    <div className="space-y-6">
      <PageHeader
        title="Security Audit Logs"
        description="Immutable security audit trail recorded in PostgreSQL (logins, failures, token reuse, password changes, role updates, and denials)."
        breadcrumbs={[
          { label: 'OrderFlow Enterprise', to: '/' },
          { label: 'Platform & Governance' },
          { label: 'Audit Logs' },
        ]}
        badge={<StatusBadge status="ACTIVE" label="Live Auth Audit (Phase 2)" />}
        actions={
          <button
            type="button"
            onClick={() => void loadEvents()}
            disabled={loading}
            className="inline-flex items-center gap-1.5 rounded-md border border-slate-300 bg-white px-3 py-2 text-xs font-medium text-slate-700 hover:bg-slate-50"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? 'animate-spin' : ''}`} />
            Refresh
          </button>
        }
      />

      {error && <ErrorState title="Unable to Load Audit Events" message={error} onRetry={() => void loadEvents()} />}

      {loading && events.length === 0 ? (
        <LoadingState title="Loading security audit trail" description="Querying Auth Service (:8081)..." />
      ) : (
        <Card
          title="Recent Security Audit Events"
          subtitle="Credentials and raw tokens are never stored in audit records"
        >
          <DataTable
            columns={columns}
            rows={events}
            getRowKey={(row) => row.id}
            emptyMessage="No security audit events recorded yet."
          />
        </Card>
      )}
    </div>
  );
}
