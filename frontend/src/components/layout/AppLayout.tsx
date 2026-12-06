import { useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { Activity, Bell, Boxes, ChevronDown, CircleAlert, CreditCard, FileText, GitCompareArrows, KeyRound,
  LayoutDashboard, LogOut, Menu, MonitorCheck, PackageCheck, Search, Settings, ShieldCheck, Warehouse } from 'lucide-react';
import { Link, NavLink, useLocation } from 'react-router-dom';
import { NAV_ITEMS } from '../../config/navigation';
import { hasAllowedRole, MODULE_ALLOWED_ROLES } from '../../config/rbac';
import { useAuth } from '../../context/AuthContext';
import { ApiClientError } from '../../services/platformApi';
import { ConfirmDialog } from '../inventory/ConfirmDialog';
import { Modal } from '../ui/Modal';
import { ThemeControl } from '../ui/ThemeControl';
import { CommandPalette } from './CommandPalette';
import { NotificationCenter } from './NotificationCenter';

const icons = {
  overview: LayoutDashboard, orders: PackageCheck, inventory: Boxes, warehouses: Warehouse,
  payments: CreditCard, transactions: GitCompareArrows, events: Activity, incidents: CircleAlert,
  'audit-logs': FileText, 'users-roles': ShieldCheck, monitoring: MonitorCheck, settings: Settings,
};

export function AppLayout({ children }: { children: ReactNode }) {
  const { user, logout, logoutAll, changePassword } = useAuth();
  const { pathname } = useLocation();
  const profile = useRef<HTMLDetailsElement>(null);
  const [drawer, setDrawer] = useState(false);
  const [search, setSearch] = useState(false);
  const [notifications, setNotifications] = useState(false);
  const [password, setPassword] = useState(false);
  const [signOutAll, setSignOutAll] = useState(false);
  const [sessionError, setSessionError] = useState('');
  const [offline, setOffline] = useState(!navigator.onLine);
  const [passwordError, setPasswordError] = useState('');
  const [busy, setBusy] = useState(false);
  const roles = user?.roles;
  const allowed = NAV_ITEMS.filter(({ id }) => hasAllowedRole(roles, MODULE_ALLOWED_ROLES[id]));
  const active = allowed.find(({ path }) => path === pathname || (path !== '/' && pathname.startsWith(`${path}/`)));

  useEffect(() => {
    const update = () => setOffline(!navigator.onLine);
    const keyboard = (event: KeyboardEvent) => {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k' && !document.querySelector('dialog[open]')) {
        event.preventDefault();
        setSearch(true);
      }
    };
    window.addEventListener('online', update);
    window.addEventListener('offline', update);
    window.addEventListener('keydown', keyboard);
    return () => {
      window.removeEventListener('online', update);
      window.removeEventListener('offline', update);
      window.removeEventListener('keydown', keyboard);
    };
  }, []);

  useEffect(() => {
    document.title = `${pathname === '/unauthorized' ? 'Access restricted' : active?.label ?? 'Workspace'} | OrderFlow Enterprise`;
  }, [active?.label, pathname]);

  async function updatePassword(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const fields = new FormData(event.currentTarget);
    setPasswordError('');
    setBusy(true);
    try {
      await changePassword(String(fields.get('current')), String(fields.get('next')));
      setPassword(false);
    } catch (error) {
      setPasswordError(error instanceof ApiClientError ? error.message : 'Unable to update password.');
    } finally {
      setBusy(false);
    }
  }

  async function endSession(all = false) {
    if (profile.current) profile.current.open = false;
    setSessionError('');
    setBusy(true);
    try {
      await (all ? logoutAll() : logout());
    } catch {
      setSessionError('Could not sign out. Try again.');
    } finally {
      setBusy(false);
      setSignOutAll(false);
    }
  }

  function renderNavigation(mobile: boolean) {
    return (
      <nav className="workspace-nav" aria-label={mobile ? 'Mobile navigation' : 'Primary navigation'}>
        {(['Operations', 'Platform & Governance'] as const).map((section) => {
          const items = allowed.filter((item) => item.section === section);
          if (items.length === 0) return null;
          return <div className="nav-group" key={section}>
            <p>{section === 'Platform & Governance' ? 'Platform' : section}</p>
            {items.map((item) => {
              const Icon = icons[item.id as keyof typeof icons] ?? LayoutDashboard;
              return (
                <NavLink key={item.id} to={item.path} end={item.path === '/'} onClick={() => setDrawer(false)}>
                  <Icon size={17} strokeWidth={1.7} aria-hidden="true" />
                  {item.label}
                </NavLink>
              );
            })}
          </div>;
        })}
      </nav>
    );
  }

  return (
    <div className="workspace-shell">
      <a className="skip-link" href="#workspace-content">Skip to main content</a>
      <aside className="workspace-sidebar">
        <Link className="workspace-brand" to="/">
          <span className="brand-mark"><Boxes size={21} strokeWidth={1.7} aria-hidden="true" /></span>
          <span><strong>OrderFlow</strong><small>Enterprise</small></span>
        </Link>
        {renderNavigation(false)}
      </aside>
      <div className="workspace-body">
        <header className="workspace-topbar">
          <div className="flex min-w-0 items-center gap-2">
            <button className="shell-icon nav-toggle" type="button" aria-label="Open navigation" onClick={() => setDrawer(true)}>
              <Menu size={20} aria-hidden="true" />
            </button>
            <span className="truncate text-sm font-semibold">{active?.label ?? 'Workspace'}</span>
          </div>
          <div className="shell-actions">
            <button className="shell-search" type="button" aria-label="Search OrderFlow" onClick={() => setSearch(true)}>
              <Search size={17} aria-hidden="true" /><span>Search</span><kbd>Ctrl K</kbd>
            </button>
            {hasAllowedRole(roles, MODULE_ALLOWED_ROLES.events) && (
              <button className="shell-icon" type="button" aria-label="Open notification center" title="Notifications" onClick={() => setNotifications(true)}>
                <Bell size={18} aria-hidden="true" />
              </button>
            )}
            <ThemeControl compact />
            {user && (
              <details className="shell-profile" ref={profile} onKeyDown={(event) => {
                if (event.key === 'Escape' && profile.current) {
                  profile.current.open = false;
                  profile.current.querySelector('summary')?.focus();
                }
              }}>
                <summary aria-label="User profile menu">
                  <span className="profile-avatar" aria-hidden="true">{user.fullName.trim().slice(0, 1).toUpperCase()}</span>
                  <span className="profile-name">{user.fullName}</span><ChevronDown size={14} aria-hidden="true" />
                </summary>
                <div className="profile-panel">
                  <p className="font-semibold break-words">{user.fullName}</p>
                  <p className="muted text-xs break-words">{user.email}</p>
                  <p className="muted mt-2 text-xs">{user.roles.map((role) => role.replaceAll('_', ' ').toLowerCase()).join(' · ')}</p>
                  <button type="button" onClick={() => { if (profile.current) profile.current.open = false; setPasswordError(''); setPassword(true); }}>
                    <KeyRound size={16} aria-hidden="true" />Change password
                  </button>
                  <button type="button" onClick={() => { if (profile.current) profile.current.open = false; setSignOutAll(true); }}>
                    <LogOut size={16} aria-hidden="true" />Sign out all sessions
                  </button>
                  <button type="button" onClick={() => void endSession()}><LogOut size={16} aria-hidden="true" />Sign out</button>
                </div>
              </details>
            )}
          </div>
        </header>
        {offline && <div className="offline-banner" role="status">You’re offline. Previously loaded records may be out of date.</div>}
        {sessionError && <div className="offline-banner" role="alert">{sessionError}</div>}
        <main id="workspace-content" className="workspace-main" tabIndex={-1}>{children}</main>
      </div>
      <Modal open={drawer} title="Navigation" onClose={() => setDrawer(false)} variant="drawer">
        {renderNavigation(true)}
      </Modal>
      {search && <CommandPalette open onClose={() => setSearch(false)} roles={roles ?? []} />}
      {notifications && hasAllowedRole(roles, MODULE_ALLOWED_ROLES.events) &&
        <NotificationCenter open onClose={() => setNotifications(false)} />}
      <Modal open={password} title="Change password" dismissible={!busy} onClose={() => setPassword(false)}>
        <form className="grid gap-4 p-5" onSubmit={(event) => void updatePassword(event)}>
          <p className="muted text-sm">Changing your password revokes your active sessions.</p>
          {passwordError && <p className="text-rose-700" role="alert">{passwordError}</p>}
          <label className="grid gap-1 text-sm font-medium">Current password
            <input name="current" className="surface-input" type="password" autoComplete="current-password" required />
          </label>
          <label className="grid gap-1 text-sm font-medium">New password
            <input name="next" className="surface-input" type="password" autoComplete="new-password" required minLength={12} aria-describedby="password-hint" />
          </label>
          <p className="muted text-xs" id="password-hint">Use at least 12 characters, with mixed case, a digit and a symbol.</p>
          <button className="primary-button justify-self-end" type="submit" disabled={busy}>{busy ? 'Updating…' : 'Update password'}</button>
        </form>
      </Modal>
      <ConfirmDialog open={signOutAll} title="Sign out all sessions?"
        description="You will need to sign in again on every device." confirmLabel="Sign out all sessions" busy={busy}
        onCancel={() => setSignOutAll(false)} onConfirm={() => void endSession(true)} />
    </div>
  );
}
