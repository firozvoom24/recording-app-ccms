import React, { useCallback, useEffect, useState } from 'react';
import { RefreshCw } from 'lucide-react';
import { apiClient, ApiError } from '../api/client';
import type { AuditLogRecord } from '../types';

export const AuditLogsView: React.FC = () => {
  const [logs, setLogs] = useState<AuditLogRecord[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await apiClient.listAuditLogs(0, 50);
      setLogs(res.content);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load audit logs');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
      <div className="card-header" style={{ marginBottom: 0 }}>
        <div>
          <h2 className="card-title" style={{ fontSize: 18 }}>Security Audit Logs</h2>
          <div className="muted">Immutable trail of logins, user edits, token issuance, and recording playback</div>
        </div>
        <button className="btn" onClick={() => void load()} disabled={loading}>
          <RefreshCw size={14} />
          Refresh
        </button>
      </div>

      {error && <div className="alert alert-error">{error}</div>}

      <div className="card" style={{ padding: 0 }}>
        <div className="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Timestamp (UTC)</th>
                <th>Action</th>
                <th>Actor</th>
                <th>Resource</th>
                <th>IP Address</th>
              </tr>
            </thead>
            <tbody>
              {!loading && logs.length === 0 ? (
                <tr>
                  <td colSpan={5} style={{ textAlign: 'center', padding: 36 }} className="muted">
                    No audit entries found.
                  </td>
                </tr>
              ) : (
                logs.map((entry) => (
                  <tr key={entry.id}>
                    <td className="muted">{new Date(entry.createdAt).toLocaleString()}</td>
                    <td>
                      <span className="badge badge-cyan">{entry.action}</span>
                    </td>
                    <td className="mono">
                      {entry.actorType}: {entry.actorId.slice(0, 12)}
                    </td>
                    <td className="mono">
                      {entry.resourceType}
                      {entry.resourceId ? ` (${entry.resourceId.slice(0, 12)})` : ''}
                    </td>
                    <td className="mono muted">{entry.ipAddress || '—'}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </div>
    </div>
  );
};
