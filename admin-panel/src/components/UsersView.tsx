import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { Edit3, Plus, RefreshCw, Search, Shield, UserCheck, UserX } from 'lucide-react';
import { apiClient, ApiError } from '../api/client';
import type { RoleName, UserSummary } from '../types';

interface Props {
  isSuperAdmin: boolean;
  isAdmin: boolean;
}

const ASSIGNABLE_ROLES: RoleName[] = ['SUPER_ADMIN', 'ADMIN', 'MANAGER', 'EMPLOYEE'];

function roleBadgeClass(role: RoleName): string {
  switch (role) {
    case 'SUPER_ADMIN':
      return 'badge badge-violet';
    case 'ADMIN':
      return 'badge badge-cyan';
    case 'MANAGER':
      return 'badge badge-amber';
    default:
      return 'badge badge-green';
  }
}

export const UsersView: React.FC<Props> = ({ isSuperAdmin, isAdmin }) => {
  const [users, setUsers] = useState<UserSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [search, setSearch] = useState('');
  const [roleFilter, setRoleFilter] = useState('');

  // Modal state (Add or Edit)
  const [modalMode, setModalMode] = useState<'create' | 'edit' | null>(null);
  const [editingUser, setEditingUser] = useState<UserSummary | null>(null);
  const [fullName, setFullName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [roles, setRoles] = useState<RoleName[]>(['EMPLOYEE']);
  const [employeeCode, setEmployeeCode] = useState('');
  const [department, setDepartment] = useState('');
  const [phoneExtension, setPhoneExtension] = useState('');
  const [managerId, setManagerId] = useState('');
  const [active, setActive] = useState(true);
  const [saving, setSaving] = useState(false);
  const [formError, setFormError] = useState<string | null>(null);

  const loadUsers = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await apiClient.listUsers();
      setUsers(data);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load users');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadUsers();
  }, [loadUsers]);

  const managerOptions = useMemo(() => {
    return users.filter(
      (u) =>
        u.employee_id &&
        (u.roles.includes('MANAGER') || u.roles.includes('ADMIN') || u.roles.includes('SUPER_ADMIN'))
    );
  }, [users]);

  const filteredUsers = useMemo(() => {
    const q = search.trim().toLowerCase();
    return users.filter((u) => {
      if (roleFilter && !u.roles.includes(roleFilter as RoleName)) return false;
      if (!q) return true;
      return (
        u.full_name.toLowerCase().includes(q) ||
        u.email.toLowerCase().includes(q) ||
        (u.employee_code || '').toLowerCase().includes(q) ||
        (u.department || '').toLowerCase().includes(q)
      );
    });
  }, [users, search, roleFilter]);

  const openCreateModal = () => {
    setModalMode('create');
    setEditingUser(null);
    setFullName('');
    setEmail('');
    setPassword('');
    setRoles(['EMPLOYEE']);
    setEmployeeCode('');
    setDepartment('');
    setPhoneExtension('');
    setManagerId('');
    setActive(true);
    setFormError(null);
  };

  const openEditModal = (u: UserSummary) => {
    setModalMode('edit');
    setEditingUser(u);
    setFullName(u.full_name);
    setEmail(u.email);
    setPassword('');
    setRoles(u.roles);
    setEmployeeCode(u.employee_code || '');
    setDepartment(u.department || '');
    setPhoneExtension(u.phone_extension || '');
    setManagerId(u.manager_id || '');
    setActive(u.active);
    setFormError(null);
  };

  const toggleRole = (role: RoleName) => {
    if (role === 'SUPER_ADMIN' && !isSuperAdmin) return;
    setRoles((prev) => {
      if (prev.includes(role)) {
        return prev.length === 1 ? prev : prev.filter((r) => r !== role);
      }
      return [...prev, role];
    });
  };

  const handleSave = async (e: React.FormEvent) => {
    e.preventDefault();
    setFormError(null);
    setSaving(true);
    try {
      if (modalMode === 'create') {
        await apiClient.createUser({
          full_name: fullName.trim(),
          email: email.trim(),
          password,
          roles,
          employee_code: employeeCode.trim() || undefined,
          department: department.trim() || undefined,
          phone_extension: phoneExtension.trim() || undefined,
          manager_id: managerId || undefined,
        });
      } else if (modalMode === 'edit' && editingUser) {
        await apiClient.updateUser(editingUser.id, {
          full_name: fullName.trim(),
          active,
          roles,
          employee_code: employeeCode.trim() || undefined,
          department: department.trim(),
          phone_extension: phoneExtension.trim(),
          manager_id: managerId,
        });
      }
      setModalMode(null);
      await loadUsers();
    } catch (err) {
      setFormError(err instanceof ApiError ? err.message : 'Failed to save user');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
      <div className="card-header" style={{ marginBottom: 0 }}>
        <div>
          <h2 className="card-title" style={{ fontSize: 18 }}>
            Users, Details & Role Permissions
          </h2>
          <div className="muted">
            {isAdmin
              ? 'Add users with employee details and assign SUPER_ADMIN, ADMIN, MANAGER, or EMPLOYEE permissions.'
              : 'Manager view: showing your profile and direct reports.'}
          </div>
        </div>
        <div style={{ display: 'flex', gap: 10 }}>
          <button className="btn" onClick={() => void loadUsers()} disabled={loading}>
            <RefreshCw size={14} />
            Refresh
          </button>
          {isAdmin && (
            <button className="btn btn-primary" onClick={openCreateModal}>
              <Plus size={15} />
              Add User
            </button>
          )}
        </div>
      </div>

      {/* Search & Role Filter */}
      <div className="card">
        <div className="filter-bar">
          <div className="field" style={{ gridColumn: 'span 2' }}>
            <label htmlFor="user-search">Search Name, Email, Employee Code, or Department</label>
            <div style={{ position: 'relative' }}>
              <input
                id="user-search"
                className="input"
                placeholder="Search users..."
                value={search}
                onChange={(e) => setSearch(e.target.value)}
              />
            </div>
          </div>
          <div className="field">
            <label htmlFor="user-role-filter">Role Permission</label>
            <select
              id="user-role-filter"
              className="select"
              value={roleFilter}
              onChange={(e) => setRoleFilter(e.target.value)}
            >
              <option value="">All Roles</option>
              <option value="SUPER_ADMIN">SUPER_ADMIN</option>
              <option value="ADMIN">ADMIN</option>
              <option value="MANAGER">MANAGER</option>
              <option value="EMPLOYEE">EMPLOYEE</option>
            </select>
          </div>
        </div>
      </div>

      {error && <div className="alert alert-error">{error}</div>}

      {/* Users Table */}
      <div className="card" style={{ padding: 0 }}>
        <div className="table-wrap">
          <table>
            <thead>
              <tr>
                <th>User</th>
                <th>Permissions (Roles)</th>
                <th>Employee Details</th>
                <th>Reports To (Manager)</th>
                <th>Status</th>
                {isAdmin && <th>Actions</th>}
              </tr>
            </thead>
            <tbody>
              {!loading && filteredUsers.length === 0 ? (
                <tr>
                  <td colSpan={isAdmin ? 6 : 5} style={{ textAlign: 'center', padding: 36 }} className="muted">
                    <Search size={16} style={{ verticalAlign: 'middle', marginRight: 6 }} />
                    No matching users found.
                  </td>
                </tr>
              ) : (
                filteredUsers.map((u) => {
                  const targetIsSuperAdmin = u.roles.includes('SUPER_ADMIN');
                  const canEdit = isAdmin && (!targetIsSuperAdmin || isSuperAdmin);
                  return (
                    <tr key={u.id}>
                      <td>
                        <div style={{ fontWeight: 600 }}>{u.full_name}</div>
                        <div className="muted">{u.email}</div>
                      </td>
                      <td>
                        <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
                          {u.roles.map((r) => (
                            <span key={r} className={roleBadgeClass(r)}>
                              <Shield size={11} />
                              {r}
                            </span>
                          ))}
                        </div>
                      </td>
                      <td>
                        <div className="mono">{u.employee_code || 'No employee code'}</div>
                        <div className="muted">
                          {u.department || 'No dept'}
                          {u.phone_extension ? ` · Ext ${u.phone_extension}` : ''}
                        </div>
                      </td>
                      <td>{u.manager_name || <span className="muted">—</span>}</td>
                      <td>
                        {u.active ? (
                          <span className="badge badge-green">
                            <UserCheck size={11} />
                            ACTIVE
                          </span>
                        ) : (
                          <span className="badge badge-rose">
                            <UserX size={11} />
                            DISABLED
                          </span>
                        )}
                      </td>
                      {isAdmin && (
                        <td>
                          <button
                            className="btn btn-sm"
                            disabled={!canEdit}
                            title={
                              canEdit
                                ? 'Edit user details and permissions'
                                : 'Only SUPER_ADMIN can edit a SUPER_ADMIN account'
                            }
                            onClick={() => openEditModal(u)}
                          >
                            <Edit3 size={13} />
                            Edit
                          </button>
                        </td>
                      )}
                    </tr>
                  );
                })
              )}
            </tbody>
          </table>
        </div>
      </div>

      {/* Create / Edit Modal */}
      {modalMode && (
        <div className="modal-backdrop">
          <form className="modal" onSubmit={handleSave}>
            <div className="card-header" style={{ marginBottom: 0 }}>
              <h3 className="card-title" style={{ fontSize: 17 }}>
                {modalMode === 'create' ? 'Add New User & Details' : `Edit User: ${editingUser?.email}`}
              </h3>
              <button type="button" className="btn btn-sm" onClick={() => setModalMode(null)}>
                Close
              </button>
            </div>

            {formError && <div className="alert alert-error">{formError}</div>}

            <div className="form-grid">
              <div className="field">
                <label htmlFor="u-fullname">Full Name *</label>
                <input
                  id="u-fullname"
                  className="input"
                  required
                  value={fullName}
                  onChange={(e) => setFullName(e.target.value)}
                />
              </div>

              <div className="field">
                <label htmlFor="u-email">Work Email *</label>
                <input
                  id="u-email"
                  type="email"
                  className="input"
                  required
                  disabled={modalMode === 'edit'}
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                />
              </div>

              {modalMode === 'create' && (
                <div className="field" style={{ gridColumn: 'span 2' }}>
                  <label htmlFor="u-password">Initial Password (min 8 chars) *</label>
                  <input
                    id="u-password"
                    type="password"
                    className="input"
                    minLength={8}
                    required
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                  />
                </div>
              )}

              <div className="field">
                <label htmlFor="u-emp-code">Employee Code</label>
                <input
                  id="u-emp-code"
                  className="input"
                  placeholder="EMP-1042"
                  value={employeeCode}
                  onChange={(e) => setEmployeeCode(e.target.value)}
                />
              </div>

              <div className="field">
                <label htmlFor="u-dept">Department</label>
                <input
                  id="u-dept"
                  className="input"
                  placeholder="Customer Support"
                  value={department}
                  onChange={(e) => setDepartment(e.target.value)}
                />
              </div>

              <div className="field">
                <label htmlFor="u-ext">Mobile / Extension</label>
                <input
                  id="u-ext"
                  className="input"
                  placeholder="+919876543210 or 204"
                  value={phoneExtension}
                  onChange={(e) => setPhoneExtension(e.target.value)}
                />
              </div>

              <div className="field">
                <label htmlFor="u-manager">Assigned Manager</label>
                <select
                  id="u-manager"
                  className="select"
                  value={managerId}
                  onChange={(e) => setManagerId(e.target.value)}
                >
                  <option value="">None</option>
                  {managerOptions
                    .filter((m) => m.id !== editingUser?.id)
                    .map((m) => (
                      <option key={m.employee_id!} value={m.employee_id!}>
                        {m.full_name} ({m.employee_code})
                      </option>
                    ))}
                </select>
              </div>
            </div>

            <div className="field">
              <label>Permissions / Roles</label>
              <div className="role-checks">
                {ASSIGNABLE_ROLES.map((r) => {
                  const disabled = r === 'SUPER_ADMIN' && !isSuperAdmin;
                  const selected = roles.includes(r);
                  return (
                    <button
                      type="button"
                      key={r}
                      disabled={disabled}
                      className={`role-chip ${selected ? 'selected' : ''}`}
                      onClick={() => toggleRole(r)}
                      title={disabled ? 'Only SUPER_ADMIN can assign SUPER_ADMIN' : undefined}
                    >
                      <input type="checkbox" readOnly checked={selected} />
                      {r}
                    </button>
                  );
                })}
              </div>
            </div>

            {modalMode === 'edit' && (
              <label style={{ display: 'flex', alignItems: 'center', gap: 8, fontSize: 13 }}>
                <input
                  type="checkbox"
                  checked={active}
                  onChange={(e) => setActive(e.target.checked)}
                />
                Account Active (uncheck to disable login)
              </label>
            )}

            <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 10 }}>
              <button type="button" className="btn" onClick={() => setModalMode(null)}>
                Cancel
              </button>
              <button type="submit" className="btn btn-primary" disabled={saving}>
                {saving ? 'Saving...' : modalMode === 'create' ? 'Create User' : 'Save Changes'}
              </button>
            </div>
          </form>
        </div>
      )}
    </div>
  );
};
