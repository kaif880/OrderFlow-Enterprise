import {
  Activity,
  Clock,
  Database,
  RefreshCw,
  Server,
  ShieldAlert,
} from 'lucide-react';
import { INFRASTRUCTURE_ENDPOINTS, REGISTERED_SERVICES } from '../config/navigation';
import type { PlatformHealthSnapshot, ServiceHealthSummary } from '../types/platform';
import { Card } from '../components/ui/Card';
import { DataTable, type DataColumn } from '../components/ui/DataTable';
import { ErrorState } from '../components/ui/ErrorState';
import { LoadingState } from '../components/ui/LoadingState';
import { MetricCard } from '../components/ui/MetricCard';
import { PageHeader } from '../components/ui/PageHeader';
import { StatusBadge } from '../components/ui/StatusBadge';

interface OverviewPageProps {
  snapshot: PlatformHealthSnapshot | null;
  correlationId?: string;
  loading: boolean;
  error: string | null;
  onRefresh: () => void;
}

export function OverviewPage({
  snapshot,
  correlationId,
  loading,
  error,
  onRefresh,
}: OverviewPageProps) {
  const serviceColumns: DataColumn<ServiceHealthSummary>[] = [
    {
      key: 'service',
      header: 'Microservice',
      render: (row) => (
        <div>
          <p className="font-medium text-slate-900">{row.displayName}</p>
          <p className="font-mono text-xs text-slate-500">{row.serviceId}</p>
        </div>
      ),
    },
    {
      key: 'port',
      header: 'Port',
      render: (row) => <span className="font-mono text-xs text-slate-700">:{row.port}</span>,
    },
    {
      key: 'status',
      header: 'Live Status',
      render: (row) => <StatusBadge status={row.status} />,
    },
    {
      key: 'latency',
      header: 'Probe Latency',
      render: (row) => (
        <span className="font-mono text-xs text-slate-700 tabular-nums">
          {row.latencyMs != null ? `${row.latencyMs} ms` : '—'}
        </span>
      ),
    },
    {
      key: 'mode',
      header: 'Profile / Infra Mode',
      render: (row) => (
        <div className="space-y-0.5 text-xs">
          <p className="font-mono text-slate-700">{row.infrastructureMode ?? 'Not reported'}</p>
          <p className="text-slate-500">
            {row.activeProfiles.length > 0 ? row.activeProfiles.join(', ') : 'No active profiles reported'}
          </p>
        </div>
      ),
    },
    {
      key: 'components',
      header: 'Actuator / Diagnostics',
      render: (row) => {
        if (row.error) {
          return <span className="font-mono text-xs text-rose-700">{row.error}</span>;
        }
        const entries = Object.entries(row.components);
        if (entries.length === 0) {
          return <span className="text-xs text-slate-500">Actuator UP</span>;
        }
        return (
          <div className="flex flex-wrap gap-1">
            {entries.map(([name, state]) => (
              <span
                key={name}
                className="rounded border border-slate-200 bg-slate-50 px-1.5 py-0.5 font-mono text-[11px] text-slate-700"
              >
                {name}:{state}
              </span>
            ))}
          </div>
        );
      },
    },
  ];

  const registeredColumns: DataColumn<(typeof REGISTERED_SERVICES)[number]>[] = [
    {
      key: 'service',
      header: 'Service',
      render: (row) => (
        <div>
          <p className="font-medium text-slate-900">{row.displayName}</p>
          <p className="font-mono text-xs text-slate-500">{row.serviceId}</p>
        </div>
      ),
    },
    {
      key: 'port',
      header: 'Port',
      render: (row) => <span className="font-mono text-xs text-slate-700">:{row.port}</span>,
    },
    {
      key: 'database',
      header: 'Data Ownership',
      render: (row) => <span className="font-mono text-xs text-slate-700">{row.database}</span>,
    },
    {
      key: 'broker',
      header: 'Cache / Messaging',
      render: (row) => <span className="font-mono text-xs text-slate-700">{row.brokerUsage}</span>,
    },
    {
      key: 'role',
      header: 'Architectural Responsibility',
      render: (row) => <span className="text-xs text-slate-600">{row.role}</span>,
    },
  ];

  const healthySummaryValue = snapshot
    ? `${snapshot.healthyServices} / ${snapshot.totalServices}`
    : 'Unavailable';

  const averageLatencyValue =
    snapshot && snapshot.averageLatencyMs != null ? `${snapshot.averageLatencyMs} ms` : '—';

  const unreachableCountValue = snapshot ? String(snapshot.unreachableServices) : '—';

  return (
    <div className="space-y-6">
      <PageHeader
        title="Platform Overview"
        description="Live operational telemetry from the OrderFlow API Gateway and downstream Spring Boot Actuator probes."
        breadcrumbs={[{ label: 'OrderFlow Enterprise', to: '/' }, { label: 'Overview' }]}
        badge={<StatusBadge status="ACTIVE" label="Phase 1 Foundation" />}
        actions={
          <button
            type="button"
            onClick={onRefresh}
            disabled={loading}
            className="inline-flex items-center gap-1.5 rounded-md bg-blue-600 px-3.5 py-2 text-xs font-medium text-white transition-colors hover:bg-blue-700 disabled:cursor-not-allowed disabled:opacity-60"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? 'animate-spin' : ''}`} />
            Refresh Live Probes
          </button>
        }
      />

      {/* Top Metrics Row: strictly honest live values or explicit Phase 1 boundaries */}
      <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <MetricCard
          label="Downstream Services UP"
          value={healthySummaryValue}
          detail={
            snapshot
              ? `Gateway status: ${snapshot.gatewayStatus}`
              : 'Requires live API Gateway on :8080'
          }
          icon={Server}
          tone={
            !snapshot
              ? 'muted'
              : snapshot.healthyServices === snapshot.totalServices
                ? 'success'
                : 'warning'
          }
        />
        <MetricCard
          label="Mean Probe Latency"
          value={averageLatencyValue}
          detail={
            snapshot?.averageLatencyMs != null
              ? 'Measured Gateway -> Actuator roundtrip'
              : 'No reachable downstream services'
          }
          icon={Clock}
          tone="default"
        />
        <MetricCard
          label="Unreachable Services"
          value={unreachableCountValue}
          detail={
            snapshot
              ? 'Live TCP/HTTP probe failures'
              : 'Start Gateway to execute health probes'
          }
          icon={Activity}
          tone={snapshot && snapshot.unreachableServices > 0 ? 'warning' : 'muted'}
        />
        <MetricCard
          label="Business Telemetry"
          value="Not Provisioned"
          detail="Orders, stock & payments begin in Phases 3–4"
          icon={Database}
          tone="muted"
        />
      </div>

      {loading && !snapshot && <LoadingState />}

      {error && (
        <ErrorState
          title="Live API Gateway Probe Unavailable"
          message={error}
          hint="Start the Gateway with: ./mvnw.cmd -pl gateway spring-boot:run -Dspring-boot.run.profiles=standalone"
          onRetry={onRefresh}
        />
      )}

      {snapshot && (
        <Card
          title="Live Downstream Microservice Health Matrix"
          subtitle="Real-time responses aggregated by GET /api/v1/platform/services-health"
          action={
            correlationId ? (
              <span className="rounded border border-slate-200 bg-slate-50 px-2 py-1 font-mono text-[11px] text-slate-600">
                corr: {correlationId}
              </span>
            ) : undefined
          }
        >
          <DataTable
            columns={serviceColumns}
            rows={snapshot.services}
            getRowKey={(row) => row.serviceId}
            emptyMessage="No downstream services configured in API Gateway."
          />
          <div className="mt-4 flex flex-wrap items-center justify-between gap-2 rounded-md border border-slate-200 bg-slate-50 px-3.5 py-2.5 text-xs text-slate-600">
            <span>{snapshot.note}</span>
            <span className="font-mono text-slate-500">
              Checked: {new Date(snapshot.checkedAt).toLocaleString()}
            </span>
          </div>
        </Card>
      )}

      {/* Honest Business Data Notice */}
      <div className="rounded-lg border border-blue-200 bg-blue-50/60 p-4">
        <div className="flex items-start gap-3">
          <ShieldAlert className="mt-0.5 h-5 w-5 shrink-0 text-blue-600" strokeWidth={1.75} />
          <div className="space-y-1 text-sm">
            <p className="font-semibold text-slate-900">
              Business Domain Metrics Are Intentionally Disabled in Phase 1
            </p>
            <p className="text-slate-700">
              Order volume, warehouse reservation throughput, payment authorizations, and RabbitMQ dead-letter
              counts are not fabricated. Once Phases 2 through 6 are implemented, these panels will bind
              directly to authenticated microservice APIs and Prometheus metrics.
            </p>
          </div>
        </div>
      </div>

      {/* Static Architecture & Port Reference */}
      <div className="grid grid-cols-1 gap-6 xl:grid-cols-3">
        <Card
          title="Registered Service Topology"
          subtitle="Independent Spring Boot services and isolated data boundaries"
          className="xl:col-span-2"
        >
          <DataTable
            columns={registeredColumns}
            rows={REGISTERED_SERVICES}
            getRowKey={(row) => row.serviceId}
          />
        </Card>

        <Card
          title="Isolated Docker Infrastructure"
          subtitle="Non-conflicting ports isolated from NexusRAG"
        >
          <div className="space-y-3">
            {INFRASTRUCTURE_ENDPOINTS.map((infra) => (
              <div
                key={infra.name}
                className="rounded-md border border-slate-200 bg-slate-50 p-3"
              >
                <div className="flex items-center justify-between gap-2">
                  <p className="text-xs font-semibold text-slate-900">{infra.name}</p>
                  <span className="font-mono text-xs font-medium text-blue-700">
                    {infra.endpoint}
                  </span>
                </div>
                <div className="mt-1.5 flex items-center justify-between text-[11px] text-slate-500">
                  <span>Container port: {infra.containerPort}</span>
                  <span className="font-mono">{infra.volume}</span>
                </div>
              </div>
            ))}
          </div>
        </Card>
      </div>
    </div>
  );
}
