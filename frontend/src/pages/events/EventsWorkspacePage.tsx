import { LoadingState } from '../../components/ui/LoadingState';
import { Modal } from '../../components/ui/Modal';
import { Timeline, TimelineEntry } from '../../components/ui/Timeline';
import { PageHeader } from '../../components/ui/PageHeader';
import { PaginationControls } from '../../components/inventory/PaginationControls';
import type { PageResponse } from '../../types/inventory';
import { useCallback, useEffect, useState } from 'react';
import { Link, Route, Routes, useLocation, useNavigate, useParams } from 'react-router-dom';
import { validRecoveryReason } from '../../config/recoveryReason';
import { canReplayEvents } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import {
  fetchDlqEvents,
  fetchEventSummary,
  fetchNotifications,
  fetchNotificationSummary,
  fetchOutboxEvents,
  fetchSagaDetail,
  fetchSagas,
  markNotificationRead,
  replayDlqEvent,
  replayOutboxEvent,
} from '../../services/eventMonitorApi';
import type {
  EventMonitorSummary,
  InboxEventItem,
  NotificationItem,
  NotificationSummary,
  OutboxEventItem,
  SagaDetailResponse,
  SagaSummaryItem,
} from '../../types/events';

const STATUS_BADGE: Record<string, string> = {
  COMPLETED: 'bg-emerald-50 text-emerald-700 border-emerald-200',
  PUBLISHED: 'bg-emerald-50 text-emerald-700 border-emerald-200',
  SUCCEEDED: 'bg-emerald-50 text-emerald-700 border-emerald-200',
  DELIVERED: 'bg-emerald-50 text-emerald-700 border-emerald-200',
  IN_PROGRESS: 'bg-blue-50 text-blue-700 border-blue-200',
  DISPATCHED: 'bg-blue-50 text-blue-700 border-blue-200',
  STARTED: 'bg-blue-50 text-blue-700 border-blue-200',
  PENDING: 'bg-amber-50 text-amber-700 border-amber-200',
  COMPENSATING: 'bg-amber-50 text-amber-700 border-amber-200',
  COMPENSATED: 'bg-indigo-50 text-indigo-700 border-indigo-200',
  FAILED_RETRYABLE: 'bg-orange-50 text-orange-700 border-orange-200',
  FAILED: 'bg-rose-50 text-rose-700 border-rose-200',
  FAILED_TERMINAL: 'bg-rose-50 text-rose-700 border-rose-200',
  DEAD_LETTERED: 'bg-rose-50 text-rose-700 border-rose-200',
};

function Badge({ value }: { value: string }) {
  const cls = STATUS_BADGE[value] ?? 'bg-slate-100 text-slate-700 border-slate-200';
  return (
    <span className={`inline-flex items-center rounded-full border px-2 py-0.5 text-xs font-medium ${cls}`}>
      {value.replace(/_/g, ' ')}
    </span>
  );
}

function SagaDetailView() {
  const { sagaId } = useParams<{ sagaId: string }>();
  const [detail, setDetail] = useState<SagaDetailResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);

  const load = useCallback(async () => {
    if (!sagaId) return;
    setLoading(true);
    setError(null);
    try {
      setDetail(await fetchSagaDetail(sagaId));
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Failed to load Saga detail');
    } finally {
      setLoading(false);
    }
  }, [sagaId]);

  useEffect(() => {
    void load();
  }, [load]);

  if (loading) {
    return <div className="rounded-xl border border-slate-200 bg-white p-6 text-sm text-slate-500">Loading Saga execution details...</div>;
  }
  if (error || !detail) {
    return (
      <div className="rounded-xl border border-rose-200 bg-rose-50 p-6 text-sm text-rose-700">
        {error ?? 'Saga not found'}{' '}
        <Link to="/events" className="ml-2 underline">Back to Event Monitor</Link>
      </div>
    );
  }

  const { saga, steps, history, compensations, outboxEvents, inboxEvents } = detail;

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-200 bg-white p-5">
        <div>
          <div className="flex items-center gap-3">
            <Link to="/events" className="text-sm font-medium text-blue-600 hover:underline">
              &larr; All Sagas
            </Link>
            <span className="text-slate-300">|</span>
            <h2 className="text-lg font-semibold text-slate-900">
              Saga for Order <Link to={`/orders/${saga.orderId}`} className="text-blue-600 hover:underline">{saga.orderNumber}</Link>
            </h2>
            <Badge value={saga.status} />
          </div>
          <p className="mt-1 text-xs text-slate-500">
            Saga ID: {saga.id} &middot; Correlation: {saga.correlationId} &middot; Current State: <span className="font-medium text-slate-700">{saga.currentState}</span>
          </p>
          {saga.failureReason && (
            <p className="mt-2 rounded-lg bg-rose-50 px-3 py-1.5 text-xs text-rose-700">{saga.failureReason}</p>
          )}
        </div>
        <button
          type="button"
          onClick={() => void load()}
          className="rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
        >
          Refresh
        </button>
      </div>

      {steps.length > 0 && <section className="dashboard-panel">
        <div className="panel-heading"><div><h2>Execution path</h2><p>Recorded dispatch and completion steps</p></div></div>
        <ol className="saga-path" aria-label="Saga execution steps">
          {[...steps].sort((first, second) => first.stepOrder - second.stepOrder).map((step) => (
            <li key={step.id}><strong>{step.stepName.replaceAll('_', ' ')}</strong><Badge value={step.status} /></li>
          ))}
        </ol>
      </section>}
      <div className="grid gap-6 lg:grid-cols-2">
        <div className="rounded-xl border border-slate-200 bg-white p-5">
          <h3 className="text-sm font-semibold text-slate-900">Saga Steps ({steps.length})</h3>
          <div className="mt-3 space-y-2.5">
            {steps.length === 0 ? (
              <p className="text-xs text-slate-500">No steps recorded yet.</p>
            ) : steps.map((s) => (
              <div key={s.id} className="rounded-lg border border-slate-100 bg-slate-50 p-3">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-semibold text-slate-800">{s.stepOrder}. {s.stepName}</span>
                  <Badge value={s.status} />
                </div>
                <p className="mt-1 text-[11px] text-slate-500">Key: {s.idempotencyKey} &middot; Attempts: {s.attemptCount}</p>
                {s.errorMessage && <p className="mt-1 text-xs text-rose-600">{s.errorMessage}</p>}
              </div>
            ))}
          </div>
        </div>

        <div className="rounded-xl border border-slate-200 bg-white p-5">
          <h3 className="text-sm font-semibold text-slate-900">Compensation Records ({compensations.length})</h3>
          <div className="mt-3 space-y-2.5">
            {compensations.length === 0 ? (
              <p className="text-xs text-slate-500">No compensations required for this Saga.</p>
            ) : compensations.map((c) => (
              <div key={c.id} className="rounded-lg border border-slate-100 bg-slate-50 p-3">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-semibold text-slate-800">{c.compensationType} ({c.targetService})</span>
                  <Badge value={c.status} />
                </div>
                <p className="mt-1 text-[11px] text-slate-500">Attempts: {c.attemptCount}/{c.maxAttempts} &middot; Key: {c.idempotencyKey}</p>
                {c.lastError && <p className="mt-1 text-xs text-rose-600">{c.lastError}</p>}
              </div>
            ))}
          </div>
        </div>
      </div>

      <div className="rounded-xl border border-slate-200 bg-white p-5">
        <h3 className="text-sm font-semibold text-slate-900">Workflow Timeline ({history.length})</h3>
        <div className="mt-3"><Timeline label="Saga workflow history">
          {history.map((h) => (
            <TimelineEntry key={h.id}><div className="flex w-full flex-wrap justify-between gap-2">
              <div>
                <span className="font-semibold text-slate-800">{h.fromState ? `${h.fromState} -> ` : ''}{h.toState}</span>
                {h.eventType && <span className="ml-2 rounded bg-slate-100 px-1.5 py-0.5 text-[11px] text-slate-600">{h.eventType}</span>}
                {h.reason && <p className="mt-0.5 text-slate-600">{h.reason}</p>}
              </div>
              <div className="text-right text-[11px] text-slate-400">
                <div>{new Date(h.occurredAt).toLocaleString()}</div>
                {h.actorEmail && <div>{h.actorEmail}</div>}
              </div>
            </div></TimelineEntry>
          ))}
        </Timeline></div>
      </div>

      <div className="grid gap-6 lg:grid-cols-2">
        <div className="rounded-xl border border-slate-200 bg-white p-5">
          <h3 className="text-sm font-semibold text-slate-900">Outbox Events ({outboxEvents.length})</h3>
          <div className="mt-3 space-y-2">
            {outboxEvents.map((o) => (
              <div key={o.id} className="flex items-center justify-between rounded-lg border border-slate-100 p-2.5 text-xs">
                <div>
                  <div className="font-medium text-slate-800">{o.eventType}</div>
                  <div className="text-[11px] text-slate-500">{o.routingKey} &middot; Attempts: {o.attemptCount}</div>
                </div>
                <Badge value={o.status} />
              </div>
            ))}
          </div>
        </div>
        <div className="rounded-xl border border-slate-200 bg-white p-5">
          <h3 className="text-sm font-semibold text-slate-900">Inbox Events ({inboxEvents.length})</h3>
          <div className="mt-3 space-y-2">
            {inboxEvents.length === 0 ? (
              <p className="text-xs text-slate-500">No inbound replies recorded yet.</p>
            ) : inboxEvents.map((i) => (
              <div key={i.id} className="flex items-center justify-between rounded-lg border border-slate-100 p-2.5 text-xs">
                <div>
                  <div className="font-medium text-slate-800">{i.eventType}</div>
                  <div className="text-[11px] text-slate-500">{i.consumerName} &middot; Attempts: {i.attemptCount}</div>
                </div>
                <Badge value={i.status} />
              </div>
            ))}
          </div>
        </div>
      </div>
    </div>
  );
}

export function EventsWorkspacePage() {
  const { user } = useAuth();
  const location = useLocation();
  const navigate = useNavigate();
  const allowReplay = canReplayEvents(user?.roles);

  const [summary, setSummary] = useState<EventMonitorSummary | null>(null);
  const [notifSummary, setNotifSummary] = useState<NotificationSummary | null>(null);
  const [sagas, setSagas] = useState<SagaSummaryItem[]>([]);
  const [outbox, setOutbox] = useState<OutboxEventItem[]>([]);
  const [dlq, setDlq] = useState<InboxEventItem[]>([]);
  const [notifications, setNotifications] = useState<NotificationItem[]>([]);
  const [statusFilter, setStatusFilter] = useState('');
  const [banner, setBanner] = useState<{ tone: 'ok' | 'err'; text: string } | null>(null);

  const [replayTarget, setReplayTarget] = useState<{ kind: 'outbox' | 'dlq'; id: string; label: string } | null>(null);
  const [replayReason, setReplayReason] = useState('Manual operator replay after dependency recovery');
  const [replayBusy, setReplayBusy] = useState(false);

  const [refresh, setRefresh] = useState(0);
  const [pages, setPages] = useState<Record<string, number>>({});
  const [pagination, setPagination] = useState<PageResponse<unknown> | null>(null);
  const [loading, setLoading] = useState(true);
  const tabPath = location.pathname.replace(/\/$/, '');
  const isDetailRoute = tabPath.startsWith('/events/sagas/');
  const page = pages[tabPath] ?? 0;
  const loadAll = () => setRefresh((value) => value + 1);
  const setPage = (value: number) => setPages((current) => ({ ...current, [tabPath]: value }));

  useEffect(() => {
    if (isDetailRoute) return;
    const controller = new AbortController();
    void fetchEventSummary(controller.signal).then((response) => setSummary(response)).catch(() => {
      if (!controller.signal.aborted) setSummary(null);
    });
    return () => controller.abort();
  }, [isDetailRoute, refresh]);

  useEffect(() => {
    if (isDetailRoute) return;
    const controller = new AbortController();
    const { signal } = controller;
    const query = { page, size: 20 };
    setLoading(true);
    setPagination(null);
    const update = <T,>(data: PageResponse<T>, save: (rows: T[]) => void) => {
      if (!signal.aborted) {
        save(data.content);
        setPagination(data);
      }
    };
    async function loadTab() {
      if (tabPath === '/events/outbox') {
        update(await fetchOutboxEvents(query, signal), setOutbox);
      } else if (tabPath === '/events/dlq') {
        update(await fetchDlqEvents(query, signal), setDlq);
      } else if (tabPath === '/events/notifications') {
        const [items, metrics] = await Promise.all([
          fetchNotifications(query, signal),
          fetchNotificationSummary(signal).catch(() => null),
        ]);
        update(items, setNotifications);
        if (!signal.aborted) setNotifSummary(metrics);
      } else {
        update(await fetchSagas({ ...query, status: statusFilter || undefined }, signal), setSagas);
      }
    }
    void loadTab().catch((error: unknown) => {
      if (!signal.aborted) setBanner({ tone: 'err', text: error instanceof Error ? error.message : 'Unable to load records.' });
    }).finally(() => {
      if (!signal.aborted) setLoading(false);
    });
    return () => controller.abort();
  }, [isDetailRoute, page, refresh, statusFilter, tabPath]);

  const handleConfirmReplay = async () => {
    if (!replayTarget) return;
    const reason = validRecoveryReason(replayReason);
    if (!reason) {
      setBanner({ tone: 'err', text: 'Audit reason must be at least 5 characters for event replay.' });
      return;
    }
    setReplayBusy(true);
    try {
      const resp = replayTarget.kind === 'outbox'
        ? await replayOutboxEvent(replayTarget.id, reason)
        : await replayDlqEvent(replayTarget.id, reason);
      setBanner({ tone: 'ok', text: `${resp.message} (Event ${resp.eventId})` });
      setReplayTarget(null);
      loadAll();
    } catch (e) {
      setBanner({ tone: 'err', text: e instanceof Error ? e.message : 'Replay rejected' });
      setReplayTarget(null);
    } finally {
      setReplayBusy(false);
    }
  };

  const handleMarkRead = async (id: string) => {
    try {
      await markNotificationRead(id);
      loadAll();
    } catch (e) {
      setBanner({ tone: 'err', text: e instanceof Error ? e.message : 'Failed to mark notification read' });
    }
  };

  const tabs = [
    { label: 'Saga Executions', path: '/events' },
    { label: 'Outbox & Retries', path: '/events/outbox' },
    { label: 'Dead Letter Queue', path: '/events/dlq' },
    { label: 'Notifications', path: '/events/notifications' },
  ];


  return (
    <div className="space-y-6">
      <PageHeader title="Event monitor" description="Track Saga executions, event delivery, and notifications."
        breadcrumbs={[{ label: 'Overview', to: '/' }, { label: 'Event monitor' }]}
        actions={<button type="button" className="secondary-button" onClick={loadAll}>Refresh</button>} />

      {banner && (
        <div
          className={`rounded-lg border px-4 py-2.5 text-sm ${
            banner.tone === 'ok'
              ? 'border-emerald-200 bg-emerald-50 text-emerald-800'
              : 'border-rose-200 bg-rose-50 text-rose-800'
          }`}
        >
          {banner.text}
        </div>
      )}

      {summary && !isDetailRoute && <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-5">
        <div className="rounded-xl border border-slate-200 bg-white p-4">
          <div className="text-xs text-slate-500">Total Sagas</div>
          <div className="mt-1 text-2xl font-bold text-slate-900">{summary?.totalSagas ?? 0}</div>
        </div>
        <div className="rounded-xl border border-slate-200 bg-white p-4">
          <div className="text-xs text-slate-500">Active / Compensating</div>
          <div className="mt-1 text-2xl font-bold text-blue-600">
            {(summary?.activeSagas ?? 0) + (summary?.compensatingSagas ?? 0)}
          </div>
        </div>
        <div className="rounded-xl border border-slate-200 bg-white p-4">
          <div className="text-xs text-slate-500">Completed / Compensated</div>
          <div className="mt-1 text-2xl font-bold text-emerald-600">
            {(summary?.completedSagas ?? 0) + (summary?.compensatedSagas ?? 0)}
          </div>
        </div>
        <div className="rounded-xl border border-slate-200 bg-white p-4">
          <div className="text-xs text-slate-500">Pending Outbox</div>
          <div className="mt-1 text-2xl font-bold text-amber-600">{summary?.pendingOutboxEvents ?? 0}</div>
        </div>
        <div className="rounded-xl border border-slate-200 bg-white p-4">
          <div className="text-xs text-slate-500">Failed / DLQ Events</div>
          <div className="mt-1 text-2xl font-bold text-rose-600">
            {(summary?.failedOutboxEvents ?? 0) + (summary?.deadLetteredInboxEvents ?? 0)}
          </div>
        </div>
      </div>}

      {!isDetailRoute && (
        <div className="flex flex-wrap gap-2 border-b border-slate-200 pb-2">
          {tabs.map((tab) => {
            const active = tabPath === tab.path;
            return (
              <button
                key={tab.path}
                type="button"
                onClick={() => navigate(tab.path)} aria-current={active ? 'page' : undefined}
                className={`rounded-lg px-3.5 py-1.5 text-sm font-medium transition ${
                  active ? 'bg-slate-900 text-white' : 'text-slate-600 hover:bg-slate-100'
                }`}
              >
                {tab.label}
              </button>
            );
          })}
        </div>
      )}

      {loading && !isDetailRoute ? <LoadingState rows={3} /> : <Routes>
        <Route
          path="/"
          element={
            <div className="rounded-xl border border-slate-200 bg-white">
              <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-100 px-5 py-3.5">
                <h2 className="text-sm font-semibold text-slate-900">Persistent Saga Instances</h2>
                <select
                  aria-label="Filter Saga Status"
                  value={statusFilter}
                  onChange={(e) => { setStatusFilter(e.target.value); setPage(0); }}
                  className="rounded-lg border border-slate-200 bg-white px-2.5 py-1.5 text-xs text-slate-700"
                >
                  <option value="">All Statuses</option>
                  <option value="IN_PROGRESS">IN PROGRESS</option>
                  <option value="COMPLETED">COMPLETED</option>
                  <option value="COMPENSATING">COMPENSATING</option>
                  <option value="COMPENSATED">COMPENSATED</option>
                  <option value="FAILED">FAILED</option>
                </select>
              </div>
              <div className="overflow-x-auto">
                <table className="min-w-full divide-y divide-slate-200 text-left text-xs">
                  <thead className="bg-slate-50 text-slate-500">
                    <tr>
                      <th className="px-4 py-2.5 font-medium">Order</th>
                      <th className="px-4 py-2.5 font-medium">Saga Type</th>
                      <th className="px-4 py-2.5 font-medium">State / Step</th>
                      <th className="px-4 py-2.5 font-medium">Status</th>
                      <th className="px-4 py-2.5 font-medium">Started</th>
                      <th className="px-4 py-2.5 font-medium">Inspect</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100">
                    {sagas.length === 0 ? (
                      <tr><td colSpan={6} className="px-4 py-8 text-center text-slate-500">No Saga executions recorded yet.</td></tr>
                    ) : sagas.map((s) => (
                      <tr key={s.id} className="hover:bg-slate-50">
                        <td className="px-4 py-3 font-medium text-slate-900">{s.orderNumber}</td>
                        <td className="px-4 py-3 text-slate-600">{s.sagaType}</td>
                        <td className="px-4 py-3 text-slate-700">{s.currentState}</td>
                        <td className="px-4 py-3"><Badge value={s.status} /></td>
                        <td className="px-4 py-3 text-slate-500">{new Date(s.startedAt).toLocaleString()}</td>
                        <td className="px-4 py-3">
                          <Link to={`/events/sagas/${s.id}`} className="font-medium text-blue-600 hover:underline">
                            Timeline &rarr;
                          </Link>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </div>
          }
        />

        <Route path="/sagas/:sagaId" element={<SagaDetailView />} />

        <Route
          path="/outbox"
          element={
            <div className="rounded-xl border border-slate-200 bg-white overflow-x-auto">
              <table className="min-w-full divide-y divide-slate-200 text-left text-xs">
                <thead className="bg-slate-50 text-slate-500">
                  <tr>
                    <th className="px-4 py-2.5 font-medium">Event Type</th>
                    <th className="px-4 py-2.5 font-medium">Routing Key</th>
                    <th className="px-4 py-2.5 font-medium">Status</th>
                    <th className="px-4 py-2.5 font-medium">Attempts</th>
                    <th className="px-4 py-2.5 font-medium">Last Error</th>
                    <th className="px-4 py-2.5 font-medium">Action</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {outbox.length === 0 ? (
                    <tr><td colSpan={6} className="px-4 py-8 text-center text-slate-500">No outbox events recorded yet.</td></tr>
                  ) : outbox.map((o) => (
                    <tr key={o.id} className="hover:bg-slate-50">
                      <td className="px-4 py-3 font-medium text-slate-900">{o.eventType}</td>
                      <td className="px-4 py-3 text-slate-600">{o.routingKey}</td>
                      <td className="px-4 py-3"><Badge value={o.status} /></td>
                      <td className="px-4 py-3 text-slate-600">{o.attemptCount}/{o.maxAttempts}</td>
                      <td className="px-4 py-3 text-rose-600 max-w-xs truncate">{o.lastError ?? '—'}</td>
                      <td className="px-4 py-3">
                        {allowReplay && o.status !== 'PUBLISHED' ? (
                          <button
                            type="button"
                            onClick={() => setReplayTarget({ kind: 'outbox', id: o.id, label: o.eventType })}
                            className="rounded border border-slate-300 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-100"
                          >
                            Replay
                          </button>
                        ) : (
                          <span className="text-slate-400">—</span>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          }
        />

        <Route
          path="/dlq"
          element={
            <div className="rounded-xl border border-slate-200 bg-white overflow-x-auto">
              <table className="min-w-full divide-y divide-slate-200 text-left text-xs">
                <thead className="bg-slate-50 text-slate-500">
                  <tr>
                    <th className="px-4 py-2.5 font-medium">Event Type</th>
                    <th className="px-4 py-2.5 font-medium">Consumer</th>
                    <th className="px-4 py-2.5 font-medium">Status</th>
                    <th className="px-4 py-2.5 font-medium">Attempts</th>
                    <th className="px-4 py-2.5 font-medium">Failure Reason</th>
                    <th className="px-4 py-2.5 font-medium">Replay</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {dlq.length === 0 ? (
                    <tr><td colSpan={6} className="px-4 py-8 text-center text-slate-500">No dead-lettered or failed inbox events.</td></tr>
                  ) : dlq.map((d) => (
                    <tr key={d.id} className="hover:bg-slate-50">
                      <td className="px-4 py-3 font-medium text-slate-900">{d.eventType}</td>
                      <td className="px-4 py-3 text-slate-600">{d.consumerName}</td>
                      <td className="px-4 py-3"><Badge value={d.status} /></td>
                      <td className="px-4 py-3 text-slate-600">{d.attemptCount}/{d.maxAttempts}</td>
                      <td className="px-4 py-3 text-rose-600 max-w-xs truncate">{d.lastError ?? '—'}</td>
                      <td className="px-4 py-3">
                        {allowReplay && d.status !== 'PROCESSED' ? (
                          <button
                            type="button"
                            onClick={() => setReplayTarget({ kind: 'dlq', id: d.id, label: d.eventType })}
                            className="rounded border border-slate-300 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-100"
                          >
                            Safe Replay
                          </button>
                        ) : (
                          <span className="text-slate-400">—</span>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          }
        />

        <Route
          path="/notifications"
          element={
            <div className="rounded-xl border border-slate-200 bg-white overflow-x-auto">
              <table className="min-w-full divide-y divide-slate-200 text-left text-xs">
                <thead className="bg-slate-50 text-slate-500">
                  <tr>
                    <th className="px-4 py-2.5 font-medium">Notification #</th>
                    <th className="px-4 py-2.5 font-medium">Order</th>
                    <th className="px-4 py-2.5 font-medium">Type</th>
                    <th className="px-4 py-2.5 font-medium">Subject &amp; Message</th>
                    <th className="px-4 py-2.5 font-medium">Status</th>
                    <th className="px-4 py-2.5 font-medium">Read State</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {notifications.length === 0 ? (
                    <tr><td colSpan={6} className="px-4 py-8 text-center text-slate-500">No notifications delivered yet.</td></tr>
                  ) : notifications.map((n) => (
                    <tr key={n.id} className="hover:bg-slate-50">
                      <td className="px-4 py-3 font-medium text-slate-900">{n.notificationNumber}</td>
                      <td className="px-4 py-3 text-slate-700">{n.orderNumber}</td>
                      <td className="px-4 py-3"><Badge value={n.notificationType} /></td>
                      <td className="px-4 py-3">
                        <div className="font-medium text-slate-900">{n.subject}</div>
                        <div className="text-slate-500">{n.messageBody}</div>
                      </td>
                      <td className="px-4 py-3"><Badge value={n.status} /></td>
                      <td className="px-4 py-3">
                        {n.readAt ? (
                          <span className="text-slate-400">Read</span>
                        ) : (
                          <button
                            type="button"
                            onClick={() => void handleMarkRead(n.id)}
                            className="rounded border border-blue-200 bg-blue-50 px-2.5 py-1 text-xs font-medium text-blue-700 hover:bg-blue-100"
                          >
                            Mark Read
                          </button>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          }
        />
      </Routes>}

      {!isDetailRoute && tabPath === '/events/notifications' && notifSummary && !loading &&
        <p className="muted text-sm">{notifSummary.unreadCount} unread · {notifSummary.totalNotifications} total notifications</p>}
      {!isDetailRoute && !loading && pagination && <PaginationControls {...pagination} onPageChange={setPage} />}

      <Modal open={replayTarget !== null} title="Replay event" dismissible={!replayBusy} onClose={() => setReplayTarget(null)}>
        <form className="grid gap-4 p-5" onSubmit={(event) => { event.preventDefault(); void handleConfirmReplay(); }}>
          <p className="muted text-sm">{replayTarget?.label}</p>
          <label className="grid gap-1 text-sm font-medium">Audit reason
            <input className="surface-input" data-initial-focus required minLength={5} maxLength={500}
              value={replayReason} onChange={(event) => setReplayReason(event.target.value)} />
          </label>
          <div className="flex justify-end gap-2">
            <button type="button" className="secondary-button" disabled={replayBusy} onClick={() => setReplayTarget(null)}>Cancel</button>
            <button type="submit" className="primary-button" disabled={replayBusy || !validRecoveryReason(replayReason)}>
              {replayBusy ? 'Replaying…' : 'Confirm replay'}
            </button>
          </div>
        </form>
      </Modal>
    </div>
  );
}
