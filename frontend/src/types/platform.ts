export interface ResponseMeta {
  timestamp: string;
  correlationId: string;
  service: string;
  version: string;
  path?: string;
}

export interface ApiErrorPayload {
  code: string;
  message: string;
  details?: string;
  fieldErrors?: Array<{
    field: string;
    message: string;
    rejectedValue?: unknown;
  }>;
}

export interface ApiResponse<T> {
  success: boolean;
  data?: T;
  error?: ApiErrorPayload;
  meta?: ResponseMeta;
}

export type ServiceHealthState = 'UP' | 'DOWN' | 'DEGRADED' | 'UNREACHABLE';

export interface MonitoringStatus {
  status: 'AVAILABLE' | 'UNREACHABLE' | 'DISABLED';
  dashboardUrl?: string;
  checkedAt: string;
}

export interface ServiceHealthSummary {
  serviceId: string;
  displayName: string;
  port: number;
  baseUrl: string;
  status: ServiceHealthState;
  httpStatus?: number;
  latencyMs?: number;
  activeProfiles: string[];
  infrastructureMode?: string;
  components: Record<string, string>;
  error?: string;
  checkedAt: string;
}

export interface PlatformHealthSnapshot {
  gatewayStatus: ServiceHealthState;
  totalServices: number;
  healthyServices: number;
  degradedServices: number;
  unreachableServices: number;
  averageLatencyMs?: number | null;
  services: ServiceHealthSummary[];
  phase: string;
  businessTelemetryAvailable: boolean;
  note: string;
  checkedAt: string;
}

export interface ServiceSystemInfo {
  serviceName: string;
  displayName: string;
  phase: string;
  status: string;
  version: string;
  port: number;
  javaVersion: string;
  activeProfiles: string[];
  infrastructureMode: string;
  capabilities: string[];
  timestamp: string;
}

export interface CircuitBreakerSnapshot {
  service: string;
  name: string;
  state: string;
  failureRate: number;
  slowCallRate: number;
  bufferedCalls: number;
  failedCalls: number;
  notPermittedCalls: number;
}

export interface BulkheadSnapshot {
  service: string;
  name: string;
  availableConcurrentCalls: number;
  maxAllowedConcurrentCalls: number;
}

export interface PlatformResilienceSnapshot {
  gatewayStatus: ServiceHealthState;
  checkedAt: string;
  services: ServiceHealthSummary[];
  circuitBreakers: CircuitBreakerSnapshot[];
  bulkheads: BulkheadSnapshot[];
}
