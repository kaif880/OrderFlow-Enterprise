import { Modal } from '../components/ui/Modal';
import { ConfirmDialog } from '../components/inventory/ConfirmDialog';
import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { Plus, RefreshCw, Shield, UserCheck, UserX } from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import {
  activateAdminUser,
  createAdminUser,
  deactivateAdminUser,
  fetchAdminRoles,
  fetchAdminUsers,
  updateAdminUserRoles,
} from '../services/authApi';
import { ApiClientError } from '../services/platformApi';
import type { RoleItem, RoleName, UserProfile } from '../types/auth';
import { Card } from '../components/ui/Card';
import { DataTable, type DataColumn } from '../components/ui/DataTable';
import { ErrorState } from '../components/ui/ErrorState';
import { LoadingState } from '../components/ui/LoadingState';
import { PageHeader } from '../components/ui/PageHeader';
import { StatusBadge } from '../components/ui/StatusBadge';

export function UsersRolesPage() {
  const { user: currentUser } = useAuth();
  const [users, setUsers] = useState<UserProfile[]>([]);
  const [roles, setRoles] = useState<RoleItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [deactivateTarget, setDeactivateTarget] = useState<UserProfile | null>(null);
  const [busyUserId, setBusyUserId] = useState<string | null>(null);

  const [showCreateModal, setShowCreateModal] = useState(false);
  const [newEmail, setNewEmail] = useState('');
  const [newFullName, setNewFullName] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [newRoles, setNewRoles] = useState<RoleName[]>(['VIEWER']);
  const [creating, setCreating] = useState(false);

  const [editingRolesFor, setEditingRolesFor] = useState<UserProfile | null>(null);
  const [editedRoles, setEditedRoles] = useState<RoleName[]>([]);
  const [savingRoles, setSavingRoles] = useState(false);

  const loadData = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [usersRes, rolesRes] = await Promise.all([fetchAdminUsers(), fetchAdminRoles()]);
      setUsers(usersRes.data ?? []);
      setRoles(rolesRes.data ?? []);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Failed to load users and roles.');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const toggleRoleInList = (list: RoleName[], role: RoleName): RoleName[] =>
    list.includes(role) ? list.filter((r) => r !== role) : [...list, role];

  const handleCreateUser = async (e: FormEvent) => {
    e.preventDefault();
    setActionError(null);
    if (newRoles.length === 0) {
      setActionError('Select at least one RBAC role.');
      return;
    }
    setCreating(true);
    try {
      await createAdminUser({
        email: newEmail.trim(),
        fullName: newFullName.trim(),
        password: newPassword,
        roles: newRoles,
      });
      setShowCreateModal(false);
      setNewEmail('');
      setNewFullName('');
      setNewPassword('');
      setNewRoles(['VIEWER']);
      await loadData();
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err.message : 'Failed to create user.');
    } finally {
      setCreating(false);
    }
  };

  const handleToggleActive = async (target: UserProfile) => {
    setActionError(null);
    setBusyUserId(target.id);
    try {
      if (target.active) {
        await deactivateAdminUser(target.id);
      } else {
        await activateAdminUser(target.id);
      }
      await loadData();
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err.message : 'Failed to update user status.');
    } finally {
      setBusyUserId(null);
    }
  };

  const handleSaveRoles = async (e: FormEvent) => {
    e.preventDefault();
    if (!editingRolesFor) return;
    if (editedRoles.length === 0) {
      setActionError('A user must retain at least one RBAC role.');
      return;
    }
    setActionError(null);
    setSavingRoles(true);
    try {
      await updateAdminUserRoles(editingRolesFor.id, editedRoles);
      setEditingRolesFor(null);
      await loadData();
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err.message : 'Failed to update roles.');
    } finally {
      setSavingRoles(false);
    }
  };

  const userColumns: DataColumn<UserProfile>[] = [
    {
      key: 'identity',
      header: 'User Identity',
      render: (row) => (
        <div>
          <p className="font-medium text-slate-900">
            {row.fullName}{' '}
            {row.id === currentUser?.id && (
              <span className="ml-1 rounded bg-blue-50 px-1.5 py-0.5 text-[10px] font-semibold text-blue-700">
                You
              </span>
            )}
          </p>
          <p className="font-mono text-xs text-slate-500">{row.email}</p>
        </div>
      ),
    },
    {
      key: 'status',
      header: 'Status',
      render: (row) => (
        <StatusBadge status={row.active ? 'UP' : 'DOWN'} label={row.active ? 'ACTIVE' : 'DISABLED'} />
      ),
    },
    {
      key: 'roles',
      header: 'Assigned Roles',
      render: (row) => (
        <div className="flex flex-wrap gap-1.5">
          {row.roles.map((r) => (
            <span
              key={r}
              className="rounded border border-slate-200 bg-slate-50 px-2 py-0.5 font-mono text-[11px] font-medium text-slate-700"
            >
              {r}
            </span>
          ))}
        </div>
      ),
    },
    {
      key: 'lastLogin',
      header: 'Last Login',
      render: (row) => (
        <span className="font-mono text-xs text-slate-500">
          {row.lastLoginAt ? new Date(row.lastLoginAt).toLocaleString() : 'Never'}
        </span>
      ),
    },
    {
      key: 'actions',
      header: 'Administration',
      align: 'right',
      render: (row) => (
        <div className="inline-flex items-center gap-2">
          <button
            type="button"
            onClick={() => {
              setActionError(null);
              setEditingRolesFor(row);
              setEditedRoles([...row.roles]);
            }}
            className="inline-flex items-center gap-1 rounded border border-slate-300 bg-white px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50"
          >
            <Shield className="h-3.5 w-3.5" />
            Roles
          </button>
          <button
            type="button"
            disabled={busyUserId === row.id || row.id === currentUser?.id}
            onClick={() => row.active ? setDeactivateTarget(row) : void handleToggleActive(row)}
            className={`inline-flex items-center gap-1 rounded border px-2.5 py-1 text-xs font-medium disabled:cursor-not-allowed disabled:opacity-50 ${
              row.active
                ? 'border-rose-300 bg-white text-rose-700 hover:bg-rose-50'
                : 'border-emerald-300 bg-white text-emerald-700 hover:bg-emerald-50'
            }`}
          >
            {row.active ? <UserX className="h-3.5 w-3.5" /> : <UserCheck className="h-3.5 w-3.5" />}
            {row.active ? 'Deactivate' : 'Activate'}
          </button>
        </div>
      ),
    },
  ];

  return (
    <div className="space-y-6">
      <PageHeader
        title="Users & Roles Administration"
        description="Provision operator accounts, enforce least-privilege RBAC roles, and revoke disabled sessions immediately."
        breadcrumbs={[
          { label: 'OrderFlow Enterprise', to: '/' },
          { label: 'Platform & Governance' },
          { label: 'Users & Roles' },
        ]}

        actions={
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => void loadData()}
              disabled={loading}
              className="inline-flex items-center gap-1.5 rounded-md border border-slate-300 bg-white px-3 py-2 text-xs font-medium text-slate-700 hover:bg-slate-50"
            >
              <RefreshCw className={`h-3.5 w-3.5 ${loading ? 'animate-spin' : ''}`} />
              Refresh
            </button>
            <button
              type="button"
              onClick={() => {
                setActionError(null);
                setShowCreateModal(true);
              }}
              className="inline-flex items-center gap-1.5 rounded-md bg-blue-600 px-3.5 py-2 text-xs font-medium text-white hover:bg-blue-700"
            >
              <Plus className="h-3.5 w-3.5" />
              Create User
            </button>
          </div>
        }
      />

      {actionError && <ErrorState title="User Administration Error" message={actionError} />}
      {error && <ErrorState title="Unable to Load Directory" message={error} onRetry={() => void loadData()} />}

      {loading && users.length === 0 ? (
        <LoadingState title="Loading identity directory" description="Querying Auth Service (:8081)..." />
      ) : (
        <Card
          title="Provisioned Identities"
          subtitle="Backed by PostgreSQL orderflow_auth and Redis session revocation"
        >
          <DataTable
            columns={userColumns}
            rows={users}
            getRowKey={(row) => row.id}
            emptyMessage="No users found."
          />
        </Card>
      )}

      {roles.length > 0 && (
        <Card title="Canonical RBAC Roles" subtitle="Authoritative role definitions enforced across Gateway and microservices">
          <div className="grid grid-cols-1 gap-3 md:grid-cols-2 lg:grid-cols-3">
            {roles.map((r) => (
              <div key={r.id} className="rounded-md border border-slate-200 bg-slate-50 p-3.5">
                <p className="font-mono text-xs font-semibold text-slate-900">{r.name}</p>
                <p className="mt-1 text-xs text-slate-600">{r.description}</p>
              </div>
            ))}
          </div>
        </Card>
      )}

      <Modal open={showCreateModal} title="Create user" dismissible={!creating} onClose={() => { setShowCreateModal(false); setNewPassword(''); }}>
        <div className="p-5">
          {actionError && <p role="alert" className="text-sm text-rose-700">{actionError}</p>}
            <p className="mt-1 text-xs text-slate-500">
              Minimum 12 characters with uppercase, lowercase, digit, and special character.
            </p>
            <form onSubmit={handleCreateUser} className="mt-4 space-y-3.5">
              <div>
                <label htmlFor="add-user-name" className="block text-xs font-medium text-slate-700">Full Name</label>
                <input
                  id="add-user-name" data-initial-focus type="text" autoComplete="name"
                  required
                  value={newFullName}
                  onChange={(e) => setNewFullName(e.target.value)}
                  className="mt-1 block w-full rounded-md border border-slate-300 px-3 py-2 text-sm focus:border-blue-600 focus:outline-none"
                />
              </div>
              <div>
                <label htmlFor="add-user-email" className="block text-xs font-medium text-slate-700">Email</label>
                <input
                  id="add-user-email" type="email" autoComplete="email"
                  required
                  value={newEmail}
                  onChange={(e) => setNewEmail(e.target.value)}
                  className="mt-1 block w-full rounded-md border border-slate-300 px-3 py-2 text-sm focus:border-blue-600 focus:outline-none"
                />
              </div>
              <div>
                <label htmlFor="add-user-password" className="block text-xs font-medium text-slate-700">Initial Password</label>
                <input
                  id="add-user-password" type="password" autoComplete="new-password"
                  required
                  minLength={12}
                  value={newPassword}
                  onChange={(e) => setNewPassword(e.target.value)}
                  className="mt-1 block w-full rounded-md border border-slate-300 px-3 py-2 text-sm focus:border-blue-600 focus:outline-none"
                />
              </div>
              <div>
                <p className="mb-1.5 text-xs font-medium text-slate-700">Assign Roles</p>
                <div className="space-y-1.5">
                  {roles.map((role) => (
                    <label key={role.id} className="flex items-center gap-2 text-xs text-slate-700">
                      <input
                        type="checkbox"
                        checked={newRoles.includes(role.name)}
                        onChange={() => setNewRoles((prev) => toggleRoleInList(prev, role.name))}
                        className="rounded border-slate-300 text-blue-600"
                      />
                      <span className="font-mono font-medium">{role.name}</span>
                    </label>
                  ))}
                </div>
              </div>
              <div className="flex justify-end gap-2 pt-2">
                <button
                  type="button"
                  disabled={creating} onClick={() => { setShowCreateModal(false); setNewPassword(''); }}
                  className="rounded-md border border-slate-300 bg-white px-3.5 py-2 text-xs font-medium text-slate-700 hover:bg-slate-50"
                >
                  Cancel
                </button>
                <button
                  type="submit"
                  disabled={creating}
                  className="rounded-md bg-blue-600 px-3.5 py-2 text-xs font-medium text-white hover:bg-blue-700 disabled:opacity-60"
                >
                  {creating ? 'Provisioning...' : 'Create User'}
                </button>
              </div>
            </form>
        </div>
      </Modal>
      <Modal open={editingRolesFor !== null} title="Edit user roles" dismissible={!savingRoles} onClose={() => setEditingRolesFor(null)}>
        <div className="p-5">
          {actionError && <p role="alert" className="text-sm text-rose-700">{actionError}</p>}
            <p className="mt-1 text-xs text-slate-500">
              Updating roles for <span className="font-mono">{editingRolesFor?.email}</span> immediately invalidates existing active sessions.
            </p>
            <form onSubmit={handleSaveRoles} className="mt-4 space-y-2">
              {roles.map((role) => (
                <label key={role.id} className="flex items-center gap-2 text-xs text-slate-700">
                  <input
                    type="checkbox"
                    checked={editedRoles.includes(role.name)}
                    onChange={() => setEditedRoles((prev) => toggleRoleInList(prev, role.name))}
                    className="rounded border-slate-300 text-blue-600"
                  />
                  <span className="font-mono font-medium">{role.name}</span>
                </label>
              ))}
              <div className="flex justify-end gap-2 pt-4">
                <button
                  type="button"
                  disabled={savingRoles} onClick={() => setEditingRolesFor(null)}
                  className="rounded-md border border-slate-300 bg-white px-3.5 py-2 text-xs font-medium text-slate-700 hover:bg-slate-50"
                >
                  Cancel
                </button>
                <button
                  type="submit"
                  disabled={savingRoles}
                  className="rounded-md bg-blue-600 px-3.5 py-2 text-xs font-medium text-white hover:bg-blue-700 disabled:opacity-60"
                >
                  {savingRoles ? 'Saving...' : 'Save Roles'}
                </button>
              </div>
            </form>
        </div>
      </Modal>
      <ConfirmDialog open={deactivateTarget !== null} title="Deactivate account?" tone="danger" confirmLabel="Deactivate account"
        description={`Deactivate access for ${deactivateTarget?.fullName ?? 'this user'} and revoke their existing sessions.`}
        busy={busyUserId !== null} onCancel={() => setDeactivateTarget(null)}
        onConfirm={() => { if (deactivateTarget) void handleToggleActive(deactivateTarget).finally(() => setDeactivateTarget(null)); }} />
    </div>
  );
}
