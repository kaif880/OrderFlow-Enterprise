import { useState, type ReactNode } from 'react';
import {
  Activity,
  AlertOctagon,
  Boxes,
  CreditCard,
  FileText,
  GitCompareArrows,
  LayoutDashboard,
  Menu,
  PackageCheck,
  Settings,
  ShieldCheck,
  Warehouse,
  X,
  type LucideIcon,
} from 'lucide-react';
import { NavLink } from 'react-router-dom';
import { NAV_ITEMS } from '../../config/navigation';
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
  const [mobileNavOpen, setMobileNavOpen] = useState(false);

  const operationsNav = NAV_ITEMS.filter((item) => item.section === 'Operations');
  const governanceNav = NAV_ITEMS.filter((item) => item.section === 'Platform & Governance');

  const renderNavSection = (title: string, items: typeof NAV_ITEMS) => (
    <div className="space-y-1">
      <p className="px-3 pb-1 text-[11px] font-semibold uppercase tracking-wider text-slate-400">
        {title}
      </p>
      {items.map((item) => {
        const Icon = NAV_ICONS[item.id] ?? LayoutDashboard;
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
            {item.plannedPhase !== 'Phase 1 (Active)' && (
              <span className="ml-2 shrink-0 whitespace-nowrap rounded bg-navy-950 px-1.5 py-0.5 font-mono text-[10px] text-slate-400">
                {formatCompactPhase(item.plannedPhase)}
              </span>
            )}
          </NavLink>
        );
      })}
    </div>
  );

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
          <span className="font-mono text-slate-200">Phase 1</span>
        </div>
        <div className="mt-1.5 flex items-center justify-between">
          <span>Gateway Port</span>
          <span className="font-mono text-slate-200">:8080</span>
        </div>
      </div>
    </div>
  );

  return (
    <div className="min-h-screen bg-slate-50 lg:flex">
      {/* Desktop persistent sidebar */}
      <aside className="hidden lg:fixed lg:inset-y-0 lg:z-30 lg:flex lg:w-64 lg:flex-col lg:border-r lg:border-navy-800">
        {sidebarContent}
      </aside>

      {/* Mobile slide-over sidebar */}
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

      {/* Main content area */}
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
                Phase 1 Foundation
              </span>
            </div>
          </div>

          <div className="flex items-center gap-3">
            {lastCheckedAt && (
              <span className="hidden font-mono text-xs text-slate-500 md:inline">
                Last probe: {new Date(lastCheckedAt).toLocaleTimeString()}
              </span>
            )}
            <div className="flex items-center gap-1.5 text-xs text-slate-600">
              <span className="hidden sm:inline">Gateway:</span>
              <StatusBadge
                status={gatewayStatus}
                label={gatewayStatus === 'UNKNOWN' ? 'Checking...' : gatewayStatus}
              />
            </div>
          </div>
        </header>

        <main className="mx-auto w-full max-w-7xl flex-1 px-4 py-6 sm:px-6 lg:px-8">
          {children}
        </main>
      </div>
    </div>
  );
}
