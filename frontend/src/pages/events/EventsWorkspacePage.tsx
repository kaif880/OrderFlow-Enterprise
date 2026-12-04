import { useCallback, useEffect, useState } from 'react';
import { Link, Route, Routes, useLocation, useNavigate, useParams } from 'react-router-dom';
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
        <div className="mt-3 space-y-2">
          {history.map((h) => (
            <div key={h.id} className="flex flex-wrap items-start justify-between gap-2 border-b border-slate-100 pb-2 text-xs last:border-b-0">
              <div>
                <span className="font-semibold text-slate-800">{h.fromState ? `${h.fromState} -> ` : ''}{h.toState}</span>
                {h.eventType && <span className="ml-2 rounded bg-slate-100 px-1.5 py-0.5 text-[11px] text-slate-600">{h.eventType}</span>}
                {h.reason && <p className="mt-0.5 text-slate-600">{h.reason}</p>}
              </div>
              <div className="text-right text-[11px] text-slate-400">
                <div>{new Date(h.occurredAt).toLocaleString()}</div>
                {h.actorEmail && <div>{h.actorEmail}</div>}
              </div>
            </div>
          ))}
        </div>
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

  const loadAll = useCallback(async () => {
    try {
      const [evSum, nfSum, sagaPage, outboxPage, dlqPage, notifPage] = await Promise.all([
        fetchEventSummary(),
        fetchNotificationSummary(),
        fetchSagas({ status: statusFilter || undefined, size: 30 }),
        fetchOutboxEvents({ size: 30 }),
        fetchDlqEvents({ size: 30 }),
        fetchNotifications({ size: 30 }),
      ]);
      setSummary(evSum);
      setNotifSummary(nfSum);
      setSagas(sagaPage.content);
      setOutbox(outboxPage.content);
      setDlq(dlqPage.content);
      setNotifications(notifPage.content);
    } catch (e) {
      setBanner({ tone: 'err', text: e instanceof Error ? e.message : 'Failed to load Event Monitor telemetry' });
    }
  }, [statusFilter]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const handleConfirmReplay = async () => {
    if (!replayTarget) return;
    if (replayReason.trim().length < 5) {
      setBanner({ tone: 'err', text: 'Audit reason must be at least 5 characters for event replay.' });
      return;
    }
    setReplayBusy(true);
    try {
      const resp = replayTarget.kind === 'outbox'
        ? await replayOutboxEvent(replayTarget.id, replayReason.trim())
        : await replayDlqEvent(replayTarget.id, replayReason.trim());
      setBanner({ tone: 'ok', text: `${resp.message} (Event ${resp.eventId})` });
      setReplayTarget(null);
      await loadAll();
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
      await loadAll();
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

  const isDetailRoute = location.pathname.startsWith('/events/sagas/');

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <div className="flex items-center gap-2">
            <h1 className="text-xl font-bold text-slate-900">Event Monitor &amp; Distributed Sagas</h1>
            <span className="rounded-full bg-blue-50 px-2.5 py-0.5 text-xs font-medium text-blue-700">Phase 6 Live</span>
          </div>
          <p className="mt-1 text-sm text-slate-600">
            Persistent Saga orchestration, transactional outbox/inbox delivery, dead-letter recovery, and notifications.
          </p>
        </div>
        <button
          type="button"
          onClick={() => void loadAll()}
          className="rounded-lg border border-slate-200 bg-white px-3.5 py-2 text-xs font-medium text-slate-700 hover:bg-slate-50"
        >
          Refresh Telemetry
        </button>
      </div>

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

      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-6">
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
        <div className="rounded-xl border border-slate-200 bg-white p-4">
          <div className="text-xs text-slate-500">Notifications (Unread)</div>
          <div className="mt-1 text-2xl font-bold text-slate-900">
            {notifSummary?.totalNotifications ?? 0}{' '}
            <span className="text-sm font-medium text-slate-500">({notifSummary?.unreadCount ?? 0})</span>
          </div>
        </div>
      </div>

      {!isDetailRoute && (
        <div className="flex flex-wrap gap-2 border-b border-slate-200 pb-2">
          {tabs.map((tab) => {
            const active = location.pathname === tab.path;
            return (
              <button
                key={tab.path}
                type="button"
                onClick={() => navigate(tab.path)}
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

      <Routes>
        <Route
          path="/"
          element={
            <div className="rounded-xl border border-slate-200 bg-white">
              <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-100 px-5 py-3.5">
                <h2 className="text-sm font-semibold text-slate-900">Persistent Saga Instances</h2>
                <select
                  aria-label="Filter Saga Status"
                  value={statusFilter}
                  onChange={(e) => setStatusFilter(e.target.value)}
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
      </Routes>

      {replayTarget && (
        <div className="fixed inset-0 z-40 flex items-center justify-center bg-slate-900/40 px-4">
          <div className="w-full max-w-md rounded-xl border border-slate-200 bg-white p-5 shadow-xl">
            <h3 className="text-sm font-semibold text-slate-900">Audit Reason for Event Replay ({replayTarget.label})</h3>
            <input
              type="text"
              value={replayReason}
              onChange={(e) => setReplayReason(e.target.value)}
              placeholder="Enter operator audit reason..."
              className="mt-3 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm text-slate-800"
            />
            <div className="mt-4 flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setReplayTarget(null)}
                className="rounded-lg border border-slate-200 px-3 py-1.5 text-xs font-medium text-slate-700"
              >
                Cancel
              </button>
              <button
                type="button"
                onClick={() => void handleConfirmReplay()}
                disabled={replayBusy}
                className="rounded-lg bg-slate-900 px-3 py-1.5 text-xs font-medium text-white hover:bg-slate-800 disabled:opacity-50"
              >
                {replayBusy ? 'Replaying...' : 'Confirm Replay'}
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
