import { useState, type FormEvent, type ReactNode } from 'react';
import {
  Activity,
  AlertOctagon,
  Boxes,
  ChevronDown,
  CreditCard,
  FileText,
  GitCompareArrows,
  KeyRound,
  LayoutDashboard,
  LogOut,
  Menu,
  PackageCheck,
  Settings,
  ShieldCheck,
  UserCircle2,
  Warehouse,
  X,
  type LucideIcon,
} from 'lucide-react';
import { NavLink } from 'react-router-dom';
import { NAV_ITEMS } from '../../config/navigation';
import { MODULE_ALLOWED_ROLES, hasAllowedRole } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import { ApiClientError } from '../../services/platformApi';
import type { ServiceHealthState } from '../../types/platform';
import { StatusBadge } from '../ui/StatusBadge';

const NAV_ICONS: Record<string, LucideIcon> = {
  overview: LayoutDashboard,
  orders: PackageCheck,
  inventory: Boxes,
  warehouses: Warehouse,
  payments: CreditCard,
  transactions: GitCompareArrows,
  events: Activity,
  incidents: AlertOctagon,
  'audit-logs': FileText,
  'users-roles': ShieldCheck,
  settings: Settings,
};

interface AppLayoutProps {
  children: ReactNode;
  gatewayStatus: ServiceHealthState | 'UNKNOWN';
  lastCheckedAt?: string;
}

const formatCompactPhase = (phase: string): string => {
  const nums = phase.match(/\d+/g);
  if (!nums || nums.length === 0) return phase;
  if (nums.length === 1) return `P${nums[0]}`;
  return `P${nums.join('/')}`;
};

export function AppLayout({ children, gatewayStatus, lastCheckedAt }: AppLayoutProps) {
  const { user, logout, logoutAll, changePassword } = useAuth();
  const [mobileNavOpen, setMobileNavOpen] = useState(false);
  const [profileMenuOpen, setProfileMenuOpen] = useState(false);
  const [showChangePassword, setShowChangePassword] = useState(false);
  const [currentPassword, setCurrentPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [passwordError, setPasswordError] = useState<string | null>(null);
  const [changingPassword, setChangingPassword] = useState(false);

  const visibleNavItems = NAV_ITEMS.filter((item) =>
    hasAllowedRole(user?.roles, MODULE_ALLOWED_ROLES[item.id])
  );
  const operationsNav = visibleNavItems.filter((item) => item.section === 'Operations');
  const governanceNav = visibleNavItems.filter((item) => item.section === 'Platform & Governance');

  const handlePasswordSubmit = async (e: FormEvent) => {
    e.preventDefault();
    setPasswordError(null);
    setChangingPassword(true);
    try {
      await changePassword(currentPassword, newPassword);
      setShowChangePassword(false);
      setCurrentPassword('');
      setNewPassword('');
    } catch (err) {
      setPasswordError(err instanceof ApiClientError ? err.message : 'Unable to update password.');
    } finally {
      setChangingPassword(false);
    }
  };

  const renderNavSection = (title: string, items: typeof NAV_ITEMS) => {
    if (items.length === 0) return null;
    return (
      <div className="space-y-1">
        <p className="px-3 pb-1 text-[11px] font-semibold uppercase tracking-wider text-slate-400">
          {title}
        </p>
        {items.map((item) => {
          const Icon = NAV_ICONS[item.id] ?? LayoutDashboard;
          const isActivePhase = item.plannedPhase.includes('(Active)');
          return (
            <NavLink
              key={item.id}
              to={item.path}
              end={item.path === '/'}
              onClick={() => setMobileNavOpen(false)}
              className={({ isActive }) =>
                `group flex items-center justify-between rounded-md px-3 py-2 text-sm font-medium transition-colors ${
                  isActive
                    ? 'border-l-2 border-blue-500 bg-navy-800 text-white'
                    : 'border-l-2 border-transparent text-slate-300 hover:bg-navy-800/70 hover:text-white'
                }`
              }
            >
              <span className="flex items-center gap-2.5 truncate">
                <Icon className="h-4 w-4 shrink-0 text-slate-400 group-hover:text-blue-400" strokeWidth={1.75} />
                <span className="truncate">{item.label}</span>
              </span>
              {!isActivePhase && (
                <span className="ml-2 shrink-0 whitespace-nowrap rounded bg-navy-950 px-1.5 py-0.5 font-mono text-[10px] text-slate-400">
                  {formatCompactPhase(item.plannedPhase)}
                </span>
              )}
            </NavLink>
          );
        })}
      </div>
    );
  };

  const sidebarContent = (
    <div className="flex h-full flex-col bg-navy-900 text-slate-100">
      <div className="flex h-16 items-center justify-between border-b border-navy-800 px-4">
        <div className="flex items-center gap-2.5">
          <div className="flex h-8 w-8 items-center justify-center rounded-md bg-blue-600 text-xs font-bold tracking-wider text-white">
            OF
          </div>
          <div>
            <p className="text-sm font-semibold tracking-tight text-white">OrderFlow</p>
            <p className="text-[11px] text-slate-400">Enterprise Console</p>
          </div>
        </div>
        <button
          type="button"
          onClick={() => setMobileNavOpen(false)}
          className="rounded-md p-1 text-slate-400 hover:bg-navy-800 hover:text-white lg:hidden"
          aria-label="Close navigation"
        >
          <X className="h-5 w-5" />
        </button>
      </div>

      <nav className="flex-1 space-y-6 overflow-y-auto px-3 py-5" aria-label="Sidebar Navigation">
        {renderNavSection('Operations', operationsNav)}
        {renderNavSection('Platform & Governance', governanceNav)}
      </nav>

      <div className="border-t border-navy-800 px-4 py-3.5 text-xs text-slate-400">
        <div className="flex items-center justify-between">
          <span>Phase Scope</span>
          <span className="font-mono text-slate-200">Phase 2</span>
        </div>
        <div className="mt-1.5 flex items-center justify-between">
          <span>Active Roles</span>
          <span className="font-mono text-slate-200">{user?.roles.join(', ') ?? '—'}</span>
        </div>
      </div>
    </div>
  );

  return (
    <div className="min-h-screen bg-slate-50 lg:flex">
      <aside className="hidden lg:fixed lg:inset-y-0 lg:z-30 lg:flex lg:w-64 lg:flex-col lg:border-r lg:border-navy-800">
        {sidebarContent}
      </aside>

      {mobileNavOpen && (
        <div className="fixed inset-0 z-50 flex lg:hidden">
          <div
            className="fixed inset-0 bg-slate-900/60"
            onClick={() => setMobileNavOpen(false)}
            aria-hidden="true"
          />
          <aside className="relative z-10 flex w-72 max-w-xs flex-col border-r border-navy-800">
            {sidebarContent}
          </aside>
        </div>
      )}

      <div className="flex min-w-0 flex-1 flex-col lg:pl-64">
        <header className="sticky top-0 z-20 flex h-16 items-center justify-between border-b border-slate-200 bg-white px-4 sm:px-6 lg:px-8">
          <div className="flex items-center gap-3">
            <button
              type="button"
              onClick={() => setMobileNavOpen(true)}
              className="rounded-md border border-slate-200 p-1.5 text-slate-600 hover:bg-slate-100 lg:hidden"
              aria-label="Open navigation"
            >
              <Menu className="h-5 w-5" />
            </button>
            <div className="flex items-center gap-2.5">
              <span className="text-sm font-semibold text-slate-900">
                OrderFlow Distributed Order &amp; Inventory Platform
              </span>
              <span className="hidden rounded border border-blue-200 bg-blue-50 px-2 py-0.5 text-xs font-medium text-blue-700 sm:inline-block">
                Phase 2 Security
              </span>
            </div>
          </div>

          <div className="flex items-center gap-3">
            {lastCheckedAt && (
              <span className="hidden font-mono text-xs text-slate-500 xl:inline">
                Last probe: {new Date(lastCheckedAt).toLocaleTimeString()}
              </span>
            )}
            <div className="hidden items-center gap-1.5 text-xs text-slate-600 sm:flex">
              <span>Gateway:</span>
              <StatusBadge
                status={gatewayStatus}
                label={gatewayStatus === 'UNKNOWN' ? 'Checking...' : gatewayStatus}
              />
            </div>

            {user && (
              <div className="relative">
                <button
                  type="button"
                  onClick={() => setProfileMenuOpen((prev) => !prev)}
                  className="inline-flex items-center gap-2 rounded-md border border-slate-200 bg-slate-50 px-2.5 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-100"
                  aria-expanded={profileMenuOpen}
                  aria-label="User profile menu"
                >
                  <UserCircle2 className="h-4 w-4 text-blue-600" />
                  <span className="max-w-[140px] truncate">{user.fullName}</span>
                  <ChevronDown className="h-3.5 w-3.5 text-slate-400" />
                </button>

                {profileMenuOpen && (
                  <div className="absolute right-0 mt-2 w-64 rounded-md border border-slate-200 bg-white py-1.5 shadow-sm">
                    <div className="border-b border-slate-200 px-3.5 py-2.5">
                      <p className="truncate text-xs font-semibold text-slate-900">{user.fullName}</p>
                      <p className="truncate font-mono text-[11px] text-slate-500">{user.email}</p>
                      <div className="mt-1.5 flex flex-wrap gap-1">
                        {user.roles.map((r) => (
                          <span
                            key={r}
                            className="rounded bg-blue-50 px-1.5 py-0.5 font-mono text-[10px] font-medium text-blue-700"
                          >
                            {r}
                          </span>
                        ))}
                      </div>
                    </div>
                    <button
                      type="button"
                      onClick={() => {
                        setProfileMenuOpen(false);
                        setPasswordError(null);
                        setShowChangePassword(true);
                      }}
                      className="flex w-full items-center gap-2 px-3.5 py-2 text-left text-xs text-slate-700 hover:bg-slate-50"
                    >
                      <KeyRound className="h-3.5 w-3.5 text-slate-500" />
                      Change Password
                    </button>
                    <button
                      type="button"
                      onClick={() => {
                        setProfileMenuOpen(false);
                        void logoutAll();
                      }}
                      className="flex w-full items-center gap-2 px-3.5 py-2 text-left text-xs text-slate-700 hover:bg-slate-50"
                    >
                      <LogOut className="h-3.5 w-3.5 text-slate-500" />
                      Sign Out All Sessions
                    </button>
                    <button
                      type="button"
                      onClick={() => {
                        setProfileMenuOpen(false);
                        void logout();
                      }}
                      className="flex w-full items-center gap-2 border-t border-slate-100 px-3.5 py-2 text-left text-xs font-medium text-rose-700 hover:bg-rose-50"
                    >
                      <LogOut className="h-3.5 w-3.5" />
                      Sign Out
                    </button>
                  </div>
                )}
              </div>
            )}
          </div>
        </header>

        <main className="mx-auto w-full max-w-7xl flex-1 px-4 py-6 sm:px-6 lg:px-8">
          {children}
        </main>
      </div>

      {showChangePassword && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4">
          <div className="w-full max-w-md rounded-lg border border-slate-200 bg-white p-6">
            <h3 className="text-base font-semibold text-slate-900">Change Password</h3>
            <p className="mt-1 text-xs text-slate-500">
              Rotating your password revokes all active sessions across devices.
            </p>
            {passwordError && (
              <div className="mt-3 rounded-md border border-rose-200 bg-rose-50 p-2.5 text-xs text-rose-800">
                {passwordError}
              </div>
            )}
            <form onSubmit={handlePasswordSubmit} className="mt-4 space-y-3.5">
              <div>
                <label className="block text-xs font-medium text-slate-700">Current Password</label>
                <input
                  type="password"
                  required
                  value={currentPassword}
                  onChange={(e) => setCurrentPassword(e.target.value)}
                  className="mt-1 block w-full rounded-md border border-slate-300 px-3 py-2 text-sm focus:border-blue-600 focus:outline-none"
                />
              </div>
              <div>
                <label className="block text-xs font-medium text-slate-700">
                  New Password (min 12 chars, mixed case, digit &amp; symbol)
                </label>
                <input
                  type="password"
                  required
                  minLength={12}
                  value={newPassword}
                  onChange={(e) => setNewPassword(e.target.value)}
                  className="mt-1 block w-full rounded-md border border-slate-300 px-3 py-2 text-sm focus:border-blue-600 focus:outline-none"
                />
              </div>
              <div className="flex justify-end gap-2 pt-2">
                <button
                  type="button"
                  onClick={() => setShowChangePassword(false)}
                  className="rounded-md border border-slate-300 bg-white px-3.5 py-2 text-xs font-medium text-slate-700 hover:bg-slate-50"
                >
                  Cancel
                </button>
                <button
                  type="submit"
                  disabled={changingPassword}
                  className="rounded-md bg-blue-600 px-3.5 py-2 text-xs font-medium text-white hover:bg-blue-700 disabled:opacity-60"
                >
                  {changingPassword ? 'Updating...' : 'Update Password'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}
