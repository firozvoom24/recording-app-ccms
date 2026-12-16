import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Check, Copy, KeyRound, RefreshCw, Smartphone, Trash2, UserCog } from 'lucide-react';
import { apiClient, ApiError } from '../api/client';
import type {
  DeviceRecord,
  EnrollmentTokenResponse,
  EnrollmentTokenSummary,
  UserSummary,
} from '../types';

interface Props {
  isAdmin: boolean;
}

function tokenBadgeClass(status: string): string {
  switch (status) {
    case 'ACTIVE':
      return 'badge badge-green';
    case 'USED':
      return 'badge badge-cyan';
    case 'EXPIRED':
      return 'badge badge-amber';
    default:
      return 'badge badge-rose';
  }
}

export const DevicesView: React.FC<Props> = ({ isAdmin }) => {
  const [devices, setDevices] = useState<DeviceRecord[]>([]);
  const [users, setUsers] = useState<UserSummary[]>([]);
  const [tokens, setTokens] = useState<EnrollmentTokenSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [actionMsg, setActionMsg] = useState<string | null>(null);

  // Enrollment token generator
  const [deviceCode, setDeviceCode] = useState('');
  const [assignedEmployeeId, setAssignedEmployeeId] = useState('');
  const [expiresMinutes, setExpiresMinutes] = useState(60);
  const [issuing, setIssuing] = useState(false);
  const [issuedToken, setIssuedToken] = useState<EnrollmentTokenResponse | null>(null);
  const [copied, setCopied] = useState(false);

  // Per-device Reassign User / Re-issue Token modal
  const [reassignDeviceTarget, setReassignDeviceTarget] = useState<DeviceRecord | null>(null);
  const [reassignEmpId, setReassignEmpId] = useState('');
  const [reassignTtl, setReassignTtl] = useState(60);
  const [reassignBusy, setReassignBusy] = useState(false);

  // Multi-select & delete state
  const [selectedDeviceUuids, setSelectedDeviceUuids] = useState<Set<string>>(new Set());
  const [deletingBusy, setDeletingBusy] = useState(false);
  const selectAllDevicesRef = useRef<HTMLInputElement | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [devPage, userList, tokenList] = await Promise.all([
        apiClient.listDevices(50),
        apiClient.listUsers(),
        apiClient.listEnrollmentTokens(),
      ]);
      setDevices(devPage.content);
      setUsers(userList);
      setTokens(tokenList);
      setSelectedDeviceUuids((prev) => {
        const visible = new Set(devPage.content.map((d) => d.deviceUuid));
        const next = new Set<string>();
        prev.forEach((id) => {
          if (visible.has(id)) next.add(id);
        });
        return next;
      });
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load devices');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const allDevicesSelected = useMemo(
    () => devices.length > 0 && devices.every((d) => selectedDeviceUuids.has(d.deviceUuid)),
    [devices, selectedDeviceUuids]
  );
  const someDevicesSelected = selectedDeviceUuids.size > 0 && !allDevicesSelected;

  useEffect(() => {
    if (selectAllDevicesRef.current) {
      selectAllDevicesRef.current.indeterminate = someDevicesSelected;
    }
  }, [someDevicesSelected]);

  const toggleSelectDevice = (deviceUuid: string) => {
    setSelectedDeviceUuids((prev) => {
      const next = new Set(prev);
      if (next.has(deviceUuid)) next.delete(deviceUuid);
      else next.add(deviceUuid);
      return next;
    });
  };

  const toggleSelectAllDevices = () => {
    if (allDevicesSelected) {
      setSelectedDeviceUuids(new Set());
    } else {
      setSelectedDeviceUuids(new Set(devices.map((d) => d.deviceUuid)));
    }
  };

  const employeeNameById = (empId: string | null) => {
    if (!empId) return 'Unassigned';
    const match = users.find((u) => u.employee_id === empId);
    return match ? `${match.full_name} (${match.employee_code || match.email})` : empId;
  };

  const handleIssueToken = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setActionMsg(null);
    setIssuing(true);
    setCopied(false);
    try {
      const res = await apiClient.createEnrollmentToken({
        device_code: deviceCode.trim(),
        assigned_employee_id: assignedEmployeeId || undefined,
        expires_in_minutes: expiresMinutes,
      });
      setIssuedToken(res);
      setDeviceCode('');
      await load();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to issue enrollment token');
    } finally {
      setIssuing(false);
    }
  };

  const handleToggleStatus = async (dev: DeviceRecord) => {
    const nextStatus = dev.deviceStatus === 'ACTIVE' ? 'SUSPENDED' : 'ACTIVE';
    try {
      await apiClient.updateDeviceStatus(dev.deviceUuid, nextStatus);
      await load();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to update device status');
    }
  };

  const handleDeleteDevice = async (dev: DeviceRecord) => {
    if (
      !window.confirm(
        `Delete device ${dev.deviceCode} (${dev.manufacturer} ${dev.model})? This revokes its active tokens and removes any unused enrollment tokens for ${dev.deviceCode}.`
      )
    ) {
      return;
    }
    setDeletingBusy(true);
    setError(null);
    setActionMsg(null);
    try {
      await apiClient.deleteDevice(dev.deviceUuid);
      setActionMsg(`Deleted device ${dev.deviceCode} and revoked its tokens.`);
      await load();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to delete device');
    } finally {
      setDeletingBusy(false);
    }
  };

  const handleBulkDeleteDevices = async () => {
    const ids = Array.from(selectedDeviceUuids);
    if (ids.length === 0 || deletingBusy) return;
    if (
      !window.confirm(
        `Delete ${ids.length} selected device(s)? This revokes their access tokens and deletes their unused enrollment tokens.`
      )
    ) {
      return;
    }
    setDeletingBusy(true);
    setError(null);
    setActionMsg(null);
    try {
      const res = await apiClient.bulkDeleteDevices(ids);
      setSelectedDeviceUuids(new Set());
      setActionMsg(`Deleted ${res.deleted_count} device(s) and revoked their tokens.`);
      await load();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Bulk device delete failed');
    } finally {
      setDeletingBusy(false);
    }
  };

  const handleDeleteToken = async (tok: EnrollmentTokenSummary) => {
    if (!window.confirm(`Delete enrollment token for ${tok.device_code}?`)) {
      return;
    }
    setDeletingBusy(true);
    setError(null);
    setActionMsg(null);
    try {
      await apiClient.deleteEnrollmentToken(tok.id);
      if (issuedToken?.enrollment_id === tok.id) {
        setIssuedToken(null);
      }
      setActionMsg(`Deleted enrollment token for ${tok.device_code}.`);
      await load();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to delete enrollment token');
    } finally {
      setDeletingBusy(false);
    }
  };

  const handleDeleteAllTokens = async () => {
    if (tokens.length === 0 || deletingBusy) return;
    if (
      !window.confirm(
        `Delete all ${tokens.length} enrollment token(s)? Any unused tokens will immediately stop working.`
      )
    ) {
      return;
    }
    setDeletingBusy(true);
    setError(null);
    setActionMsg(null);
    try {
      const res = await apiClient.deleteAllEnrollmentTokens();
      setIssuedToken(null);
      setActionMsg(`Deleted ${res.deleted_count} enrollment token(s).`);
      await load();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to delete all enrollment tokens');
    } finally {
      setDeletingBusy(false);
    }
  };

  const openReassignModal = (dev: DeviceRecord) => {
    setReassignDeviceTarget(dev);
    setReassignEmpId(dev.assignedEmployeeId || '');
    setReassignTtl(60);
    setError(null);
  };

  const handleSaveAssignmentOnly = async () => {
    if (!reassignDeviceTarget) return;
    setReassignBusy(true);
    setError(null);
    try {
      await apiClient.reassignDevice(reassignDeviceTarget.deviceUuid, reassignEmpId || null);
      setReassignDeviceTarget(null);
      await load();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to reassign device');
    } finally {
      setReassignBusy(false);
    }
  };

  const handleReissueFromModal = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!reassignDeviceTarget) return;
    setReassignBusy(true);
    setError(null);
    setCopied(false);
    try {
      const res = await apiClient.reissueDeviceToken(
        reassignDeviceTarget.deviceUuid,
        reassignEmpId || null,
        reassignTtl
      );
      setIssuedToken(res);
      setReassignDeviceTarget(null);
      await load();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to re-issue device token');
    } finally {
      setReassignBusy(false);
    }
  };

  const copyToken = async () => {
    if (!issuedToken) return;
    const text = issuedToken.enrollment_token;
    let success = false;
    if (navigator.clipboard && window.isSecureContext) {
      try {
        await navigator.clipboard.writeText(text);
        success = true;
      } catch {
        success = false;
      }
    }
    if (!success) {
      const textarea = document.createElement('textarea');
      textarea.value = text;
      textarea.style.position = 'fixed';
      textarea.style.opacity = '0';
      document.body.appendChild(textarea);
      textarea.focus();
      textarea.select();
      try {
        success = document.execCommand('copy');
      } finally {
        document.body.removeChild(textarea);
      }
    }
    if (success) {
      setCopied(true);
      setTimeout(() => setCopied(false), 2000);
    }
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
      <div className="card-header" style={{ marginBottom: 0 }}>
        <div>
          <h2 className="card-title" style={{ fontSize: 18 }}>
            Enrolled Devices &amp; One-Time Enrollment Tokens
          </h2>
          <div className="muted">
            Issue single-use tokens, manage enrolled Android devices, and delete unused devices or tokens.
          </div>
        </div>
        <button className="btn" onClick={() => void load()} disabled={loading}>
          <RefreshCw size={14} />
          Refresh
        </button>
      </div>

      {error && <div className="alert alert-error">{error}</div>}
      {actionMsg && <div className="alert alert-success">{actionMsg}</div>}

      {isAdmin && (
        <div className="card">
          <div className="card-header">
            <h3 className="card-title">
              <KeyRound size={15} style={{ verticalAlign: 'middle', marginRight: 8 }} />
              Issue One-Time Android Enrollment Token
            </h3>
          </div>
          <form className="filter-bar" onSubmit={handleIssueToken}>
            <div className="field">
              <label htmlFor="dev-code">Device Code *</label>
              <input
                id="dev-code"
                className="input"
                required
                placeholder="DEV-SALES-01"
                value={deviceCode}
                onChange={(e) => setDeviceCode(e.target.value)}
              />
            </div>

            <div className="field">
              <label htmlFor="dev-emp">Assign to User / Employee</label>
              <select
                id="dev-emp"
                className="select"
                value={assignedEmployeeId}
                onChange={(e) => setAssignedEmployeeId(e.target.value)}
              >
                <option value="">Unassigned</option>
                {users
                  .filter((u) => u.active && u.employee_id)
                  .map((u) => (
                    <option key={u.employee_id!} value={u.employee_id!}>
                      {u.full_name} ({u.employee_code || u.email})
                    </option>
                  ))}
              </select>
            </div>

            <div className="field">
              <label htmlFor="dev-ttl">Expires In (minutes)</label>
              <input
                id="dev-ttl"
                type="number"
                min={5}
                max={1440}
                className="input"
                value={expiresMinutes}
                onChange={(e) => setExpiresMinutes(Number(e.target.value) || 60)}
              />
            </div>

            <button className="btn btn-primary" type="submit" disabled={issuing}>
              {issuing ? 'Generating...' : 'Generate Token'}
            </button>
          </form>

          {issuedToken && (
            <div className="alert alert-success" style={{ marginTop: 14 }}>
              <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
                <div style={{ fontWeight: 700 }}>
                  Single-Use Token for {issuedToken.device_code} (expires{' '}
                  {new Date(issuedToken.expires_at_utc).toLocaleString()}):
                </div>
                <div style={{ display: 'flex', gap: 10, alignItems: 'center', flexWrap: 'wrap' }}>
                  <input
                    readOnly
                    className="input mono"
                    style={{ flex: 1, minWidth: 240, fontSize: 15, fontWeight: 700 }}
                    value={issuedToken.enrollment_token}
                    onClick={(e) => e.currentTarget.select()}
                    aria-label="Generated one-time enrollment token"
                  />
                  <button type="button" className="btn btn-primary btn-sm" onClick={() => void copyToken()}>
                    {copied ? <Check size={13} /> : <Copy size={13} />}
                    {copied ? 'Copied!' : 'Copy Token'}
                  </button>
                </div>
              </div>
            </div>
          )}
        </div>
      )}

      {isAdmin && selectedDeviceUuids.size > 0 && (
        <div className="bulk-action-bar">
          <strong style={{ fontSize: 13 }}>
            {selectedDeviceUuids.size} device{selectedDeviceUuids.size === 1 ? '' : 's'} selected
          </strong>
          <div style={{ display: 'flex', gap: 8 }}>
            <button
              className="btn btn-sm"
              disabled={deletingBusy}
              onClick={() => setSelectedDeviceUuids(new Set())}
            >
              Clear Selection
            </button>
            <button
              className="btn btn-danger btn-sm"
              disabled={deletingBusy}
              onClick={() => void handleBulkDeleteDevices()}
            >
              <Trash2 size={13} />
              {deletingBusy ? 'Deleting...' : `Delete Selected (${selectedDeviceUuids.size})`}
            </button>
          </div>
        </div>
      )}

      <div className="card" style={{ padding: 0 }}>
        <div className="table-wrap">
          <table>
            <thead>
              <tr>
                {isAdmin && (
                  <th style={{ width: 40, textAlign: 'center' }}>
                    <input
                      ref={selectAllDevicesRef}
                      type="checkbox"
                      className="checkbox-input"
                      aria-label="Select all devices"
                      checked={allDevicesSelected}
                      disabled={devices.length === 0 || deletingBusy}
                      onChange={toggleSelectAllDevices}
                    />
                  </th>
                )}
                <th>Device</th>
                <th>Assigned User</th>
                <th>OS / App</th>
                <th>Recording Capability</th>
                <th>Last Heartbeat</th>
                <th>Status</th>
                {isAdmin && <th>Action</th>}
              </tr>
            </thead>
            <tbody>
              {!loading && devices.length === 0 ? (
                <tr>
                  <td colSpan={isAdmin ? 8 : 6} style={{ textAlign: 'center', padding: 36 }} className="muted">
                    <Smartphone size={15} style={{ verticalAlign: 'middle', marginRight: 6 }} />
                    No Android devices enrolled yet.
                  </td>
                </tr>
              ) : (
                devices.map((dev) => {
                  const isSelected = isAdmin && selectedDeviceUuids.has(dev.deviceUuid);
                  return (
                    <tr key={dev.deviceUuid} className={isSelected ? 'row-selected' : undefined}>
                      {isAdmin && (
                        <td style={{ textAlign: 'center' }}>
                          <input
                            type="checkbox"
                            className="checkbox-input"
                            aria-label={`Select device ${dev.deviceCode}`}
                            checked={isSelected}
                            disabled={deletingBusy}
                            onChange={() => toggleSelectDevice(dev.deviceUuid)}
                          />
                        </td>
                      )}
                      <td>
                        <div style={{ fontWeight: 600 }}>{dev.deviceCode}</div>
                        <div className="muted">
                          {dev.manufacturer} {dev.model}
                        </div>
                      </td>
                      <td>{employeeNameById(dev.assignedEmployeeId)}</td>
                      <td>
                        <div>Android {dev.androidVersion} (API {dev.apiLevel})</div>
                        <div className="muted">Agent v{dev.appVersion}</div>
                      </td>
                      <td className="mono">{dev.recordingCapability}</td>
                      <td className="muted">
                        {dev.lastHeartbeatUtc
                          ? new Date(dev.lastHeartbeatUtc).toLocaleString()
                          : 'Never'}
                      </td>
                      <td>
                        <span
                          className={
                            dev.deviceStatus === 'ACTIVE' ? 'badge badge-green' : 'badge badge-rose'
                          }
                        >
                          {dev.deviceStatus}
                        </span>
                      </td>
                      {isAdmin && (
                        <td>
                          <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
                            <button
                              className="btn btn-sm"
                              title="Reassign user or re-issue one-time enrollment token for this device"
                              onClick={() => openReassignModal(dev)}
                            >
                              <UserCog size={13} />
                              Reassign / Token
                            </button>
                            <button className="btn btn-sm" onClick={() => void handleToggleStatus(dev)}>
                              {dev.deviceStatus === 'ACTIVE' ? 'Suspend' : 'Activate'}
                            </button>
                            <button
                              className="btn btn-danger btn-sm"
                              disabled={deletingBusy}
                              title={`Delete device ${dev.deviceCode} and revoke its tokens`}
                              onClick={() => void handleDeleteDevice(dev)}
                            >
                              <Trash2 size={13} />
                            </button>
                          </div>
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

      {/* Issued Enrollment Tokens Table */}
      <div className="card" style={{ padding: 0 }}>
        <div
          className="card-header"
          style={{ padding: '16px 20px', marginBottom: 0, borderBottom: '1px solid var(--border)' }}
        >
          <div>
            <h3 className="card-title">
              <KeyRound size={15} style={{ verticalAlign: 'middle', marginRight: 8 }} />
              Issued Enrollment Tokens ({tokens.length})
            </h3>
            <div className="muted">
              Manage active, used, or expired one-time enrollment tokens.
            </div>
          </div>
          {isAdmin && tokens.length > 0 && (
            <button
              className="btn btn-danger btn-sm"
              disabled={deletingBusy}
              onClick={() => void handleDeleteAllTokens()}
            >
              <Trash2 size={13} />
              Delete All Tokens
            </button>
          )}
        </div>
        <div className="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Device Code</th>
                <th>Assigned User</th>
                <th>Status</th>
                <th>Expires At</th>
                <th>Used At</th>
                {isAdmin && <th>Action</th>}
              </tr>
            </thead>
            <tbody>
              {!loading && tokens.length === 0 ? (
                <tr>
                  <td colSpan={isAdmin ? 6 : 5} style={{ textAlign: 'center', padding: 28 }} className="muted">
                    No enrollment tokens issued yet.
                  </td>
                </tr>
              ) : (
                tokens.map((tok) => (
                  <tr key={tok.id}>
                    <td>
                      <div className="mono" style={{ fontWeight: 600 }}>
                        {tok.device_code}
                      </div>
                      {tok.enrolled_device_uuid && (
                        <div className="muted mono">
                          UUID: {tok.enrolled_device_uuid.slice(0, 8)}
                        </div>
                      )}
                    </td>
                    <td>
                      {tok.assigned_employee_name ||
                        (tok.assigned_employee_id
                          ? employeeNameById(tok.assigned_employee_id)
                          : 'Unassigned')}
                    </td>
                    <td>
                      <span className={tokenBadgeClass(tok.status)}>{tok.status}</span>
                    </td>
                    <td className="muted">
                      {new Date(tok.expires_at_utc).toLocaleString()}
                    </td>
                    <td className="muted">
                      {tok.used_at_utc ? new Date(tok.used_at_utc).toLocaleString() : '—'}
                    </td>
                    {isAdmin && (
                      <td>
                        <button
                          className="btn btn-danger btn-sm"
                          disabled={deletingBusy}
                          title={`Delete enrollment token for ${tok.device_code}`}
                          onClick={() => void handleDeleteToken(tok)}
                        >
                          <Trash2 size={13} />
                          Delete
                        </button>
                      </td>
                    )}
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </div>

      {reassignDeviceTarget && (
        <div className="modal-backdrop">
          <form className="modal" onSubmit={handleReissueFromModal}>
            <div className="card-header" style={{ marginBottom: 0 }}>
              <h3 className="card-title" style={{ fontSize: 17 }}>
                Reassign User / Re-issue Token: {reassignDeviceTarget.deviceCode}
              </h3>
              <button
                type="button"
                className="btn btn-sm"
                onClick={() => setReassignDeviceTarget(null)}
              >
                Close
              </button>
            </div>

            <div className="muted">
              Update which employee owns <strong>{reassignDeviceTarget.deviceCode}</strong> immediately, or generate a new single-use activation token to re-enroll the device.
            </div>

            <div className="form-grid">
              <div className="field">
                <label htmlFor="re-emp">Assigned User / Employee</label>
                <select
                  id="re-emp"
                  className="select"
                  value={reassignEmpId}
                  onChange={(e) => setReassignEmpId(e.target.value)}
                >
                  <option value="">Unassigned</option>
                  {users
                    .filter((u) => u.employee_id && (u.active || u.employee_id === reassignDeviceTarget.assignedEmployeeId))
                    .map((u) => (
                      <option key={u.employee_id!} value={u.employee_id!}>
                        {u.full_name} ({u.employee_code || u.email}){!u.active ? ' [Inactive]' : ''}
                      </option>
                    ))}
                </select>
              </div>

              <div className="field">
                <label htmlFor="re-ttl">Token Expiry (minutes)</label>
                <input
                  id="re-ttl"
                  type="number"
                  min={5}
                  max={1440}
                  className="input"
                  value={reassignTtl}
                  onChange={(e) => setReassignTtl(Number(e.target.value) || 60)}
                />
              </div>
            </div>

            <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 10, flexWrap: 'wrap' }}>
              <button
                type="button"
                className="btn"
                disabled={reassignBusy}
                onClick={() => void handleSaveAssignmentOnly()}
              >
                Update Assigned User Only
              </button>
              <button type="submit" className="btn btn-primary" disabled={reassignBusy}>
                <KeyRound size={14} />
                {reassignBusy ? 'Generating...' : 'Re-issue Token for User'}
              </button>
            </div>
          </form>
        </div>
      )}
    </div>
  );
};
