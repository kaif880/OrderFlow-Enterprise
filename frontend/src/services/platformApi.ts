import type { ApiResponse, PlatformHealthSnapshot, ServiceSystemInfo } from '../types/platform';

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

export function getApiBaseUrl(): string {
  const configured = import.meta.env.VITE_API_BASE_URL?.trim();
  if (configured) {
    return configured.replace(/\/+$/, '');
  }
  return '';
}

async function fetchApiEnvelope<T>(path: string, signal?: AbortSignal): Promise<ApiResponse<T>> {
  const baseUrl = getApiBaseUrl();
  const targetUrl = `${baseUrl}${path}`;

  let response: Response;
  try {
    response = await fetch(targetUrl, {
      method: 'GET',
      headers: {
        Accept: 'application/json',
      },
      signal,
    });
  } catch (err) {
    if (err instanceof DOMException && err.name === 'AbortError') {
      throw err;
    }
    const reason = err instanceof Error ? err.message : 'Network request failed';
    throw new ApiClientError(`Unable to reach API Gateway at ${targetUrl || '/api'} (${reason})`);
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

  if (!response.ok || !payload.success || !payload.data) {
    throw new ApiClientError(
      payload.error?.message || `Request failed with HTTP ${response.status}`,
      response.status,
      payload.error?.code
    );
  }

  return payload;
}

export async function fetchPlatformHealth(signal?: AbortSignal): Promise<ApiResponse<PlatformHealthSnapshot>> {
  return fetchApiEnvelope<PlatformHealthSnapshot>('/api/v1/platform/services-health', signal);
}

export async function fetchGatewaySystemInfo(signal?: AbortSignal): Promise<ApiResponse<ServiceSystemInfo>> {
  return fetchApiEnvelope<ServiceSystemInfo>('/api/v1/system/info', signal);
}
