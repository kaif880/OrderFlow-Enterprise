import { useState } from 'react';
import { RefreshCw } from 'lucide-react';
import { INFRASTRUCTURE_ENDPOINTS, REGISTERED_SERVICES } from '../config/navigation';
import { fetchGatewaySystemInfo, getApiBaseUrl } from '../services/platformApi';
import { useResource } from '../context/useResource';
import { Card } from '../components/ui/Card';
import { ErrorState } from '../components/ui/ErrorState';
import { LoadingState } from '../components/ui/LoadingState';
import { PageHeader } from '../components/ui/PageHeader';
import { ThemeControl } from '../components/ui/ThemeControl';

const loadGatewayInfo = (signal: AbortSignal) => fetchGatewaySystemInfo(signal).then(({ data }) => data ?? null);

export function SettingsPage() {
  const [refresh, setRefresh] = useState(0);
  const { data: gatewayInfo, loading, error } = useResource(loadGatewayInfo, refresh);
  const onRefresh = () => setRefresh((value) => value + 1);
  const apiBase = getApiBaseUrl() || 'Vite Dev Proxy -> http://127.0.0.1:8080';

  return (
    <div className="space-y-6">
      <PageHeader
        title="Platform Settings & Diagnostics"
        description="Runtime frontend configuration, API Gateway metadata, and isolated port assignments."
        breadcrumbs={[
          { label: 'OrderFlow Enterprise', to: '/' },
          { label: 'Platform & Governance' },
          { label: 'Settings' },
        ]}
        actions={
          <button
            type="button"
            onClick={onRefresh}
            disabled={loading}
            className="inline-flex items-center gap-1.5 rounded-md border border-slate-300 bg-white px-3 py-2 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-60"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? 'animate-spin' : ''}`} />
            Re-check Gateway
          </button>
        }
      />

      {loading && !gatewayInfo && (
        <LoadingState
          title="Querying API Gateway metadata"
          description="Requesting /api/v1/system/info..."
          rows={3}
        />
      )}

      {error && (
        <ErrorState
          title="Gateway System Info Unavailable"
          message={error}
          onRetry={onRefresh}
        />
      )}

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
        <Card
          title="Frontend Runtime Configuration"
          subtitle="Active client bindings for this dashboard session"
        >
          <dl className="divide-y divide-slate-200 text-sm">
            <div className="flex items-center justify-between py-2.5">
              <dt className="text-slate-500">Frontend Port</dt>
              <dd className="font-mono text-slate-900">5174</dd>
            </div>
            <div className="flex items-center justify-between py-2.5">
              <dt className="text-slate-500">API Gateway Target</dt>
              <dd className="font-mono text-slate-900">{apiBase}</dd>
            </div>
            <div className="flex items-center justify-between py-2.5">
              <dt className="text-slate-500">Build Mode</dt>
              <dd className="font-mono text-slate-900">{import.meta.env.MODE}</dd>
            </div>
            <div className="flex items-center justify-between py-2.5">
              <dt className="text-slate-500">Console</dt>
              <dd className="font-mono text-slate-900">Enterprise operations</dd>
            </div>
          </dl>
          <div className="mt-4 max-w-64"><ThemeControl /></div>
        </Card>

        <Card
          title="API Gateway Live Runtime Metadata"
          subtitle="Fetched from GET /api/v1/system/info"
        >
          {gatewayInfo ? (
            <dl className="divide-y divide-slate-200 text-sm">
              <div className="flex items-center justify-between py-2.5">
                <dt className="text-slate-500">Service Name</dt>
                <dd className="font-mono text-slate-900">{gatewayInfo.serviceName}</dd>
              </div>
              <div className="flex items-center justify-between py-2.5">
                <dt className="text-slate-500">Version</dt>
                <dd className="font-mono text-slate-900">{gatewayInfo.version}</dd>
              </div>
              <div className="flex items-center justify-between py-2.5">
                <dt className="text-slate-500">Java Runtime</dt>
                <dd className="font-mono text-slate-900">{gatewayInfo.javaVersion}</dd>
              </div>
              <div className="flex items-center justify-between py-2.5">
                <dt className="text-slate-500">Active Profiles</dt>
                <dd className="font-mono text-slate-900">
                  {gatewayInfo.activeProfiles.length > 0
                    ? gatewayInfo.activeProfiles.join(', ')
                    : 'default'}
                </dd>
              </div>
              <div className="flex items-center justify-between py-2.5">
                <dt className="text-slate-500">Capabilities</dt>
                <dd className="text-right font-mono text-xs text-slate-700">
                  {gatewayInfo.capabilities.join(', ')}
                </dd>
              </div>
            </dl>
          ) : (
            <p className="text-sm text-slate-500">
              Start the API Gateway on port 8080 to inspect live JVM and Spring profile telemetry.
            </p>
          )}
        </Card>
      </div>

      <Card
        title="Port & Network Isolation Matrix"
        subtitle="Explicitly separated from concurrent local workspaces"
      >
        <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
          <div>
            <h3 className="mb-2 text-xs font-semibold uppercase tracking-wider text-slate-500">
              Microservice HTTP Ports
            </h3>
            <ul className="divide-y divide-slate-200 rounded-md border border-slate-200 bg-slate-50 text-xs">
              {REGISTERED_SERVICES.map((svc) => (
                <li key={svc.serviceId} className="flex items-center justify-between px-3 py-2">
                  <span className="font-medium text-slate-800">{svc.displayName}</span>
                  <span className="font-mono text-slate-700">127.0.0.1:{svc.port}</span>
                </li>
              ))}
            </ul>
          </div>
          <div>
            <h3 className="mb-2 text-xs font-semibold uppercase tracking-wider text-slate-500">
              Docker Infrastructure Ports
            </h3>
            <ul className="divide-y divide-slate-200 rounded-md border border-slate-200 bg-slate-50 text-xs">
              {INFRASTRUCTURE_ENDPOINTS.map((infra) => (
                <li key={infra.name} className="flex items-center justify-between px-3 py-2">
                  <span className="font-medium text-slate-800">{infra.name}</span>
                  <span className="font-mono text-slate-700">{infra.endpoint}</span>
                </li>
              ))}
            </ul>
          </div>
        </div>
      </Card>
    </div>
  );
}
