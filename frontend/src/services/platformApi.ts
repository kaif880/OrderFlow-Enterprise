import type {
  ApiResponse,
  PlatformHealthSnapshot,
  PlatformResilienceSnapshot,
  ServiceSystemInfo,
} from '../types/platform';

export class ApiClientError extends Error {
  public readonly status?: number;
  public readonly code?: string;

  constructor(message: string, status?: number, code?: string) {
    super(message);
    this.name = 'ApiClientError';
    this.status = status;
    this.code = code;
  }
}

interface AuthSessionBridge {
  getAccessToken: () => string | null;
  refreshAccessToken: () => Promise<string | null>;
  onSessionExpired: () => void;
}

let sessionBridge: AuthSessionBridge | null = null;

export function registerAuthSessionBridge(bridge: AuthSessionBridge | null): void {
  sessionBridge = bridge;
}

export function getApiBaseUrl(): string {
  const configured = import.meta.env.VITE_API_BASE_URL?.trim();
  if (configured) {
    return configured.replace(/\/+$/, '');
  }
  return '';
}

export function readBrowserCookie(name: string): string | null {
  if (typeof document === 'undefined') {
    return null;
  }
  const encodedName = `${encodeURIComponent(name)}=`;
  const parts = document.cookie.split(';');
  for (const part of parts) {
    const trimmed = part.trim();
    if (trimmed.startsWith(encodedName)) {
      return decodeURIComponent(trimmed.substring(encodedName.length));
    }
  }
  return null;
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  body?: unknown;
  signal?: AbortSignal;
  authenticated?: boolean;
  includeCsrf?: boolean;
  retryOnUnauthorized?: boolean;
}

export async function apiRequest<T>(path: string, options: RequestOptions = {}): Promise<ApiResponse<T>> {
  const {
    method = 'GET',
    body,
    signal,
    authenticated = true,
    includeCsrf = false,
    retryOnUnauthorized = true,
  } = options;

  const baseUrl = getApiBaseUrl();
  const targetUrl = `${baseUrl}${path}`;

  const execute = async (overrideToken?: string | null): Promise<Response> => {
    const headers: Record<string, string> = {
      Accept: 'application/json',
    };
    if (body !== undefined) {
      headers['Content-Type'] = 'application/json';
    }
    if (authenticated) {
      const token = overrideToken ?? sessionBridge?.getAccessToken();
      if (token) {
        headers.Authorization = `Bearer ${token}`;
      }
    }
    if (includeCsrf) {
      const csrfToken = readBrowserCookie('XSRF-TOKEN');
      if (csrfToken) {
        headers['X-XSRF-TOKEN'] = csrfToken;
      }
    }

    try {
      return await fetch(targetUrl, {
        method,
        headers,
        body: body !== undefined ? JSON.stringify(body) : undefined,
        credentials: 'include',
        signal,
      });
    } catch (err) {
      if (err instanceof DOMException && err.name === 'AbortError') {
        throw err;
      }
      const reason = err instanceof Error ? err.message : 'Network request failed';
      throw new ApiClientError(`Unable to reach API Gateway at ${targetUrl || '/api'} (${reason})`);
    }
  };

  let response = await execute();

  if (response.status === 401 && authenticated && retryOnUnauthorized && sessionBridge) {
    const refreshedToken = await sessionBridge.refreshAccessToken();
    if (refreshedToken) {
      response = await execute(refreshedToken);
    } else {
      sessionBridge.onSessionExpired();
    }
  }

  let payload: ApiResponse<T> | null = null;
  try {
    payload = (await response.json()) as ApiResponse<T>;
  } catch {
    throw new ApiClientError(
      `API Gateway returned non-JSON response (HTTP ${response.status})`,
      response.status
    );
  }

  if (!response.ok || !payload.success) {
    throw new ApiClientError(
      payload.error?.message || `Request failed with HTTP ${response.status}`,
      response.status,
      payload.error?.code
    );
  }

  return payload;
}

export async function fetchPlatformHealth(signal?: AbortSignal): Promise<ApiResponse<PlatformHealthSnapshot>> {
  return apiRequest<PlatformHealthSnapshot>('/api/v1/platform/services-health', { signal });
}

export async function fetchPlatformResilience(signal?: AbortSignal): Promise<ApiResponse<PlatformResilienceSnapshot>> {
  return apiRequest<PlatformResilienceSnapshot>('/api/v1/platform/resilience', { signal });
}

export async function fetchGatewaySystemInfo(signal?: AbortSignal): Promise<ApiResponse<ServiceSystemInfo>> {
  return apiRequest<ServiceSystemInfo>('/api/v1/system/info', { signal });
}
