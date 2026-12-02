import type {
  CreateUserPayload,
  RoleItem,
  RoleName,
  SecurityAuditEventItem,
  TokenSessionResponse,
  UserProfile,
} from '../types/auth';
import type { ApiResponse } from '../types/platform';
import { apiRequest } from './platformApi';

export async function loginRequest(email: string, password: string): Promise<ApiResponse<TokenSessionResponse>> {
  return apiRequest<TokenSessionResponse>('/api/v1/auth/login', {
    method: 'POST',
    body: { email, password },
    authenticated: false,
    retryOnUnauthorized: false,
  });
}

export async function refreshSessionRequest(): Promise<ApiResponse<TokenSessionResponse>> {
  return apiRequest<TokenSessionResponse>('/api/v1/auth/refresh', {
    method: 'POST',
    authenticated: false,
    includeCsrf: true,
    retryOnUnauthorized: false,
  });
}

export async function logoutRequest(): Promise<ApiResponse<void>> {
  return apiRequest<void>('/api/v1/auth/logout', {
    method: 'POST',
    authenticated: true,
    includeCsrf: true,
    retryOnUnauthorized: false,
  });
}

export async function logoutAllRequest(): Promise<ApiResponse<void>> {
  return apiRequest<void>('/api/v1/auth/logout-all', {
    method: 'POST',
    authenticated: true,
    retryOnUnauthorized: false,
  });
}

export async function fetchCurrentUser(): Promise<ApiResponse<UserProfile>> {
  return apiRequest<UserProfile>('/api/v1/auth/me', {
    method: 'GET',
    authenticated: true,
  });
}

export async function changePasswordRequest(
  currentPassword: string,
  newPassword: string
): Promise<ApiResponse<void>> {
  return apiRequest<void>('/api/v1/auth/change-password', {
    method: 'POST',
    body: { currentPassword, newPassword },
    authenticated: true,
  });
}

export async function fetchAdminUsers(): Promise<ApiResponse<UserProfile[]>> {
  return apiRequest<UserProfile[]>('/api/v1/auth/admin/users', { method: 'GET' });
}

export async function fetchAdminRoles(): Promise<ApiResponse<RoleItem[]>> {
  return apiRequest<RoleItem[]>('/api/v1/auth/admin/roles', { method: 'GET' });
}

export async function createAdminUser(payload: CreateUserPayload): Promise<ApiResponse<UserProfile>> {
  return apiRequest<UserProfile>('/api/v1/auth/admin/users', {
    method: 'POST',
    body: payload,
  });
}

export async function activateAdminUser(userId: string): Promise<ApiResponse<UserProfile>> {
  return apiRequest<UserProfile>(`/api/v1/auth/admin/users/${userId}/activate`, {
    method: 'PATCH',
  });
}

export async function deactivateAdminUser(userId: string): Promise<ApiResponse<UserProfile>> {
  return apiRequest<UserProfile>(`/api/v1/auth/admin/users/${userId}/deactivate`, {
    method: 'PATCH',
  });
}

export async function updateAdminUserRoles(
  userId: string,
  roles: RoleName[]
): Promise<ApiResponse<UserProfile>> {
  return apiRequest<UserProfile>(`/api/v1/auth/admin/users/${userId}/roles`, {
    method: 'PUT',
    body: { roles },
  });
}

export async function fetchSecurityAuditEvents(
  limit = 50
): Promise<ApiResponse<SecurityAuditEventItem[]>> {
  return apiRequest<SecurityAuditEventItem[]>(`/api/v1/auth/admin/audit-events?limit=${limit}`, {
    method: 'GET',
  });
}
