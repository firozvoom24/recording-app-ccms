import React, { useCallback, useEffect, useState } from 'react';
import { Check, Copy, KeyRound, RefreshCw, Smartphone, UserCog } from 'lucide-react';
import { apiClient, ApiError } from '../api/client';
import type { DeviceRecord, EnrollmentTokenResponse, UserSummary } from '../types';

interface Props {
  isAdmin: boolean;
}

export const DevicesView: React.FC<Props> = ({ isAdmin }) => {
  const [devices, setDevices] = useState<DeviceRecord[]>([]);
  const [users, setUsers] = useState<UserSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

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

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [devPage, userList] = await Promise.all([
        apiClient.listDevices(50),
        apiClient.listUsers(),
      ]);
      setDevices(devPage.content);
      setUsers(userList);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load devices');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const employeeNameById = (empId: string | null) => {
    if (!empId) return 'Unassigned';
    const match = users.find((u) => u.employee_id === empId);
    return match ? `${match.full_name} (${match.employee_code || match.email})` : empId;
  };

  const handleIssueToken = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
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
            Enrolled Devices & One-Time Enrollment Tokens
          </h2>
          <div className="muted">
            Issue single-use tokens for the Android agent app and monitor device sync health.
          </div>
        </div>
        <button className="btn" onClick={() => void load()} disabled={loading}>
          <RefreshCw size={14} />
          Refresh
        </button>
      </div>

      {error && <div className="alert alert-error">{error}</div>}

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

      <div className="card" style={{ padding: 0 }}>
        <div className="table-wrap">
          <table>
            <thead>
              <tr>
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
                  <td colSpan={isAdmin ? 7 : 6} style={{ textAlign: 'center', padding: 36 }} className="muted">
                    <Smartphone size={15} style={{ verticalAlign: 'middle', marginRight: 6 }} />
                    No Android devices enrolled yet.
                  </td>
                </tr>
              ) : (
                devices.map((dev) => (
                  <tr key={dev.deviceUuid}>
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
                        </div>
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
