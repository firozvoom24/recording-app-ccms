import React, { useEffect, useState } from 'react';
import { RefreshCw } from 'lucide-react';
import { apiClient, ApiError } from '../api/client';
import type { DashboardSummary } from '../types';

function formatBytes(bytes: number): string {
  if (bytes <= 0) return '0 B';
  const units = ['B', 'KB', 'MB', 'GB', 'TB'];
  let val = bytes;
  let idx = 0;
  while (val >= 1024 && idx < units.length - 1) {
    val /= 1024;
    idx++;
  }
  return `${val.toFixed(idx === 0 ? 0 : 2)} ${units[idx]}`;
}

export const DashboardView: React.FC = () => {
  const [summary, setSummary] = useState<DashboardSummary | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await apiClient.getDashboard();
      setSummary(data);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load dashboard');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load();
  }, []);

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
      <div className="card-header" style={{ marginBottom: 0 }}>
        <div>
          <h2 className="card-title" style={{ fontSize: 18 }}>Operations Overview</h2>
          <div className="muted">Live telemetry from MySQL and local disk recording verification state</div>
        </div>
        <button className="btn" onClick={load} disabled={loading}>
          <RefreshCw size={14} />
          {loading ? 'Refreshing...' : 'Refresh'}
        </button>
      </div>

      {error && <div className="alert alert-error">{error}</div>}

      {summary && (
        <>
          <div className="kpi-grid">
            <div className="card">
              <div className="kpi-label">Active Devices</div>
              <div className="kpi-value" style={{ color: 'var(--emerald)' }}>
                {summary.active_devices} / {summary.total_devices}
              </div>
              <div className="kpi-sub">{summary.inactive_devices} inactive devices</div>
            </div>

            <div className="card">
              <div className="kpi-label">Total Calls Logged</div>
              <div className="kpi-value">{summary.total_calls}</div>
              <div className="kpi-sub">
                {summary.incoming_calls} incoming · {summary.outgoing_calls} outgoing
              </div>
            </div>

            <div className="card">
              <div className="kpi-label">Verified Recordings</div>
              <div className="kpi-value" style={{ color: 'var(--accent)' }}>
                {summary.successful_recordings}
              </div>
              <div className="kpi-sub">
                {summary.pending_uploads} pending · {summary.failed_recordings} failed/unavailable
              </div>
            </div>

            <div className="card">
              <div className="kpi-label">Recording Storage</div>
              <div className="kpi-value">{formatBytes(summary.total_recording_storage_bytes)}</div>
              <div className="kpi-sub">
                {summary.completed_calls} completed · {summary.missed_calls} missed calls
              </div>
            </div>
          </div>

          <div className="card">
            <div className="kpi-label">Active Device Rule</div>
            <div style={{ marginTop: 6, fontSize: 14 }}>{summary.active_device_rule}</div>
          </div>
        </>
      )}
    </div>
  );
};
