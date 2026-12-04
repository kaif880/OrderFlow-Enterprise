import { useLocation } from 'react-router-dom';
import { LoadingState } from '../../components/ui/LoadingState';
import { PaginationControls } from '../../components/inventory/PaginationControls';
import { useResource } from '../../context/useResource';
import type { PageResponse } from '../../types/inventory';
import { useCallback, useEffect, useState } from 'react';
import { Link, Route, Routes, useNavigate, useParams } from 'react-router-dom';
import {
  Activity,
  AlertOctagon,
  AlertTriangle,
  CheckCircle2,
  RefreshCw,
  ShieldAlert,
  Wrench,
} from 'lucide-react';
import { MetricCard } from '../../components/ui/MetricCard';
import { PageHeader } from '../../components/ui/PageHeader';
import { StatusBadge } from '../../components/ui/StatusBadge';
import { useAuth } from '../../context/AuthContext';
import { validRecoveryReason } from '../../config/recoveryReason';
import { canRecoverIncidents } from '../../config/rbac';
import {
  acknowledgeIncident,
  addIncidentNote,
  fetchIncidentDetail,
  fetchIncidents,
  fetchIncidentSummary,
  recoverIncident,
  resolveIncident,
} from '../../services/incidentsApi';
import { fetchDlqEvents, fetchOutboxEvents, fetchSagas } from '../../services/eventMonitorApi';
import { fetchPlatformResilience } from '../../services/platformApi';
import type {
  IncidentDetailResponse,
  IncidentItem,
  IncidentRecoveryActionType,
  IncidentSeverity,
  IncidentStatus,
} from '../../types/incidents';
import type { InboxEventItem, OutboxEventItem, SagaSummaryItem } from '../../types/events';
import type { PlatformResilienceSnapshot } from '../../types/platform';

function SeverityPill({ severity }: { severity: IncidentSeverity }) {
  const styles: Record<IncidentSeverity, string> = {
    CRITICAL: 'border-rose-300 bg-rose-100 text-rose-800',
    HIGH: 'border-amber-300 bg-amber-100 text-amber-800',
    MEDIUM: 'border-blue-200 bg-blue-50 text-blue-700',
    LOW: 'border-slate-200 bg-slate-100 text-slate-700',
  };
  return (
    <span className={`inline-flex items-center rounded border px-2 py-0.5 text-[11px] font-semibold ${styles[severity]}`}>
      {severity}
    </span>
  );
}

function IncidentStatusPill({ status }: { status: IncidentStatus }) {
  const styles: Record<IncidentStatus, string> = {
    OPEN: 'border-rose-200 bg-rose-50 text-rose-700',
    ACKNOWLEDGED: 'border-amber-200 bg-amber-50 text-amber-700',
    RESOLVED: 'border-emerald-200 bg-emerald-50 text-emerald-700',
  };
  return (
    <span className={`inline-flex items-center rounded border px-2 py-0.5 text-[11px] font-semibold ${styles[status]}`}>
      {status}
    </span>
  );
}

function BreakerStatePill({ state }: { state: string }) {
  const upper = state.toUpperCase();
  const style =
    upper === 'CLOSED'
      ? 'border-emerald-200 bg-emerald-50 text-emerald-700'
      : upper === 'OPEN' || upper === 'FORCED_OPEN'
        ? 'border-rose-300 bg-rose-100 text-rose-800'
        : 'border-amber-200 bg-amber-50 text-amber-700';
  return (
    <span className={`inline-flex items-center rounded border px-2 py-0.5 text-[11px] font-semibold ${style}`}>
      {state}
    </span>
  );
}

function IncidentDetailView({ onChanged }: { onChanged: () => void }) {
  const { incidentId } = useParams<{ incidentId: string }>();
  const { user } = useAuth();
  const canRecover = canRecoverIncidents(user?.roles);

  const [detail, setDetail] = useState<IncidentDetailResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const [ackNotes, setAckNotes] = useState('');
  const [noteInput, setNoteInput] = useState('');
  const [resolveSummary, setResolveSummary] = useState('');
  const [recoverReason, setRecoverReason] = useState('');

  const load = useCallback(async () => {
    if (!incidentId) return;
    setLoading(true);
    setError(null);
    try {
      const data = await fetchIncidentDetail(incidentId);
      setDetail(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load incident detail');
    } finally {
      setLoading(false);
    }
  }, [incidentId]);

  useEffect(() => {
    void load();
  }, [load]);

  const handleAcknowledge = async () => {
    if (!incidentId) return;
    setBusy(true);
    setError(null);
    setFeedback(null);
    try {
      await acknowledgeIncident(incidentId, ackNotes.trim() || undefined);
      setAckNotes('');
      setFeedback('Incident acknowledged and recorded in audit log.');
      await load();
      onChanged();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Acknowledge failed');
    } finally {
      setBusy(false);
    }
  };

  const handleAddNote = async () => {
    if (!incidentId || noteInput.trim().length < 3) return;
    setBusy(true);
    setError(null);
    setFeedback(null);
    try {
      await addIncidentNote(incidentId, noteInput.trim());
      setNoteInput('');
      setFeedback('Investigation note appended.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Add note failed');
    } finally {
      setBusy(false);
    }
  };

  const handleRecover = async (actionType: IncidentRecoveryActionType) => {
    const reason = validRecoveryReason(recoverReason);
    if (!incidentId || !reason) {
      setError('Provide a recovery reason of at least 5 characters.');
      return;
    }
    setBusy(true);
    setError(null);
    setFeedback(null);
    try {
      const res = await recoverIncident(incidentId, actionType, reason);
      setRecoverReason('');
      setFeedback(`${res.message} (status: ${res.status})`);
      await load();
      onChanged();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Recovery action rejected');
      await load();
    } finally {
      setBusy(false);
    }
  };

  const handleResolve = async () => {
    if (!incidentId || resolveSummary.trim().length < 5) {
      setError('Provide a resolution summary of at least 5 characters.');
      return;
    }
    setBusy(true);
    setError(null);
    setFeedback(null);
    try {
      await resolveIncident(incidentId, resolveSummary.trim());
      setResolveSummary('');
      setFeedback('Incident marked as RESOLVED.');
      await load();
      onChanged();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Resolve failed');
    } finally {
      setBusy(false);
    }
  };

  if (loading && !detail) {
    return (
      <div className="rounded-lg border border-slate-200 bg-white p-6 text-sm text-slate-600">
        Loading incident trace and action timeline...
      </div>
    );
  }

  if (!detail) {
    return (
      <div className="rounded-lg border border-rose-200 bg-rose-50 p-6 text-sm text-rose-700">
        {error ?? 'Incident record not found.'}
      </div>
    );
  }

  const { incident, actions } = detail;
  const hasRecoveryTarget = Boolean(incident.outboxEventId || incident.inboxEventId || incident.compensationId);
  const orderServiceOwnsRecovery = incident.affectedService === 'order-service';

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-start justify-between gap-4 rounded-lg border border-slate-200 bg-white p-5">
        <div className="space-y-1.5">
          <div className="flex flex-wrap items-center gap-2">
            <Link to="/incidents" className="text-xs font-medium text-blue-600 hover:underline">
              &larr; All Incidents
            </Link>
            <span className="text-slate-300">|</span>
            <span className="font-mono text-xs font-semibold text-slate-600">{incident.incidentCode}</span>
            <SeverityPill severity={incident.severity} />
            <IncidentStatusPill status={incident.status} />
          </div>
          <h2 className="text-lg font-semibold text-slate-900">{incident.title}</h2>
          <p className="text-sm text-slate-600">{incident.summary}</p>
          <div className="flex flex-wrap gap-x-4 gap-y-1 pt-1 text-xs text-slate-500">
            <span>Service: <strong className="text-slate-800">{incident.affectedService}</strong></span>
            <span>Category: <strong className="text-slate-800">{incident.failureCategory}</strong></span>
            <span>Occurrences: <strong className="text-slate-800">{incident.occurrenceCount}</strong></span>
            <span>Retries: <strong className="text-slate-800">{incident.retryCount}</strong></span>
            {incident.correlationId && <span>Correlation: <code className="text-[11px]">{incident.correlationId}</code></span>}
          </div>
          <div className="flex flex-wrap gap-3 pt-1 text-xs">
            {incident.sagaId && (
              <Link to={`/events/sagas/${incident.sagaId}`} className="text-blue-600 hover:underline">
                Inspect Linked Saga &rarr;
              </Link>
            )}
            {incident.orderId && (
              <Link to={`/orders/${incident.orderId}`} className="text-blue-600 hover:underline">
                Inspect Linked Order &rarr;
              </Link>
            )}
          </div>
          {!orderServiceOwnsRecovery && (incident.outboxEventId || incident.inboxEventId) && (
            <p className="text-xs text-slate-500">
              Recovery is owned by {incident.affectedService}. Record <code>{incident.outboxEventId ?? incident.inboxEventId}</code>
            </p>
          )}
        </div>
        <button
          type="button"
          onClick={() => void load()}
          className="inline-flex items-center gap-1.5 rounded-md border border-slate-200 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
        >
          <RefreshCw className="h-3.5 w-3.5" />
          Refresh
        </button>
      </div>

      {error && <div role="alert" className="rounded-lg border border-rose-200 bg-rose-50 p-3 text-sm text-rose-700">{error}</div>}
      {feedback && (
        <div className="rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-700">
          {feedback}
        </div>
      )}

      {incident.lastError && (
        <div className="rounded-lg border border-slate-200 bg-slate-900 p-4 text-xs text-rose-200">
          <div className="mb-1 font-semibold uppercase tracking-wide text-slate-400">Latest Error Payload</div>
          <pre className="whitespace-pre-wrap break-all font-mono">{incident.lastError}</pre>
        </div>
      )}

      <div className="grid gap-5 lg:grid-cols-2">
        <div className="space-y-4 rounded-lg border border-slate-200 bg-white p-5">
          <h3 className="text-sm font-semibold text-slate-900">Operator Workflow</h3>

          {incident.status === 'OPEN' && (
            <div className="space-y-2 rounded-md border border-slate-200 bg-slate-50 p-3">
              <div className="text-xs font-semibold text-slate-800">Acknowledge Incident</div>
              <input
                type="text"
                value={ackNotes}
                onChange={(e) => setAckNotes(e.target.value)}
                placeholder="Optional triage note..."
                className="w-full rounded border border-slate-300 bg-white px-2.5 py-1.5 text-xs"
              />
              <button
                type="button"
                disabled={busy}
                onClick={() => void handleAcknowledge()}
                className="rounded bg-amber-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-amber-700 disabled:opacity-50"
              >
                Acknowledge
              </button>
            </div>
          )}

          <div className="space-y-2 rounded-md border border-slate-200 bg-slate-50 p-3">
            <div className="text-xs font-semibold text-slate-800">Append Investigation Note</div>
            <textarea
              rows={2}
              value={noteInput}
              onChange={(e) => setNoteInput(e.target.value)}
              placeholder="Document investigation findings, root cause, or manual checks..."
              className="w-full rounded border border-slate-300 bg-white px-2.5 py-1.5 text-xs"
            />
            <button
              type="button"
              disabled={busy || noteInput.trim().length < 3}
              onClick={() => void handleAddNote()}
              className="rounded bg-slate-800 px-3 py-1.5 text-xs font-medium text-white hover:bg-slate-900 disabled:opacity-50"
            >
              Add Note
            </button>
          </div>

          {incident.status !== 'RESOLVED' && (
            <div className="space-y-2 rounded-md border border-emerald-200 bg-emerald-50/50 p-3">
              <div className="text-xs font-semibold text-slate-800">Resolve Incident</div>
              <input
                type="text"
                value={resolveSummary}
                onChange={(e) => setResolveSummary(e.target.value)}
                placeholder="Resolution summary (min 5 chars)..."
                className="w-full rounded border border-slate-300 bg-white px-2.5 py-1.5 text-xs"
              />
              <button
                type="button"
                disabled={busy || resolveSummary.trim().length < 5}
                onClick={() => void handleResolve()}
                className="rounded bg-emerald-700 px-3 py-1.5 text-xs font-medium text-white hover:bg-emerald-800 disabled:opacity-50"
              >
                Mark Resolved
              </button>
            </div>
          )}

          {canRecover && orderServiceOwnsRecovery && hasRecoveryTarget && incident.status !== 'RESOLVED' && (
            <div className="space-y-2 rounded-md border border-blue-200 bg-blue-50/50 p-3">
              <div className="flex items-center gap-1.5 text-xs font-semibold text-blue-900">
                <Wrench className="h-3.5 w-3.5" />
                Guarded Recovery Actions (ADMIN / OPERATIONS_MANAGER)
              </div>
              <input
                type="text"
                value={recoverReason}
                onChange={(e) => setRecoverReason(e.target.value)}
                placeholder="Audit reason for executing recovery (min 5 chars)..." maxLength={500}
                className="w-full rounded border border-slate-300 bg-white px-2.5 py-1.5 text-xs"
              />
              <div className="flex flex-wrap gap-2">
                {incident.outboxEventId && (
                  <button
                    type="button"
                    disabled={busy || !validRecoveryReason(recoverReason)}
                    onClick={() => void handleRecover('REPLAY_OUTBOX')}
                    className="rounded bg-blue-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-blue-700 disabled:opacity-50"
                  >
                    Replay Outbox Event
                  </button>
                )}
                {incident.inboxEventId && (
                  <button
                    type="button"
                    disabled={busy || !validRecoveryReason(recoverReason)}
                    onClick={() => void handleRecover('REPLAY_DLQ')}
                    className="rounded bg-indigo-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-indigo-700 disabled:opacity-50"
                  >
                    Replay DLQ Event
                  </button>
                )}
                {incident.compensationId && (
                  <button
                    type="button"
                    disabled={busy || !validRecoveryReason(recoverReason)}
                    onClick={() => void handleRecover('RETRY_COMPENSATION')}
                    className="rounded bg-amber-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-amber-700 disabled:opacity-50"
                  >
                    Retry Compensation
                  </button>
                )}
              </div>
            </div>
          )}
        </div>

        <div className="rounded-lg border border-slate-200 bg-white p-5">
          <h3 className="text-sm font-semibold text-slate-900">Action Audit Timeline ({actions.length})</h3>
          <div className="mt-3 space-y-2.5">
            {actions.map((act) => (
              <div key={act.id} className="rounded border border-slate-100 bg-slate-50 p-3 text-xs">
                <div className="flex items-center justify-between gap-2">
                  <span className="font-semibold text-slate-800">{act.actionType}</span>
                  <span
                    className={`rounded px-1.5 py-0.5 text-[10px] font-semibold ${
                      act.outcome === 'REJECTED'
                        ? 'bg-rose-100 text-rose-700'
                        : act.outcome === 'SUCCEEDED'
                          ? 'bg-emerald-100 text-emerald-700'
                          : 'bg-slate-200 text-slate-700'
                    }`}
                  >
                    {act.outcome}
                  </span>
                </div>
                {act.notes && <p className="mt-1 text-slate-600">{act.notes}</p>}
                <div className="mt-1 flex items-center justify-between text-[11px] text-slate-400">
                  <span>{act.actorEmail}</span>
                  <span>{new Date(act.createdAt).toLocaleString()}</span>
                </div>
              </div>
            ))}
          </div>
        </div>
      </div>
    </div>
  );
}

export function IncidentsWorkspacePage() {
  const navigate = useNavigate();
  const [activeTab, setActiveTab] = useState<'incidents' | 'reliability' | 'interventions'>('incidents');

  const [incidents, setIncidents] = useState<IncidentItem[]>([]);
  const [statusFilter, setStatusFilter] = useState<string>('');
  const [severityFilter, setSeverityFilter] = useState<string>('');
  const [serviceFilter, setServiceFilter] = useState<string>('');

  const [resilience, setResilience] = useState<PlatformResilienceSnapshot | null>(null);
  const [interventionSagas, setInterventionSagas] = useState<SagaSummaryItem[]>([]);
  const [failedOutbox, setFailedOutbox] = useState<OutboxEventItem[]>([]);
  const [dlqItems, setDlqItems] = useState<InboxEventItem[]>([]);

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [page, setPage] = useState(0);
  const [listPage, setListPage] = useState<PageResponse<IncidentItem> | null>(null);
  const [refresh, setRefresh] = useState(0);
  const { pathname } = useLocation();
  const isDetail = /^\/incidents\/[^/]+/.test(pathname);
  const { user } = useAuth();
  const canInspectEvents = canRecoverIncidents(user?.roles);
  const { data: summary, error: summaryError } = useResource(fetchIncidentSummary, refresh);

  const refreshAll = () => setRefresh((value) => value + 1);

  useEffect(() => {
    if (isDetail) return;
    const controller = new AbortController();
    const { signal } = controller;
    setLoading(true);
    setError(null);

    async function loadTab() {
      if (activeTab === 'reliability') {
        const response = await fetchPlatformResilience(signal);
        if (!signal.aborted) setResilience(response.data ?? null);
      } else if (activeTab === 'interventions' && canInspectEvents) {
        const [sagas, outbox, dlq] = await Promise.all([
          fetchSagas({ status: 'MANUAL_INTERVENTION_REQUIRED', size: 20 }, signal),
          fetchOutboxEvents({ pendingOrFailedOnly: true, size: 20 }, signal),
          fetchDlqEvents({ size: 20 }, signal),
        ]);
        if (!signal.aborted) {
          setInterventionSagas(sagas.content);
          setFailedOutbox(outbox.content);
          setDlqItems(dlq.content);
        }
      } else {
        const response = await fetchIncidents({
          status: statusFilter || undefined,
          severity: severityFilter || undefined,
          affectedService: serviceFilter || undefined,
          page,
          size: 20,
        }, signal);
        if (!signal.aborted) {
          setIncidents(response.content);
          setListPage(response);
        }
      }
    }

    void loadTab().catch((error: unknown) => {
      if (!signal.aborted) setError(error instanceof Error ? error.message : 'Unable to load incident data.');
    }).finally(() => {
      if (!signal.aborted) setLoading(false);
    });
    return () => controller.abort();
  }, [activeTab, canInspectEvents, isDetail, page, refresh, serviceFilter, severityFilter, statusFilter]);

  const openTotal = (summary?.openCount ?? 0) + (summary?.acknowledgedCount ?? 0);
  const critHighCount = (summary?.criticalOpenCount ?? 0) + (summary?.highOpenCount ?? 0);

  return (
    <div className="space-y-5">
      <PageHeader
        title="Incidents & reliability"
        description="Triage failures, review service health, and recover eligible operations."
        breadcrumbs={[
          { label: 'Overview', to: '/' },
          { label: 'Incidents & Reliability' },
        ]}
        actions={
          <button
            type="button"
            onClick={() => void refreshAll()}
            className="inline-flex items-center gap-1.5 rounded-md border border-slate-200 bg-white px-3 py-2 text-xs font-medium text-slate-700 hover:bg-slate-50"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? 'animate-spin' : ''}`} />
            Refresh Telemetry
          </button>
        }
      />

      {summary && (
        <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
          <MetricCard
            label="Active Incidents"
            value={String(openTotal)}
            detail={`${summary.openCount} open · ${summary.acknowledgedCount} acknowledged · ${summary.resolvedCount} resolved`}
            icon={ShieldAlert}
            tone={openTotal > 0 ? 'warning' : 'success'}
          />
          <MetricCard
            label="Critical / High Active"
            value={String(critHighCount)}
            detail={`${summary.criticalOpenCount} CRITICAL · ${summary.highOpenCount} HIGH`}
            icon={AlertOctagon}
            tone={summary.criticalOpenCount > 0 ? 'danger' : critHighCount > 0 ? 'warning' : 'success'}
          />
          <MetricCard
            label="Intervention Sagas"
            value={String(summary.manualInterventionSagas)}
            detail={`${summary.pendingCompensationCount} pending/retrying compensations`}
            icon={AlertTriangle}
            tone={summary.manualInterventionSagas > 0 ? 'danger' : 'success'}
          />
          <MetricCard
            label="Outbox & DLQ Backlog"
            value={String(summary.failedOutboxCount + summary.deadLetterInboxCount)}
            detail={`${summary.pendingOutboxCount} pending outbox · ${summary.deadLetterInboxCount} DLQ`}
            icon={Activity}
            tone={summary.failedOutboxCount + summary.deadLetterInboxCount > 0 ? 'warning' : 'default'}
          />
        </div>
      )}

      {(error || summaryError) && <div role="alert" className="rounded-lg border border-rose-200 bg-rose-50 p-3 text-sm text-rose-700">{error ?? summaryError}</div>}

      <Routes>
        <Route path="/:incidentId" element={<IncidentDetailView onChanged={() => void refreshAll()} />} />
        <Route
          path="*"
          element={
            <div className="space-y-4">
              <div className="flex flex-wrap gap-2 border-b border-slate-200 pb-2">
                {(
                  [
                    ['incidents', 'Incident Feed'],
                    ['reliability', 'Resilience & Circuit Breakers'],
                    ['interventions', `Manual Interventions (${interventionSagas.length})`],
                  ] as const
                ).filter(([key]) => key !== 'interventions' || canInspectEvents).map(([key, label]) => (
                  <button
                    key={key}
                    type="button"
                    aria-pressed={activeTab === key} onClick={() => setActiveTab(key)}
                    className={`rounded-md px-3 py-1.5 text-xs font-semibold transition-colors ${
                      activeTab === key
                        ? 'bg-slate-900 text-white'
                        : 'bg-white text-slate-600 hover:bg-slate-100'
                    }`}
                  >
                    {label}
                  </button>
                ))}
              </div>

              {activeTab === 'incidents' && !error && (
                <div className="space-y-4">
                  <div className="flex flex-wrap items-center gap-3 rounded-lg border border-slate-200 bg-white p-3">
                    <select
                      aria-label="Filter by status"
                      value={statusFilter}
                      onChange={(e) => { setStatusFilter(e.target.value); setPage(0); }}
                      className="rounded border border-slate-300 bg-white px-2.5 py-1.5 text-xs text-slate-700"
                    >
                      <option value="">All Statuses</option>
                      <option value="OPEN">OPEN</option>
                      <option value="ACKNOWLEDGED">ACKNOWLEDGED</option>
                      <option value="RESOLVED">RESOLVED</option>
                    </select>
                    <select
                      aria-label="Filter by severity"
                      value={severityFilter}
                      onChange={(e) => { setSeverityFilter(e.target.value); setPage(0); }}
                      className="rounded border border-slate-300 bg-white px-2.5 py-1.5 text-xs text-slate-700"
                    >
                      <option value="">All Severities</option>
                      <option value="CRITICAL">CRITICAL</option>
                      <option value="HIGH">HIGH</option>
                      <option value="MEDIUM">MEDIUM</option>
                      <option value="LOW">LOW</option>
                    </select>
                    <select
                      aria-label="Filter by service"
                      value={serviceFilter}
                      onChange={(e) => { setServiceFilter(e.target.value); setPage(0); }}
                      className="rounded border border-slate-300 bg-white px-2.5 py-1.5 text-xs text-slate-700"
                    >
                      <option value="">All Services</option>
                      <option value="order-service">order-service</option>
                      <option value="inventory-service">inventory-service</option>
                      <option value="payment-service">payment-service</option>
                      <option value="notification-service">notification-service</option>
                    </select>
                  </div>

                  <div className="overflow-hidden rounded-lg border border-slate-200 bg-white">
                    {loading ? <LoadingState title="Loading incidents…" rows={3} /> : incidents.length === 0 ? (
                      <div className="flex flex-col items-center justify-center p-10 text-center">
                        <CheckCircle2 className="h-8 w-8 text-emerald-500" />
                        <p className="mt-2 text-sm font-semibold text-slate-800">No matching incidents recorded</p>
                        <p className="text-xs text-slate-500">
                          Circuit breaker openings, broker outages, DLQ items, and stuck Sagas appear here automatically.
                        </p>
                      </div>
                    ) : (
                      <div className="overflow-x-auto">
                        <table className="min-w-full divide-y divide-slate-200 text-left text-xs">
                          <thead className="bg-slate-50 text-[11px] font-semibold uppercase tracking-wider text-slate-500">
                            <tr>
                              <th className="px-4 py-2.5">Code / Incident</th>
                              <th className="px-4 py-2.5">Severity</th>
                              <th className="px-4 py-2.5">Status</th>
                              <th className="px-4 py-2.5">Service</th>
                              <th className="px-4 py-2.5">Occurrences</th>
                              <th className="px-4 py-2.5">Last Seen</th>
                              <th className="px-4 py-2.5 text-right">Action</th>
                            </tr>
                          </thead>
                          <tbody className="divide-y divide-slate-200 bg-white">
                            {incidents.map((inc) => (
                              <tr key={inc.id} className="hover:bg-slate-50">
                                <td className="px-4 py-3">
                                  <div className="font-mono text-[11px] font-semibold text-slate-500">{inc.incidentCode}</div>
                                  <div className="font-semibold text-slate-900">{inc.title}</div>
                                  <div className="text-[11px] text-slate-500">{inc.failureCategory}</div>
                                </td>
                                <td className="px-4 py-3"><SeverityPill severity={inc.severity} /></td>
                                <td className="px-4 py-3"><IncidentStatusPill status={inc.status} /></td>
                                <td className="px-4 py-3 font-medium text-slate-700">{inc.affectedService}</td>
                                <td className="px-4 py-3 tabular-nums text-slate-700">
                                  {inc.occurrenceCount} <span className="text-slate-400">({inc.retryCount} retries)</span>
                                </td>
                                <td className="px-4 py-3 text-slate-500">{new Date(inc.lastSeenAt).toLocaleString()}</td>
                                <td className="px-4 py-3 text-right">
                                  <button
                                    type="button"
                                    onClick={() => navigate(`/incidents/${inc.id}`)}
                                    className="rounded border border-slate-200 bg-white px-2.5 py-1 text-xs font-medium text-blue-600 hover:bg-blue-50"
                                  >
                                    Inspect
                                  </button>
                                </td>
                              </tr>
                            ))}
                          </tbody>
                        </table>
                      </div>
                    )}
                  </div>
                  {listPage && !loading && <PaginationControls {...listPage} onPageChange={setPage} />}
                </div>
              )}

              {activeTab !== 'incidents' && loading && <LoadingState rows={3} />}
              {activeTab === 'reliability' && !loading && !error && (
                <div className="space-y-5">
                  <div className="rounded-lg border border-slate-200 bg-white p-5">
                    <h3 className="text-sm font-semibold text-slate-900">Live Microservice & Dependency Health</h3>
                    <div className="mt-3 grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
                      {(resilience?.services ?? []).map((svc) => (
                        <div key={svc.serviceId} className="rounded-md border border-slate-200 p-3.5 text-xs">
                          <div className="flex items-center justify-between">
                            <span className="font-semibold text-slate-900">{svc.displayName}</span>
                            <StatusBadge status={svc.status} />
                          </div>
                          <div className="mt-1.5 text-slate-500">
                            Port :{svc.port} &middot; {svc.latencyMs != null ? `${svc.latencyMs}ms` : 'N/A'}
                          </div>
                          {Object.keys(svc.components).length > 0 && (
                            <div className="mt-2 flex flex-wrap gap-1.5">
                              {Object.entries(svc.components).map(([comp, st]) => (
                                <span
                                  key={comp}
                                  className={`rounded px-1.5 py-0.5 text-[10px] font-medium ${
                                    st === 'UP' ? 'bg-emerald-50 text-emerald-700' : 'bg-rose-50 text-rose-700'
                                  }`}
                                >
                                  {comp}: {st}
                                </span>
                              ))}
                            </div>
                          )}
                          {svc.error && <p className="mt-1.5 text-[11px] text-rose-600">{svc.error}</p>}
                        </div>
                      ))}
                    </div>
                  </div>

                  <div className="grid gap-5 lg:grid-cols-2">
                    <div className="rounded-lg border border-slate-200 bg-white p-5">
                      <h3 className="text-sm font-semibold text-slate-900">Resilience4j Circuit Breakers</h3>
                      <div className="mt-3 space-y-2.5 text-xs">
                        {(resilience?.circuitBreakers ?? []).length === 0 ? (
                          <p className="text-slate-500">No active circuit breaker metrics reported yet.</p>
                        ) : (
                          resilience?.circuitBreakers.map((cb) => (
                            <div key={`${cb.service}:${cb.name}`} className="flex items-center justify-between rounded border border-slate-100 bg-slate-50 p-3">
                              <div>
                                <div className="font-semibold text-slate-800">{cb.service} &rarr; {cb.name}</div>
                                <div className="text-[11px] text-slate-500">
                                  Buffered: {cb.bufferedCalls} &middot; Failed: {cb.failedCalls} &middot; Blocked: {cb.notPermittedCalls}
                                </div>
                              </div>
                              <BreakerStatePill state={cb.state} />
                            </div>
                          ))
                        )}
                      </div>
                    </div>

                    <div className="rounded-lg border border-slate-200 bg-white p-5">
                      <h3 className="text-sm font-semibold text-slate-900">Resilience4j Client Bulkheads</h3>
                      <div className="mt-3 space-y-2.5 text-xs">
                        {(resilience?.bulkheads ?? []).length === 0 ? (
                          <p className="text-slate-500">No semaphore bulkheads initialized yet.</p>
                        ) : (
                          resilience?.bulkheads.map((bh) => (
                            <div key={`${bh.service}:${bh.name}`} className="flex items-center justify-between rounded border border-slate-100 bg-slate-50 p-3">
                              <span className="font-semibold text-slate-800">{bh.service} &rarr; {bh.name}</span>
                              <span className="font-mono font-semibold text-slate-700">
                                {bh.availableConcurrentCalls} / {bh.maxAllowedConcurrentCalls} slots free
                              </span>
                            </div>
                          ))
                        )}
                      </div>
                    </div>
                  </div>
                </div>
              )}

              {activeTab === 'interventions' && canInspectEvents && !loading && !error && (
                <div className="grid gap-5 lg:grid-cols-2">
                  <div className="rounded-lg border border-slate-200 bg-white p-5">
                    <h3 className="text-sm font-semibold text-slate-900">Manual Intervention Sagas ({interventionSagas.length})</h3>
                    <div className="mt-3 space-y-2.5 text-xs">
                      {interventionSagas.length === 0 ? (
                        <p className="text-slate-500">No Sagas currently require manual intervention.</p>
                      ) : (
                        interventionSagas.map((s) => (
                          <div key={s.id} className="rounded border border-rose-200 bg-rose-50/40 p-3">
                            <div className="flex items-center justify-between">
                              <Link to={`/events/sagas/${s.id}`} className="font-semibold text-blue-600 hover:underline">
                                {s.orderNumber} ({s.sagaType})
                              </Link>
                              <span className="rounded bg-rose-100 px-2 py-0.5 text-[10px] font-semibold text-rose-800">
                                {s.status}
                              </span>
                            </div>
                            {s.failureReason && <p className="mt-1 text-rose-700">{s.failureReason}</p>}
                          </div>
                        ))
                      )}
                    </div>
                  </div>

                  <div className="rounded-lg border border-slate-200 bg-white p-5">
                    <h3 className="text-sm font-semibold text-slate-900">
                      Pending/Failed Outbox ({failedOutbox.length}) &amp; DLQ ({dlqItems.length})
                    </h3>
                    <div className="mt-3 space-y-2 text-xs">
                      {failedOutbox.slice(0, 10).map((o) => (
                        <div key={o.id} className="flex items-center justify-between rounded border border-slate-100 p-2.5">
                          <div>
                            <div className="font-medium text-slate-800">{o.eventType}</div>
                            <div className="text-[11px] text-slate-500">Attempts: {o.attemptCount}/{o.maxAttempts}</div>
                          </div>
                          <span className="rounded bg-amber-100 px-2 py-0.5 text-[10px] font-semibold text-amber-800">{o.status}</span>
                        </div>
                      ))}
                      {dlqItems.slice(0, 10).map((d) => (
                        <div key={d.id} className="flex items-center justify-between rounded border border-rose-100 p-2.5">
                          <div>
                            <div className="font-medium text-slate-800">DLQ: {d.eventType}</div>
                            <div className="text-[11px] text-slate-500">{d.consumerName}</div>
                          </div>
                          <span className="rounded bg-rose-100 px-2 py-0.5 text-[10px] font-semibold text-rose-800">{d.status}</span>
                        </div>
                      ))}
                      {failedOutbox.length === 0 && dlqItems.length === 0 && (
                        <p className="text-slate-500">No stuck outbox or dead-lettered consumer messages.</p>
                      )}
                    </div>
                  </div>
                </div>
              )}
            </div>
          }
        />
      </Routes>
    </div>
  );
}
