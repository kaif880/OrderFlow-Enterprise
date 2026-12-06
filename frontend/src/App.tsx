import { lazy, Suspense, type ComponentType } from 'react';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { ProtectedRoute } from './components/auth/ProtectedRoute';
import { AppLayout } from './components/layout/AppLayout';
import { LoadingState } from './components/ui/LoadingState';
import { MODULE_ALLOWED_ROLES } from './config/rbac';
import { AuthProvider } from './context/AuthContext';
import { LoginPage } from './pages/LoginPage';
import { UnauthorizedPage } from './pages/UnauthorizedPage';

const workspaces: { path: string; module: string; Page: ComponentType }[] = [
  { path: '/', module: 'overview', Page: lazy(() => import('./pages/OverviewPage').then((m) => ({ default: m.OverviewPage }))) },
  { path: '/orders/*', module: 'orders', Page: lazy(() => import('./pages/orders/OrdersWorkspacePage').then((m) => ({ default: m.OrdersWorkspacePage }))) },
  { path: '/inventory/*', module: 'inventory', Page: lazy(() => import('./pages/inventory/InventoryWorkspacePage').then((m) => ({ default: m.InventoryWorkspacePage }))) },
  { path: '/warehouses', module: 'warehouses', Page: lazy(() => import('./pages/WarehousesPage').then((m) => ({ default: m.WarehousesPage }))) },
  { path: '/payments/*', module: 'payments', Page: lazy(() => import('./pages/payments/PaymentsWorkspacePage').then((m) => ({ default: m.PaymentsWorkspacePage }))) },
  { path: '/transactions', module: 'transactions', Page: lazy(() => import('./pages/TransactionsPage').then((m) => ({ default: m.TransactionsPage }))) },
  { path: '/events/*', module: 'events', Page: lazy(() => import('./pages/events/EventsWorkspacePage').then((m) => ({ default: m.EventsWorkspacePage }))) },
  { path: '/incidents/*', module: 'incidents', Page: lazy(() => import('./pages/incidents/IncidentsWorkspacePage').then((m) => ({ default: m.IncidentsWorkspacePage }))) },
  { path: '/audit-logs', module: 'audit-logs', Page: lazy(() => import('./pages/AuditLogsPage').then((m) => ({ default: m.AuditLogsPage }))) },
  { path: '/users-roles', module: 'users-roles', Page: lazy(() => import('./pages/UsersRolesPage').then((m) => ({ default: m.UsersRolesPage }))) },
  { path: '/monitoring', module: 'monitoring', Page: lazy(() => import('./pages/MonitoringPage').then((m) => ({ default: m.MonitoringPage }))) },
  { path: '/settings', module: 'settings', Page: lazy(() => import('./pages/SettingsPage').then((m) => ({ default: m.SettingsPage }))) },
];

export function App() {
  return (
    <BrowserRouter>
      <AuthProvider>
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/*" element={
            <ProtectedRoute>
              <AppLayout>
                <Suspense fallback={<LoadingState title="Loading workspace…" rows={3} />}>
                  <Routes>
                    {workspaces.map(({ path, module, Page }) => (
                      <Route key={path} path={path} element={
                        <ProtectedRoute allowedRoles={MODULE_ALLOWED_ROLES[module]}><Page /></ProtectedRoute>
                      } />
                    ))}
                    <Route path="/unauthorized" element={<UnauthorizedPage />} />
                    <Route path="*" element={<Navigate to="/" replace />} />
                  </Routes>
                </Suspense>
              </AppLayout>
            </ProtectedRoute>
          } />
        </Routes>
      </AuthProvider>
    </BrowserRouter>
  );
}
