import { useCallback, useEffect, useState } from 'react';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { ProtectedRoute } from './components/auth/ProtectedRoute';
import { AppLayout } from './components/layout/AppLayout';
import { NAV_ITEMS } from './config/navigation';
import { MODULE_ALLOWED_ROLES } from './config/rbac';
import { AuthProvider, useAuth } from './context/AuthContext';
import { AuditLogsPage } from './pages/AuditLogsPage';
import { DomainModulePage } from './pages/DomainModulePage';
import { EventsWorkspacePage } from './pages/events/EventsWorkspacePage';
import { InventoryWorkspacePage } from './pages/inventory/InventoryWorkspacePage';
import { LoginPage } from './pages/LoginPage';
import { OrdersWorkspacePage } from './pages/orders/OrdersWorkspacePage';
import { OverviewPage } from './pages/OverviewPage';
import { PaymentsWorkspacePage } from './pages/payments/PaymentsWorkspacePage';
import { SettingsPage } from './pages/SettingsPage';
import { TransactionsPage } from './pages/TransactionsPage';
import { UnauthorizedPage } from './pages/UnauthorizedPage';
import { UsersRolesPage } from './pages/UsersRolesPage';
import { WarehousesPage } from './pages/WarehousesPage';
import {
  ApiClientError,
  fetchGatewaySystemInfo,
  fetchPlatformHealth,
} from './services/platformApi';
import type { PlatformHealthSnapshot, ServiceHealthState, ServiceSystemInfo } from './types/platform';

function AuthenticatedDashboardRoutes() {
  const { isAuthenticated } = useAuth();
  const [healthSnapshot, setHealthSnapshot] = useState<PlatformHealthSnapshot | null>(null);
  const [gatewayInfo, setGatewayInfo] = useState<ServiceSystemInfo | null>(null);
  const [correlationId, setCorrelationId] = useState<string | undefined>(undefined);
  const [loading, setLoading] = useState<boolean>(false);
  const [error, setError] = useState<string | null>(null);

  const loadPlatformTelemetry = useCallback(async (signal?: AbortSignal) => {
    if (!isAuthenticated) {
      return;
    }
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
  }, [isAuthenticated]);

  useEffect(() => {
    if (!isAuthenticated) {
      setHealthSnapshot(null);
      setGatewayInfo(null);
      setError(null);
      return;
    }
    const controller = new AbortController();
    void loadPlatformTelemetry(controller.signal);
    return () => controller.abort();
  }, [isAuthenticated, loadPlatformTelemetry]);

  const gatewayStatus: ServiceHealthState | 'UNKNOWN' = loading && !healthSnapshot && !error
    ? 'UNKNOWN'
    : healthSnapshot
      ? healthSnapshot.gatewayStatus
      : 'UNREACHABLE';

  const placeholderModules = NAV_ITEMS.filter(
    (item) =>
      item.id !== 'overview' &&
      item.id !== 'orders' &&
      item.id !== 'inventory' &&
      item.id !== 'warehouses' &&
      item.id !== 'payments' &&
      item.id !== 'transactions' &&
      item.id !== 'events' &&
      item.id !== 'settings' &&
      item.id !== 'users-roles' &&
      item.id !== 'audit-logs'
  );

  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route
        path="/*"
        element={
          <ProtectedRoute>
            <AppLayout gatewayStatus={gatewayStatus} lastCheckedAt={healthSnapshot?.checkedAt}>
              <Routes>
                <Route
                  path="/"
                  element={
                    <ProtectedRoute allowedRoles={MODULE_ALLOWED_ROLES.overview}>
                      <OverviewPage
                        snapshot={healthSnapshot}
                        correlationId={correlationId}
                        loading={loading}
                        error={error}
                        onRefresh={() => void loadPlatformTelemetry()}
                      />
                    </ProtectedRoute>
                  }
                />
                {placeholderModules.map((moduleConfig) => (
                  <Route
                    key={moduleConfig.id}
                    path={moduleConfig.path}
                    element={
                      <ProtectedRoute allowedRoles={MODULE_ALLOWED_ROLES[moduleConfig.id]}>
                        <DomainModulePage moduleConfig={moduleConfig} />
                      </ProtectedRoute>
                    }
                  />
                ))}
                <Route
                  path="/orders/*"
                  element={
                    <ProtectedRoute allowedRoles={MODULE_ALLOWED_ROLES.orders}>
                      <OrdersWorkspacePage />
                    </ProtectedRoute>
                  }
                />
                <Route
                  path="/inventory/*"
                  element={
                    <ProtectedRoute allowedRoles={MODULE_ALLOWED_ROLES.inventory}>
                      <InventoryWorkspacePage />
                    </ProtectedRoute>
                  }
                />
                <Route
                  path="/warehouses"
                  element={
                    <ProtectedRoute allowedRoles={MODULE_ALLOWED_ROLES.warehouses}>
                      <WarehousesPage />
                    </ProtectedRoute>
                  }
                />
                <Route
                  path="/payments/*"
                  element={
                    <ProtectedRoute allowedRoles={MODULE_ALLOWED_ROLES.payments}>
                      <PaymentsWorkspacePage />
                    </ProtectedRoute>
                  }
                />
                <Route
                  path="/transactions"
                  element={
                    <ProtectedRoute allowedRoles={MODULE_ALLOWED_ROLES.transactions}>
                      <TransactionsPage />
                    </ProtectedRoute>
                  }
                />
                <Route
                  path="/events/*"
                  element={
                    <ProtectedRoute allowedRoles={MODULE_ALLOWED_ROLES.events}>
                      <EventsWorkspacePage />
                    </ProtectedRoute>
                  }
                />
                <Route
                  path="/audit-logs"
                  element={
                    <ProtectedRoute allowedRoles={MODULE_ALLOWED_ROLES['audit-logs']}>
                      <AuditLogsPage />
                    </ProtectedRoute>
                  }
                />
                <Route
                  path="/users-roles"
                  element={
                    <ProtectedRoute allowedRoles={MODULE_ALLOWED_ROLES['users-roles']}>
                      <UsersRolesPage />
                    </ProtectedRoute>
                  }
                />
                <Route
                  path="/settings"
                  element={
                    <ProtectedRoute allowedRoles={MODULE_ALLOWED_ROLES.settings}>
                      <SettingsPage
                        gatewayInfo={gatewayInfo}
                        loading={loading}
                        error={error}
                        onRefresh={() => void loadPlatformTelemetry()}
                      />
                    </ProtectedRoute>
                  }
                />
                <Route path="/unauthorized" element={<UnauthorizedPage />} />
                <Route path="*" element={<Navigate to="/" replace />} />
              </Routes>
            </AppLayout>
          </ProtectedRoute>
        }
      />
    </Routes>
  );
}

export function App() {
  return (
    <BrowserRouter>
      <AuthProvider>
        <AuthenticatedDashboardRoutes />
      </AuthProvider>
    </BrowserRouter>
  );
}

export default App;
