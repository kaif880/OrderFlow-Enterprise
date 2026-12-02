import { useCallback, useEffect, useState } from 'react';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { AppLayout } from './components/layout/AppLayout';
import { NAV_ITEMS } from './config/navigation';
import { DomainModulePage } from './pages/DomainModulePage';
import { OverviewPage } from './pages/OverviewPage';
import { SettingsPage } from './pages/SettingsPage';
import {
  ApiClientError,
  fetchGatewaySystemInfo,
  fetchPlatformHealth,
} from './services/platformApi';
import type { PlatformHealthSnapshot, ServiceHealthState, ServiceSystemInfo } from './types/platform';

export function App() {
  const [healthSnapshot, setHealthSnapshot] = useState<PlatformHealthSnapshot | null>(null);
  const [gatewayInfo, setGatewayInfo] = useState<ServiceSystemInfo | null>(null);
  const [correlationId, setCorrelationId] = useState<string | undefined>(undefined);
  const [loading, setLoading] = useState<boolean>(true);
  const [error, setError] = useState<string | null>(null);

  const loadPlatformTelemetry = useCallback(async (signal?: AbortSignal) => {
    setLoading(true);
    setError(null);
    try {
      const [healthRes, infoRes] = await Promise.all([
        fetchPlatformHealth(signal),
        fetchGatewaySystemInfo(signal),
      ]);
      setHealthSnapshot(healthRes.data ?? null);
      setGatewayInfo(infoRes.data ?? null);
      setCorrelationId(healthRes.meta?.correlationId);
    } catch (err) {
      if (err instanceof DOMException && err.name === 'AbortError') {
        return;
      }
      const message =
        err instanceof ApiClientError
          ? err.message
          : 'Failed to communicate with OrderFlow API Gateway.';
      setHealthSnapshot(null);
      setGatewayInfo(null);
      setError(message);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    void loadPlatformTelemetry(controller.signal);
    return () => controller.abort();
  }, [loadPlatformTelemetry]);

  const gatewayStatus: ServiceHealthState | 'UNKNOWN' = loading && !healthSnapshot && !error
    ? 'UNKNOWN'
    : healthSnapshot
      ? healthSnapshot.gatewayStatus
      : 'UNREACHABLE';

  const domainModules = NAV_ITEMS.filter(
    (item) => item.id !== 'overview' && item.id !== 'settings'
  );

  return (
    <BrowserRouter>
      <AppLayout
        gatewayStatus={gatewayStatus}
        lastCheckedAt={healthSnapshot?.checkedAt}
      >
        <Routes>
          <Route
            path="/"
            element={
              <OverviewPage
                snapshot={healthSnapshot}
                correlationId={correlationId}
                loading={loading}
                error={error}
                onRefresh={() => void loadPlatformTelemetry()}
              />
            }
          />
          {domainModules.map((moduleConfig) => (
            <Route
              key={moduleConfig.id}
              path={moduleConfig.path}
              element={<DomainModulePage moduleConfig={moduleConfig} />}
            />
          ))}
          <Route
            path="/settings"
            element={
              <SettingsPage
                gatewayInfo={gatewayInfo}
                loading={loading}
                error={error}
                onRefresh={() => void loadPlatformTelemetry()}
              />
            }
          />
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
      </AppLayout>
    </BrowserRouter>
  );
}

export default App;
