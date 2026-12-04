import { apiRequest } from './platformApi';
import type { PageResponse } from '../types/inventory';
import type {
  IncidentActionItem,
  IncidentDetailResponse,
  IncidentItem,
  IncidentRecoverResponse,
  IncidentRecoveryActionType,
  IncidentSummary,
} from '../types/incidents';

function requireData<T>(res: { data?: T }, label: string): T {
  if (res.data === undefined) {
    throw new Error(`Missing response payload for ${label}`);
  }
  return res.data;
}

export async function fetchIncidentSummary(signal?: AbortSignal): Promise<IncidentSummary> {
  const res = await apiRequest<IncidentSummary>('/api/v1/incidents/summary', { signal });
  return requireData(res, 'incident summary');
}

export async function fetchIncidents(params?: {
  status?: string;
  severity?: string;
  category?: string;
  affectedService?: string;
  page?: number;
  size?: number;
}, signal?: AbortSignal): Promise<PageResponse<IncidentItem>> {
  const sp = new URLSearchParams();
  if (params?.status) sp.set('status', params.status);
  if (params?.severity) sp.set('severity', params.severity);
  if (params?.category) sp.set('category', params.category);
  if (params?.affectedService) sp.set('affectedService', params.affectedService);
  sp.set('page', String(params?.page ?? 0));
  sp.set('size', String(params?.size ?? 20));
  const res = await apiRequest<PageResponse<IncidentItem>>(`/api/v1/incidents?${sp.toString()}`, { signal });
  return requireData(res, 'incidents');
}

export async function fetchIncidentDetail(incidentId: string): Promise<IncidentDetailResponse> {
  const res = await apiRequest<IncidentDetailResponse>(`/api/v1/incidents/${incidentId}`);
  return requireData(res, 'incident detail');
}

export async function acknowledgeIncident(incidentId: string, notes?: string): Promise<IncidentItem> {
  const res = await apiRequest<IncidentItem>(`/api/v1/incidents/${incidentId}/acknowledge`, {
    method: 'POST',
    body: { notes },
  });
  return requireData(res, 'acknowledge incident');
}

export async function addIncidentNote(incidentId: string, note: string): Promise<IncidentActionItem> {
  const res = await apiRequest<IncidentActionItem>(`/api/v1/incidents/${incidentId}/notes`, {
    method: 'POST',
    body: { note },
  });
  return requireData(res, 'add incident note');
}

export async function recoverIncident(
  incidentId: string,
  actionType: IncidentRecoveryActionType,
  reason: string,
  targetId?: string
): Promise<IncidentRecoverResponse> {
  const res = await apiRequest<IncidentRecoverResponse>(`/api/v1/incidents/${incidentId}/recover`, {
    method: 'POST',
    body: { actionType, targetId, reason },
  });
  return requireData(res, 'recover incident');
}

export async function resolveIncident(incidentId: string, resolutionSummary: string): Promise<IncidentItem> {
  const res = await apiRequest<IncidentItem>(`/api/v1/incidents/${incidentId}/resolve`, {
    method: 'POST',
    body: { resolutionSummary },
  });
  return requireData(res, 'resolve incident');
}
