import { useState } from 'react';
import { ArrowUpRight, RefreshCw } from 'lucide-react';
import { Card } from '../components/ui/Card';
import { ErrorState } from '../components/ui/ErrorState';
import { LoadingState } from '../components/ui/LoadingState';
import { PageHeader } from '../components/ui/PageHeader';
import { StatusBadge } from '../components/ui/StatusBadge';
import { useResource } from '../context/useResource';
import { apiRequest, fetchPlatformHealth } from '../services/platformApi';
import type { MonitoringStatus } from '../types/platform';

const loadMonitoring = async (signal: AbortSignal) =>
  (await apiRequest<MonitoringStatus>('/api/v1/platform/monitoring', { signal })).data ?? null;
const loadHealth = async (signal: AbortSignal) => (await fetchPlatformHealth(signal)).data ?? null;

const monitorState = {
  AVAILABLE: { badge: 'UP', label: 'Available' },
  UNREACHABLE: { badge: 'DOWN', label: 'Unreachable' },
  DISABLED: { badge: 'UNKNOWN', label: 'Disabled' },
} as const;

export function MonitoringPage() {
  const [version, setVersion] = useState(0);
  const monitoring = useResource(loadMonitoring, version);
  const health = useResource(loadHealth, version);
  const refresh = () => setVersion((current) => current + 1);
  const grafana = monitoring.data;
  const snapshot = health.data;

  return (
    <div className="space-y-5">
      <PageHeader title="Monitoring" description="Service availability and operational dashboards."
        breadcrumbs={[{ label: 'Overview', to: '/' }, { label: 'Monitoring' }]}
        actions={<button type="button" className="secondary-button" onClick={refresh} disabled={monitoring.loading || health.loading}>
          <RefreshCw size={15} aria-hidden="true" /> Refresh checks
        </button>} />
      {monitoring.loading && <LoadingState title="Checking Grafana…" rows={2} />}
      {monitoring.error && <ErrorState title="Grafana check failed" message={monitoring.error} onRetry={refresh} />}
      {grafana && (
        <Card title="Grafana" subtitle="Infrastructure, request performance, and recovery dashboards"
          action={<StatusBadge status={monitorState[grafana.status].badge} label={monitorState[grafana.status].label} />}>
          {grafana.status === 'DISABLED' && <p className="muted text-sm">The optional monitoring stack is disabled for this environment.</p>}
          {grafana.status === 'UNREACHABLE' && <p className="muted text-sm">The gateway could not reach Grafana. Service health checks are shown separately.</p>}
          {grafana.status === 'AVAILABLE' && grafana.dashboardUrl && (
            <a className="primary-button inline-flex" href={grafana.dashboardUrl} target="_blank" rel="noopener noreferrer">
              Open Grafana <ArrowUpRight size={15} aria-hidden="true" />
            </a>
          )}
          <p className="muted mt-3 text-xs">Checked {new Date(grafana.checkedAt).toLocaleTimeString()}</p>
        </Card>
      )}
      {health.loading && <LoadingState title="Checking services…" rows={5} />}
      {health.error && <ErrorState title="Service health check failed" message={health.error} onRetry={refresh} />}
      {snapshot && (
        <Card title="Service health" subtitle={`${snapshot.healthyServices} of ${snapshot.totalServices} downstream services healthy`}>
          <ul className="divide-y divide-[var(--line)]">
            <li className="flex flex-wrap items-center justify-between gap-2 py-2.5">
              <span>API Gateway</span><StatusBadge status={snapshot.gatewayStatus} />
            </li>
            {snapshot.services.map((service) => (
              <li key={service.serviceId} className="flex flex-wrap items-center justify-between gap-2 py-2.5">
                <span>{service.displayName}</span>
                <div className="flex items-center gap-3">
                  {service.latencyMs != null && <span className="muted text-xs tabular-nums">{service.latencyMs} ms probe</span>}
                  <StatusBadge status={service.status} />
                </div>
              </li>
            ))}
          </ul>
        </Card>
      )}
    </div>
  );
}
