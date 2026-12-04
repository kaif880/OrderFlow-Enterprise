import { apiRequest } from './platformApi';
import type { PageResponse } from '../types/inventory';
import type {
  EventMonitorSummary,
  InboxEventItem,
  NotificationItem,
  NotificationSummary,
  OutboxEventItem,
  ReplayActionResponse,
  SagaDetailResponse,
  SagaSummaryItem,
} from '../types/events';

function requireData<T>(res: { data?: T }, label: string): T {
  if (res.data === undefined) {
    throw new Error(`Missing response payload for ${label}`);
  }
  return res.data;
}

export async function fetchEventSummary(signal?: AbortSignal): Promise<EventMonitorSummary> {
  const res = await apiRequest<EventMonitorSummary>('/api/v1/events/summary', { signal });
  return requireData(res, 'event summary');
}

export async function fetchSagas(params?: { status?: string; page?: number; size?: number }, signal?: AbortSignal): Promise<PageResponse<SagaSummaryItem>> {
  const sp = new URLSearchParams();
  if (params?.status) sp.set('status', params.status);
  sp.set('page', String(params?.page ?? 0));
  sp.set('size', String(params?.size ?? 20));
  const res = await apiRequest<PageResponse<SagaSummaryItem>>(`/api/v1/events/sagas?${sp.toString()}`, { signal });
  return requireData(res, 'sagas');
}

export async function fetchSagaDetail(sagaId: string, signal?: AbortSignal): Promise<SagaDetailResponse> {
  const res = await apiRequest<SagaDetailResponse>(`/api/v1/events/sagas/${sagaId}`, { signal });
  return requireData(res, 'saga detail');
}

export async function fetchOutboxEvents(params?: {
  status?: string;
  pendingOrFailedOnly?: boolean;
  page?: number;
  size?: number;
}, signal?: AbortSignal): Promise<PageResponse<OutboxEventItem>> {
  const sp = new URLSearchParams();
  if (params?.status) sp.set('status', params.status);
  if (params?.pendingOrFailedOnly !== undefined) sp.set('pendingOrFailedOnly', String(params.pendingOrFailedOnly));
  sp.set('page', String(params?.page ?? 0));
  sp.set('size', String(params?.size ?? 20));
  const res = await apiRequest<PageResponse<OutboxEventItem>>(`/api/v1/events/outbox?${sp.toString()}`, { signal });
  return requireData(res, 'outbox events');
}

export async function fetchDlqEvents(params?: { page?: number; size?: number }, signal?: AbortSignal): Promise<PageResponse<InboxEventItem>> {
  const sp = new URLSearchParams();
  sp.set('page', String(params?.page ?? 0));
  sp.set('size', String(params?.size ?? 20));
  const res = await apiRequest<PageResponse<InboxEventItem>>(`/api/v1/events/dlq?${sp.toString()}`, { signal });
  return requireData(res, 'dlq events');
}

export async function replayOutboxEvent(outboxId: string, reason: string): Promise<ReplayActionResponse> {
  const res = await apiRequest<ReplayActionResponse>(`/api/v1/events/outbox/${outboxId}/replay`, {
    method: 'POST',
    body: { reason },
  });
  return requireData(res, 'replay outbox');
}

export async function replayDlqEvent(inboxId: string, reason: string): Promise<ReplayActionResponse> {
  const res = await apiRequest<ReplayActionResponse>(`/api/v1/events/dlq/${inboxId}/replay`, {
    method: 'POST',
    body: { reason },
  });
  return requireData(res, 'replay dlq');
}

export async function fetchNotificationSummary(signal?: AbortSignal): Promise<NotificationSummary> {
  const res = await apiRequest<NotificationSummary>('/api/v1/notifications/summary', { signal });
  return requireData(res, 'notification summary');
}

export async function fetchNotifications(params?: { type?: string; page?: number; size?: number }, signal?: AbortSignal): Promise<PageResponse<NotificationItem>> {
  const sp = new URLSearchParams();
  if (params?.type) sp.set('type', params.type);
  sp.set('page', String(params?.page ?? 0));
  sp.set('size', String(params?.size ?? 20));
  const res = await apiRequest<PageResponse<NotificationItem>>(`/api/v1/notifications?${sp.toString()}`, { signal });
  return requireData(res, 'notifications');
}

export async function markNotificationRead(notificationId: string): Promise<NotificationItem> {
  const res = await apiRequest<NotificationItem>(`/api/v1/notifications/${notificationId}/read`, {
    method: 'POST',
  });
  return requireData(res, 'mark notification read');
}
