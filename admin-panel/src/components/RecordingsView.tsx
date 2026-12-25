import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Activity,
  AlertTriangle,
  CheckCircle2,
  Download,
  Filter,
  Play,
  RefreshCw,
  RotateCcw,
  ShieldAlert,
  Trash2,
  Volume2,
  X,
} from 'lucide-react';
import { apiClient, ApiError } from '../api/client';
import {
  attachCallAudioProcessor,
  detectSilentAudioTrack,
  renderCleanedWavBlob,
  type CallAudioProcessor,
  type VoiceBoostPreset,
} from '../utils/audioNoiseFilter';
import type {
  DeviceRecord,
  RecordingFilter,
  RecordingSummary,
  StorageDiagnostics,
  UserSummary,
} from '../types';

interface Props {
  isAdmin: boolean;
  isManagerOnly: boolean;
}

function getFailureRemediationHint(reason: string | null): string | null {
  if (!reason) return null;
  const lower = reason.toLowerCase();
  if (lower.includes('android reported') && lower.includes('silenced')) {
    return 'The phone reported that Android silenced the recording input. Check the device audio policy; enabled helper and battery settings do not guarantee call audio access.';
  }
  if (
    lower.includes('silenced') ||
    lower.includes('muted background') ||
    lower.includes('captured zero voice') ||
    lower.includes('peak amplitude 0') ||
    lower.includes('concurrent capture') ||
    lower.includes('background mic')
  ) {
    return 'Check the CCMS Agent recording settings and system microphone access, then make a test call. If the input remains silent, this phone may restrict third-party call recording.';
  }
  return null;
}

function formatDuration(ms: number): string {
  const totalSec = Math.max(0, Math.round(ms / 1000));
  const mins = Math.floor(totalSec / 60);
  const secs = totalSec % 60;
  return `${mins}:${String(secs).padStart(2, '0')}`;
}

function formatBytes(bytes: number): string {
  if (bytes <= 0) return '0 B';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

function statusBadgeClass(status: string): string {
  switch (status) {
    case 'VERIFIED':
    case 'COMPLETED':
      return 'badge badge-green';
    case 'UPLOAD_PENDING':
    case 'UPLOADING':
    case 'PENDING':
      return 'badge badge-amber';
    case 'FAILED':
    case 'INTERRUPTED':
    case 'NOT_AVAILABLE':
      return 'badge badge-rose';
    default:
      return 'badge badge-cyan';
  }
}

export const RecordingsView: React.FC<Props> = ({ isAdmin, isManagerOnly }) => {
  const [users, setUsers] = useState<UserSummary[]>([]);
  const [devices, setDevices] = useState<DeviceRecord[]>([]);
  const [recordings, setRecordings] = useState<RecordingSummary[]>([]);
  const [totalElements, setTotalElements] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  const [loading, setLoading] = useState(true);
  const [autoRefresh, setAutoRefresh] = useState(true);
  const [error, setError] = useState<string | null>(null);

  // Filters
  const [selectedUserEmployeeId, setSelectedUserEmployeeId] = useState('');
  const [selectedDeviceUuid, setSelectedDeviceUuid] = useState('');
  const [direction, setDirection] = useState('');
  const [status, setStatus] = useState('');
  const [phoneNumber, setPhoneNumber] = useState('');
  const [fromDate, setFromDate] = useState('');
  const [toDate, setToDate] = useState('');
  const [page, setPage] = useState(0);

  // Audio player & Web Audio noise filter + voice leveler state
  const [activeRec, setActiveRec] = useState<RecordingSummary | null>(null);
  const [audioUrl, setAudioUrl] = useState<string | null>(null);
  const [audioLoading, setAudioLoading] = useState(false);
  const [audioError, setAudioError] = useState<string | null>(null);
  const [audioSilenceWarning, setAudioSilenceWarning] = useState(false);
  const [noiseReductionEnabled, setNoiseReductionEnabled] = useState(true);
  const [voiceBoostEnabled, setVoiceBoostEnabled] = useState(true);
  const [boostPreset, setBoostPreset] = useState<VoiceBoostPreset>('strong');
  const [cleaningDownload, setCleaningDownload] = useState(false);
  const previousUrlRef = useRef<string | null>(null);
  const audioElRef = useRef<HTMLAudioElement | null>(null);
  const processorRef = useRef<{ element: HTMLAudioElement; instance: CallAudioProcessor } | null>(null);

  // Storage & upload diagnostics state
  const [diagOpen, setDiagOpen] = useState(false);
  const [diagLoading, setDiagLoading] = useState(false);
  const [diagData, setDiagData] = useState<StorageDiagnostics | null>(null);
  const [diagError, setDiagError] = useState<string | null>(null);

  // Multi-select, bulk delete & delete-all state (Admin only)
  const [selectedIds, setSelectedIds] = useState<Set<string>>(new Set());
  const [bulkDeleting, setBulkDeleting] = useState(false);
  const [deleteAllOpen, setDeleteAllOpen] = useState(false);
  const [deletingAll, setDeletingAll] = useState(false);
  const [bulkResult, setBulkResult] = useState<{ type: 'success' | 'error'; text: string } | null>(null);
  const selectAllRef = useRef<HTMLInputElement | null>(null);
  const latestPlayUuidRef = useRef<string | null>(null);

  const closeWebAudio = useCallback(() => {
    const cur = processorRef.current;
    processorRef.current = null;
    cur?.instance.dispose();
  }, []);

  const ensureWebAudioAttached = useCallback(() => {
    const el = audioElRef.current;
    if (!el) return;
    const existing = processorRef.current;
    if (existing && existing.element === el) {
      existing.instance.resumeIfNeeded();
      existing.instance.updateSettings({
        noiseReduction: noiseReductionEnabled,
        voiceBoost: voiceBoostEnabled,
        preset: boostPreset,
      });
      return;
    }
    if (existing) {
      closeWebAudio();
    }
    try {
      const instance = attachCallAudioProcessor(el, {
        noiseReduction: noiseReductionEnabled,
        voiceBoost: voiceBoostEnabled,
        preset: boostPreset,
      });
      if (instance) {
        processorRef.current = { element: el, instance };
      }
    } catch {
      // Fallback safely to native <audio> playback
    }
  }, [boostPreset, closeWebAudio, noiseReductionEnabled, voiceBoostEnabled]);

  useEffect(() => {
    processorRef.current?.instance.updateSettings({
      noiseReduction: noiseReductionEnabled,
      voiceBoost: voiceBoostEnabled,
      preset: boostPreset,
    });
  }, [boostPreset, noiseReductionEnabled, voiceBoostEnabled]);

  const cleanupAudioUrl = useCallback(() => {
    latestPlayUuidRef.current = null;
    closeWebAudio();
    if (previousUrlRef.current) {
      URL.revokeObjectURL(previousUrlRef.current);
      previousUrlRef.current = null;
    }
    setAudioUrl(null);
    setAudioSilenceWarning(false);
  }, [closeWebAudio]);

  useEffect(() => {
    return () => {
      closeWebAudio();
      if (previousUrlRef.current) {
        URL.revokeObjectURL(previousUrlRef.current);
      }
    };
  }, [closeWebAudio]);

  const loadDirectory = useCallback(async () => {
    try {
      const [userList, devPage] = await Promise.all([
        apiClient.listUsers(),
        apiClient.listDevices(100),
      ]);
      setUsers(userList);
      setDevices(devPage.content);
    } catch {
      // Directory enrichment is best-effort if restricted
    }
  }, []);

  const loadRecordings = useCallback(
    async (targetPage = page, silent = false) => {
      if (!silent) {
        setLoading(true);
      }
      setError(null);
      try {
        const filter: RecordingFilter = {
          page: targetPage,
          size: 20,
        };
        if (selectedUserEmployeeId) filter.employeeId = selectedUserEmployeeId;
        if (selectedDeviceUuid) filter.deviceUuid = selectedDeviceUuid;
        if (direction) filter.direction = direction;
        if (status) filter.status = status;
        if (phoneNumber.trim()) filter.phoneNumber = phoneNumber.trim();
        if (fromDate) filter.fromUtc = new Date(`${fromDate}T00:00:00Z`).getTime();
        if (toDate) filter.toUtc = new Date(`${toDate}T23:59:59Z`).getTime();

        const res = await apiClient.listRecordings(filter);
        setRecordings(res.content);
        setTotalElements(res.totalElements);
        setTotalPages(res.totalPages);
      } catch (err) {
        if (!silent) {
          setError(err instanceof ApiError ? err.message : 'Failed to load recordings');
        }
      } finally {
        if (!silent) {
          setLoading(false);
        }
      }
    },
    [selectedUserEmployeeId, selectedDeviceUuid, direction, status, phoneNumber, fromDate, toDate, page]
  );

  useEffect(() => {
    void loadDirectory();
  }, [loadDirectory]);

  useEffect(() => {
    void loadRecordings(page);
  }, [loadRecordings, page]);

  useEffect(() => {
    if (!autoRefresh) return;
    const id = window.setInterval(() => {
      void loadRecordings(page, true);
    }, 10000);
    return () => window.clearInterval(id);
  }, [autoRefresh, loadRecordings, page]);

  const userFilterOptions = useMemo(() => {
    return users
      .filter((u) => u.active && u.employee_id)
      .map((u) => ({
        employeeId: u.employee_id!,
        label: `${u.full_name} (${u.employee_code || u.email})`,
      }));
  }, [users]);

  const selectableOnPage = useMemo(
    () => recordings.filter((r) => !r.legal_hold),
    [recordings]
  );

  const selectedOnPageCount = useMemo(
    () => selectableOnPage.filter((r) => selectedIds.has(r.recording_uuid)).length,
    [selectableOnPage, selectedIds]
  );

  const allOnPageSelected =
    selectableOnPage.length > 0 && selectedOnPageCount === selectableOnPage.length;
  const someOnPageSelected = selectedOnPageCount > 0 && !allOnPageSelected;

  useEffect(() => {
    if (selectAllRef.current) {
      selectAllRef.current.indeterminate = someOnPageSelected;
    }
  }, [someOnPageSelected]);

  const toggleSelectOne = (recordingUuid: string) => {
    setSelectedIds((prev) => {
      const next = new Set(prev);
      if (next.has(recordingUuid)) {
        next.delete(recordingUuid);
      } else {
        next.add(recordingUuid);
      }
      return next;
    });
  };

  const toggleSelectAllOnPage = () => {
    setSelectedIds((prev) => {
      const next = new Set(prev);
      if (allOnPageSelected) {
        for (const rec of selectableOnPage) {
          next.delete(rec.recording_uuid);
        }
      } else {
        for (const rec of selectableOnPage) {
          next.add(rec.recording_uuid);
        }
      }
      return next;
    });
  };

  const handlePlay = async (rec: RecordingSummary) => {
    cleanupAudioUrl();
    const targetUuid = rec.recording_uuid;
    latestPlayUuidRef.current = targetUuid;
    setActiveRec(rec);
    setAudioError(null);
    setAudioSilenceWarning(false);
    setAudioLoading(true);
    try {
      const blob = await apiClient.fetchRecordingAudioBlob(targetUuid);
      if (latestPlayUuidRef.current !== targetUuid) {
        return;
      }
      const url = URL.createObjectURL(blob);
      previousUrlRef.current = url;
      setAudioUrl(url);
      void detectSilentAudioTrack(url)
        .then((res) => {
          if (latestPlayUuidRef.current === targetUuid && res.isSilent) {
            setAudioSilenceWarning(true);
          }
        })
        .catch(() => {});
    } catch (err) {
      if (latestPlayUuidRef.current === targetUuid) {
        setAudioError(err instanceof ApiError ? err.message : 'Failed to stream recording');
      }
    } finally {
      if (latestPlayUuidRef.current === targetUuid) {
        setAudioLoading(false);
      }
    }
  };

  const handleDelete = async (rec: RecordingSummary) => {
    if (!window.confirm(`Delete recording ${rec.recording_uuid}? This removes the stored audio blob.`)) {
      return;
    }
    try {
      await apiClient.deleteRecording(rec.recording_uuid);
      setSelectedIds((prev) => {
        if (!prev.has(rec.recording_uuid)) return prev;
        const next = new Set(prev);
        next.delete(rec.recording_uuid);
        return next;
      });
      if (activeRec?.recording_uuid === rec.recording_uuid) {
        cleanupAudioUrl();
        setActiveRec(null);
      }
      await loadRecordings(page);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Delete failed');
    }
  };

  const handleBulkDelete = async () => {
    const ids = Array.from(selectedIds);
    if (ids.length === 0 || bulkDeleting) return;
    if (
      !window.confirm(
        `Delete ${ids.length} selected recording(s)? This permanently removes their stored audio files.`
      )
    ) {
      return;
    }

    setBulkDeleting(true);
    setError(null);
    setBulkResult(null);
    try {
      const res = await apiClient.bulkDeleteRecordings(ids);
      const retainedIds = new Set<string>([
        ...(res.skipped_legal_hold || []),
        ...(res.failed_ids || []),
      ]);
      if (activeRec && selectedIds.has(activeRec.recording_uuid) && !retainedIds.has(activeRec.recording_uuid)) {
        cleanupAudioUrl();
        setActiveRec(null);
      }

      setSelectedIds((prev) => {
        const next = new Set<string>();
        for (const id of prev) {
          if (retainedIds.has(id)) {
            next.add(id);
          }
        }
        return next;
      });

      const parts: string[] = [`Deleted ${res.deleted_count} recording(s)`];
      if (res.skipped_legal_hold.length > 0) {
        parts.push(`${res.skipped_legal_hold.length} skipped (Legal Hold)`);
      }
      if (res.failed_ids.length > 0) {
        parts.push(`${res.failed_ids.length} failed`);
      }
      setBulkResult({
        type: res.failed_ids.length > 0 && res.deleted_count === 0 ? 'error' : 'success',
        text: parts.join(' · ') + '.',
      });

      const remainingOnPage = recordings.length - res.deleted_count;
      const nextPage = remainingOnPage <= 0 && page > 0 ? page - 1 : page;
      if (nextPage !== page) {
        setPage(nextPage);
      } else {
        await loadRecordings(page);
      }
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Bulk delete failed');
    } finally {
      setBulkDeleting(false);
    }
  };

  const handleDeleteAll = async () => {
    if (deletingAll) return;
    setDeletingAll(true);
    setError(null);
    setBulkResult(null);
    try {
      const res = await apiClient.deleteAllRecordings();
      const retainedIds = new Set<string>([
        ...(res.skipped_legal_hold || []),
        ...(res.failed_ids || []),
      ]);
      if (activeRec && !retainedIds.has(activeRec.recording_uuid)) {
        cleanupAudioUrl();
        setActiveRec(null);
      }
      setSelectedIds(new Set());
      setDeleteAllOpen(false);

      const parts: string[] = [`Deleted ${res.deleted_count} recording(s)`];
      if (res.skipped_legal_hold.length > 0) {
        parts.push(`${res.skipped_legal_hold.length} kept (Legal Hold)`);
      }
      if (res.failed_ids.length > 0) {
        parts.push(`${res.failed_ids.length} failed`);
      }
      setBulkResult({
        type: res.failed_ids.length > 0 && res.deleted_count === 0 ? 'error' : 'success',
        text: parts.join(' · ') + '.',
      });

      if (page !== 0) {
        setPage(0);
      } else {
        await loadRecordings(0);
      }
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Delete all recordings failed');
    } finally {
      setDeletingAll(false);
    }
  };

  const resetFilters = () => {
    setSelectedUserEmployeeId('');
    setSelectedDeviceUuid('');
    setDirection('');
    setStatus('');
    setPhoneNumber('');
    setFromDate('');
    setToDate('');
    setSelectedIds(new Set());
    setBulkResult(null);
    setPage(0);
  };

  const runStorageDiagnostics = async () => {
    setDiagOpen(true);
    setDiagLoading(true);
    setDiagError(null);
    try {
      const result = await apiClient.getStorageDiagnostics();
      setDiagData(result);
    } catch (err) {
      setDiagData(null);
      if (err instanceof ApiError && err.status === 404) {
        setDiagError(
          'Backend at this URL is running an outdated build (404 on /api/v1/admin/storage-diagnostics, missing local storage fallback & /direct-upload). Rebuild and restart the backend Docker container with the latest code.'
        );
      } else {
        setDiagError(err instanceof ApiError ? err.message : 'Failed to inspect backend storage health');
      }
    } finally {
      setDiagLoading(false);
    }
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
      <div className="card-header" style={{ marginBottom: 0 }}>
        <div>
          <h2 className="card-title" style={{ fontSize: 18 }}>
            Call Recordings & Playback
          </h2>
          <div className="muted">
            {isManagerOnly
              ? 'Manager scope active: showing recordings for you and your assigned team members.'
              : 'Filter by user, device, direction, phone number, verification status, or date range.'}
          </div>
        </div>
        <div style={{ display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
          <button
            className="btn btn-sm"
            onClick={() => void runStorageDiagnostics()}
            disabled={diagLoading}
            title="Check backend blob storage health and why recordings may be UPLOAD_PENDING"
          >
            <Activity size={14} />
            {diagLoading ? 'Checking...' : 'Storage Diagnostics'}
          </button>
          <button
            className={`btn btn-sm ${autoRefresh ? 'btn-primary' : ''}`}
            onClick={() => setAutoRefresh((v) => !v)}
            title="Automatically refresh recordings every 10 seconds"
          >
            Auto: {autoRefresh ? 'ON (10s)' : 'OFF'}
          </button>
          <button className="btn" onClick={() => void loadRecordings(page)} disabled={loading}>
            <RefreshCw size={14} />
            Refresh
          </button>
          {isAdmin && (
            <button
              className="btn btn-danger btn-sm"
              disabled={deletingAll || bulkDeleting || totalElements === 0}
              onClick={() => setDeleteAllOpen(true)}
              title="Delete all recordings not under Legal Hold"
            >
              <Trash2 size={14} />
              Delete All
            </button>
          )}
        </div>
      </div>

      {diagOpen && (
        <div className="card" style={{ borderColor: diagError ? 'var(--danger)' : diagData?.ready ? 'var(--accent)' : 'var(--warning)' }}>
          <div className="card-header" style={{ marginBottom: 10 }}>
            <div style={{ display: 'flex', alignItems: 'center', gap: 8, fontWeight: 700, fontSize: 14 }}>
              {diagError || (diagData && !diagData.ready) ? (
                <AlertTriangle size={16} color="var(--warning)" />
              ) : (
                <CheckCircle2 size={16} color="var(--success)" />
              )}
              Backend Upload & Storage Diagnostics
            </div>
            <button className="btn btn-sm" onClick={() => setDiagOpen(false)}>
              <X size={13} />
              Close
            </button>
          </div>

          {diagLoading && <div className="muted">Inspecting backend storage mode & recording queue...</div>}

          {diagError && (
            <div className="alert alert-error" style={{ marginBottom: 0 }}>
              {diagError}
            </div>
          )}

          {diagData && (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
              <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap', alignItems: 'center' }}>
                <span className={diagData.ready ? 'badge badge-green' : 'badge badge-rose'}>
                  {diagData.ready ? 'STORAGE READY' : 'STORAGE NOT READY'}
                </span>
                <span className="badge badge-cyan">MODE: {diagData.storage_mode}</span>
                <span className="badge badge-cyan">
                  DIRECT UPLOAD: {diagData.direct_upload_supported ? 'SUPPORTED' : 'UNSUPPORTED'}
                </span>
              </div>
              <div style={{ fontSize: 13 }}>
                <span className="muted">Target: </span>
                <span className="mono">{diagData.target}</span>
              </div>
              <div style={{ fontSize: 13 }}>{diagData.details}</div>
              <div style={{ display: 'flex', gap: 16, flexWrap: 'wrap', fontSize: 12 }} className="muted">
                <span>VERIFIED: <strong>{diagData.verified_count}</strong></span>
                <span>UPLOAD_PENDING: <strong>{diagData.upload_pending_count}</strong></span>
                <span>UPLOADING: <strong>{diagData.uploading_count}</strong></span>
                <span>FAILED/NOT_AVAILABLE: <strong>{diagData.failed_count}</strong></span>
              </div>
              {diagData.ready && diagData.upload_pending_count > 0 && (
                <div className="muted" style={{ fontSize: 12 }}>
                  Backend storage is ready. If older rows stay UPLOAD_PENDING, open the phone app and tap Upload Diagnostics or Sync (note: if the phone app was uninstalled/reinstalled before upload completed, old local audio files were wiped; place a new test call to verify).
                </div>
              )}
            </div>
          )}
        </div>
      )}

      {/* Filters */}
      <div className="card">
        <div className="card-header" style={{ marginBottom: 12 }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 8, fontWeight: 700, fontSize: 14 }}>
            <Filter size={15} color="var(--accent)" />
            Recording Filters
          </div>
          <button className="btn btn-sm" onClick={resetFilters}>
            <RotateCcw size={13} />
            Reset
          </button>
        </div>

        <div className="filter-bar">
          <div className="field">
            <label htmlFor="rec-user">User / Employee</label>
            <select
              id="rec-user"
              className="select"
              value={selectedUserEmployeeId}
              onChange={(e) => {
                setSelectedUserEmployeeId(e.target.value);
                setPage(0);
              }}
            >
              <option value="">All Visible Users</option>
              {userFilterOptions.map((opt) => (
                <option key={opt.employeeId} value={opt.employeeId}>
                  {opt.label}
                </option>
              ))}
            </select>
          </div>

          <div className="field">
            <label htmlFor="rec-device">Device</label>
            <select
              id="rec-device"
              className="select"
              value={selectedDeviceUuid}
              onChange={(e) => {
                setSelectedDeviceUuid(e.target.value);
                setPage(0);
              }}
            >
              <option value="">All Devices</option>
              {devices.map((d) => (
                <option key={d.deviceUuid} value={d.deviceUuid}>
                  {d.deviceCode} ({d.manufacturer} {d.model})
                </option>
              ))}
            </select>
          </div>

          <div className="field">
            <label htmlFor="rec-direction">Direction</label>
            <select
              id="rec-direction"
              className="select"
              value={direction}
              onChange={(e) => {
                setDirection(e.target.value);
                setPage(0);
              }}
            >
              <option value="">All</option>
              <option value="INCOMING">INCOMING</option>
              <option value="OUTGOING">OUTGOING</option>
            </select>
          </div>

          <div className="field">
            <label htmlFor="rec-status">Status</label>
            <select
              id="rec-status"
              className="select"
              value={status}
              onChange={(e) => {
                setStatus(e.target.value);
                setPage(0);
              }}
            >
              <option value="">All Statuses</option>
              <option value="VERIFIED">VERIFIED</option>
              <option value="UPLOAD_PENDING">UPLOAD_PENDING</option>
              <option value="UPLOADING">UPLOADING</option>
              <option value="FAILED">FAILED</option>
              <option value="NOT_AVAILABLE">NOT_AVAILABLE</option>
            </select>
          </div>

          <div className="field">
            <label htmlFor="rec-phone">Phone Number or Name</label>
            <input
              id="rec-phone"
              className="input"
              placeholder="Search digits or name..."
              value={phoneNumber}
              onChange={(e) => {
                setPhoneNumber(e.target.value);
                setPage(0);
              }}
            />
          </div>

          <div className="field">
            <label htmlFor="rec-from">From Date (UTC)</label>
            <input
              id="rec-from"
              type="date"
              className="input"
              value={fromDate}
              onChange={(e) => {
                setFromDate(e.target.value);
                setPage(0);
              }}
            />
          </div>

          <div className="field">
            <label htmlFor="rec-to">To Date (UTC)</label>
            <input
              id="rec-to"
              type="date"
              className="input"
              value={toDate}
              onChange={(e) => {
                setToDate(e.target.value);
                setPage(0);
              }}
            />
          </div>
        </div>
      </div>

      {/* Audio Player Bar */}
      {activeRec && (
        <div className="card player-card">
          <div className="player-top">
            <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
              <Volume2 size={20} color="var(--accent)" />
              <div>
                <div style={{ fontWeight: 700, fontSize: 14 }}>
                  {activeRec.employee_name || 'Unassigned Device'} ·{' '}
                  <span className="mono">
                    {[
                      activeRec.caller_name,
                      activeRec.caller_number || (activeRec.direction === 'INCOMING' ? activeRec.phone_number : null),
                    ]
                      .filter(Boolean)
                      .join(' · ') || 'Unknown'}{' '}
                    →{' '}
                    {[
                      activeRec.receiver_name,
                      activeRec.receiver_number || (activeRec.direction === 'OUTGOING' ? activeRec.phone_number : null),
                    ]
                      .filter(Boolean)
                      .join(' · ') || 'Unknown'}
                  </span>
                </div>
                <div className="muted">
                  {activeRec.direction || 'CALL'} · {formatDuration(activeRec.duration_ms)} ·{' '}
                  {activeRec.mime_type} · Source: {activeRec.audio_source_used} ·{' '}
                  {activeRec.encryption_algorithm}
                </div>
              </div>
            </div>
            <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', alignItems: 'center' }}>
              <button
                className={`btn btn-sm ${noiseReductionEnabled ? 'btn-primary' : ''}`}
                onClick={() => setNoiseReductionEnabled((v) => !v)}
                title="Remove background hiss, room chatter & mic rumble (240Hz-3.6kHz voice filter + noise gate)"
              >
                Noise Filter: {noiseReductionEnabled ? 'ON' : 'OFF'}
              </button>
              <button
                className={`btn btn-sm ${voiceBoostEnabled ? 'btn-primary' : ''}`}
                onClick={() => setVoiceBoostEnabled((v) => !v)}
                title="Balance loud dialer peaks and boost quiet remote caller speech clarity"
              >
                Voice Boost: {voiceBoostEnabled ? 'ON' : 'OFF'}
              </button>
              {voiceBoostEnabled && (
                <select
                  aria-label="Voice boost strength"
                  className="select"
                  style={{ width: 'auto', minHeight: 30, padding: '4px 10px', fontSize: 12 }}
                  value={boostPreset}
                  onChange={(e) => setBoostPreset(e.target.value as VoiceBoostPreset)}
                >
                  <option value="normal">Clean Balanced (+20 dB)</option>
                  <option value="strong">Two-Way Strong (+25 dB)</option>
                  <option value="max">Max Quiet Receiver (+29 dB)</option>
                </select>
              )}
              {audioUrl && (
                <>
                  <button
                    className="btn btn-sm"
                    disabled={cleaningDownload}
                    onClick={async () => {
                      if (!audioUrl || !activeRec) return;
                      setCleaningDownload(true);
                      try {
                        const wav = await renderCleanedWavBlob(audioUrl, {
                          noiseReduction: noiseReductionEnabled,
                          voiceBoost: voiceBoostEnabled,
                          preset: boostPreset,
                        });
                        const dlUrl = URL.createObjectURL(wav);
                        const a = document.createElement('a');
                        a.href = dlUrl;
                        a.download = `clean-recording-${activeRec.recording_uuid}.wav`;
                        a.click();
                        window.setTimeout(() => URL.revokeObjectURL(dlUrl), 5000);
                      } catch (err) {
                        setAudioError(err instanceof Error ? err.message : 'Failed to render cleaned audio');
                      } finally {
                        setCleaningDownload(false);
                      }
                    }}
                    title="Download noise-reduced & voice-leveled WAV audio"
                  >
                    <Download size={13} />
                    {cleaningDownload ? 'Cleaning...' : 'Clean WAV'}
                  </button>
                  <a
                    className="btn btn-sm"
                    href={audioUrl}
                    download={`recording-${activeRec.recording_uuid}.${activeRec.mime_type === 'audio/mp4' ? 'm4a' : 'audio'}`}
                  >
                    <Download size={13} />
                    Original
                  </a>
                </>
              )}
              <button
                className="btn btn-sm"
                onClick={() => {
                  cleanupAudioUrl();
                  setActiveRec(null);
                }}
              >
                <X size={13} />
                Close
              </button>
            </div>
          </div>

          {audioLoading && <div className="muted">Streaming encrypted audio payload from backend...</div>}
          {audioError && <div className="alert alert-error">{audioError}</div>}
          {audioSilenceWarning && (
            <div className="alert" style={{ borderColor: 'var(--warning)', background: 'rgba(245, 158, 11, 0.12)' }}>
              <strong>Digital silence detected:</strong> This file contains no audible call audio. Check the phone's microphone access and CCMS Agent recording settings, then make a test call. Android may restrict capture on this device even when those settings are ready.
            </div>
          )}
          {!audioSilenceWarning && !activeRec.audio_source_used.includes('VOICE_CALL') && (
            <div className="alert" style={{ borderColor: 'var(--border-strong)', background: 'rgba(56, 189, 248, 0.08)' }}>
              <strong>
                {activeRec.capability_state === 'MIC_FALLBACK'
                  ? `Microphone Fallback Mode (${activeRec.audio_source_used}):`
                  : `Microphone Capture (${activeRec.audio_source_used}):`}
              </strong>{' '}
              {activeRec.capability_state === 'MIC_FALLBACK'
                ? 'Call Audio Helper was OFF during this call, and standard Android restricts non-system apps to microphone-side audio (caller loud, receiver quiet earpiece bleed). '
                : 'This recording used a microphone source. It does not prove that the remote side of the call was captured. '}
              Voice Boost and Clean WAV can improve audible audio, but cannot restore a voice that was not captured.
            </div>
          )}
          {audioUrl && (
            <audio
              key={audioUrl}
              ref={audioElRef}
              controls
              autoPlay
              src={audioUrl}
              onPlay={ensureWebAudioAttached}
            />
          )}
          {activeRec.sha256_checksum && (
            <div className="mono muted">SHA-256: {activeRec.sha256_checksum}</div>
          )}
        </div>
      )}

      {error && <div className="alert alert-error">{error}</div>}

      {bulkResult && (
        <div
          className={`alert ${bulkResult.type === 'error' ? 'alert-error' : 'alert-success'}`}
          style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 12 }}
        >
          <span>{bulkResult.text}</span>
          <button
            className="btn btn-sm"
            onClick={() => setBulkResult(null)}
            title="Dismiss message"
          >
            <X size={13} />
          </button>
        </div>
      )}

      {isAdmin && selectedIds.size > 0 && (
        <div className="bulk-action-bar">
          <div style={{ display: 'flex', alignItems: 'center', gap: 10, flexWrap: 'wrap' }}>
            <strong style={{ fontSize: 13 }}>
              {selectedIds.size} recording{selectedIds.size === 1 ? '' : 's'} selected
            </strong>
            <span className="muted">
              ({selectedOnPageCount} on this page)
            </span>
          </div>
          <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
            <button
              className="btn btn-sm"
              disabled={bulkDeleting}
              onClick={() => setSelectedIds(new Set())}
            >
              Clear Selection
            </button>
            <button
              className="btn btn-danger btn-sm"
              disabled={bulkDeleting}
              onClick={() => void handleBulkDelete()}
            >
              <Trash2 size={13} />
              {bulkDeleting ? 'Deleting...' : `Delete Selected (${selectedIds.size})`}
            </button>
          </div>
        </div>
      )}

      {/* Recordings Table */}
      <div className="card" style={{ padding: 0 }}>
        <div className="table-wrap">
          <table>
            <thead>
              <tr>
                {isAdmin && (
                  <th style={{ width: 40, textAlign: 'center' }}>
                    <input
                      ref={selectAllRef}
                      type="checkbox"
                      className="checkbox-input"
                      aria-label="Select all recordings on this page"
                      checked={allOnPageSelected}
                      disabled={selectableOnPage.length === 0 || bulkDeleting}
                      title={
                        selectableOnPage.length === 0
                          ? 'No selectable recordings on this page'
                          : allOnPageSelected
                            ? 'Deselect all on this page'
                            : 'Select all on this page'
                      }
                      onChange={toggleSelectAllOnPage}
                    />
                  </th>
                )}
                <th>User / Employee</th>
                <th>Call Details</th>
                <th>Device</th>
                <th>Duration / Size</th>
                <th>Capability & Source</th>
                <th>Status</th>
                <th>Actions</th>
              </tr>
            </thead>
            <tbody>
              {!loading && recordings.length === 0 ? (
                <tr>
                  <td colSpan={isAdmin ? 8 : 7} style={{ textAlign: 'center', padding: 36 }} className="muted">
                    No call recordings matched your filters.
                  </td>
                </tr>
              ) : (
                recordings.map((rec) => {
                  const isSelected = isAdmin && selectedIds.has(rec.recording_uuid);
                  return (
                  <tr key={rec.recording_uuid} className={isSelected ? 'row-selected' : undefined}>
                    {isAdmin && (
                      <td style={{ textAlign: 'center' }}>
                        <input
                          type="checkbox"
                          className="checkbox-input"
                          aria-label={`Select recording ${rec.recording_uuid}`}
                          checked={isSelected}
                          disabled={rec.legal_hold || bulkDeleting}
                          title={
                            rec.legal_hold
                              ? 'Cannot select while Legal Hold is active'
                              : 'Select recording for bulk delete'
                          }
                          onChange={() => toggleSelectOne(rec.recording_uuid)}
                        />
                      </td>
                    )}
                    <td>
                      <div style={{ fontWeight: 600 }}>
                        {rec.employee_name || 'Unassigned'}
                      </div>
                      {rec.employee_phone && (
                        <div className="mono" style={{ fontSize: 12 }}>
                          {rec.employee_phone}
                        </div>
                      )}
                      <div className="muted">
                        {rec.employee_code || '—'}
                        {rec.department ? ` · ${rec.department}` : ''}
                      </div>
                    </td>
                    <td>
                      {(() => {
                        const cNum =
                          rec.caller_number ||
                          (rec.direction === 'INCOMING' ? rec.phone_number : rec.employee_phone) ||
                          null;
                        const cName =
                          rec.caller_name ||
                          (rec.direction === 'OUTGOING' ? rec.employee_name : null);
                        const rNum =
                          rec.receiver_number ||
                          (rec.direction === 'OUTGOING' ? rec.phone_number : rec.employee_phone) ||
                          null;
                        const rName =
                          rec.receiver_name ||
                          (rec.direction === 'INCOMING' ? rec.employee_name : null);
                        const formatParty = (name: string | null, num: string | null) => {
                          if (name && num) return `${name} · ${num}`;
                          if (num) return num;
                          if (name) return name;
                          return 'Private / Unknown';
                        };
                        return (
                          <>
                            <div style={{ fontSize: 12 }}>
                              <span className="muted">Caller: </span>
                              <span className="mono">{formatParty(cName, cNum)}</span>
                            </div>
                            <div style={{ fontSize: 12 }}>
                              <span className="muted">Receiver: </span>
                              <span className="mono">{formatParty(rName, rNum)}</span>
                            </div>
                          </>
                        );
                      })()}
                      <div className="muted">
                        {rec.direction || '—'} ·{' '}
                        {rec.call_start_utc
                          ? new Date(rec.call_start_utc).toLocaleString()
                          : rec.created_at
                            ? new Date(rec.created_at).toLocaleString()
                            : '—'}
                      </div>
                    </td>
                    <td>
                      <div className="mono">{rec.device_code || rec.device_uuid.slice(0, 8)}</div>
                    </td>
                    <td>
                      <div>{formatDuration(rec.duration_ms)}</div>
                      <div className="muted">{formatBytes(rec.file_size_bytes)}</div>
                    </td>
                    <td>
                      <div style={{ fontSize: 12 }}>{rec.capability_state}</div>
                      <div className="muted">{rec.audio_source_used}</div>
                    </td>
                    <td>
                      <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
                        <span className={statusBadgeClass(rec.status)}>{rec.status}</span>
                        {rec.legal_hold && (
                          <span className="badge badge-violet">
                            <ShieldAlert size={11} />
                            LEGAL HOLD
                          </span>
                        )}
                      </div>
                      {rec.failure_reason && (
                        <div className="muted" style={{ maxWidth: 260, marginTop: 4 }}>
                          {rec.failure_reason}
                        </div>
                      )}
                      {(() => {
                        const hint = getFailureRemediationHint(rec.failure_reason);
                        if (!hint) return null;
                        return (
                          <div style={{ maxWidth: 260, marginTop: 4, fontSize: 11, color: 'var(--warning)' }}>
                            {hint}
                          </div>
                        );
                      })()}
                      {rec.status === 'UPLOADING' && !rec.has_audio_blob && (
                        <div className="muted" style={{ maxWidth: 220, marginTop: 4 }}>
                          Audio upload incomplete — tap Sync in the phone app or place a new call.
                        </div>
                      )}
                    </td>
                    <td>
                      <div style={{ display: 'flex', gap: 8 }}>
                        {(() => {
                          const canPlay =
                            rec.has_audio_blob &&
                            (rec.status === 'VERIFIED' ||
                              rec.status === 'COMPLETED' ||
                              rec.status === 'UPLOADED');
                          const isNoAudioTerminal =
                            !rec.has_audio_blob &&
                            (rec.status === 'FAILED' ||
                              rec.status === 'NOT_AVAILABLE' ||
                              rec.status === 'INTERRUPTED');
                          return (
                            <button
                              className={`btn btn-sm ${canPlay ? 'btn-primary' : ''}`}
                              disabled={!canPlay}
                              title={
                                canPlay
                                  ? 'Stream & listen to recording'
                                  : rec.status === 'UPLOADING' || rec.status === 'UPLOAD_PENDING'
                                    ? 'Waiting for audio upload to complete'
                                    : 'No audio was captured for this call'
                              }
                              onClick={() => void handlePlay(rec)}
                            >
                              <Play size={13} />
                              {isNoAudioTerminal ? 'No Audio' : 'Listen'}
                            </button>
                          );
                        })()}
                        {isAdmin && (
                          <button
                            className="btn btn-danger btn-sm"
                            disabled={rec.legal_hold || bulkDeleting}
                            title={
                              rec.legal_hold
                                ? 'Cannot delete while Legal Hold is active'
                                : 'Delete recording'
                            }
                            onClick={() => void handleDelete(rec)}
                          >
                            <Trash2 size={13} />
                          </button>
                        )}
                      </div>
                    </td>
                  </tr>
                  );
                })
              )}
            </tbody>
          </table>
        </div>

        <div
          style={{
            display: 'flex',
            justifyContent: 'space-between',
            alignItems: 'center',
            padding: '12px 16px',
            borderTop: '1px solid var(--border)',
          }}
        >
          <div className="muted">
            Showing {recordings.length} of {totalElements} recordings
          </div>
          <div style={{ display: 'flex', gap: 8, alignItems: 'center' }}>
            <button
              className="btn btn-sm"
              disabled={page <= 0}
              onClick={() => setPage((p) => Math.max(0, p - 1))}
            >
              Previous
            </button>
            <span className="muted">
              Page {totalPages === 0 ? 0 : page + 1} / {totalPages}
            </span>
            <button
              className="btn btn-sm"
              disabled={page + 1 >= totalPages}
              onClick={() => setPage((p) => p + 1)}
            >
              Next
            </button>
          </div>
        </div>
      </div>

      {deleteAllOpen && (
        <div className="modal-backdrop">
          <div className="modal">
            <div className="card-header" style={{ marginBottom: 0 }}>
              <h3 className="card-title" style={{ fontSize: 17, color: 'var(--rose)' }}>
                Delete All Recordings?
              </h3>
              <button
                type="button"
                className="btn btn-sm"
                disabled={deletingAll}
                onClick={() => setDeleteAllOpen(false)}
              >
                <X size={13} />
                Close
              </button>
            </div>
            <div style={{ fontSize: 13, lineHeight: 1.5 }}>
              This will permanently delete <strong>all stored call recordings</strong> and their audio files across the organization ({totalElements} matching current view). Recordings protected by <strong>Legal Hold</strong> will be skipped automatically.
            </div>
            <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 10 }}>
              <button
                type="button"
                className="btn"
                disabled={deletingAll}
                onClick={() => setDeleteAllOpen(false)}
              >
                Cancel
              </button>
              <button
                type="button"
                className="btn btn-danger"
                disabled={deletingAll}
                onClick={() => void handleDeleteAll()}
              >
                <Trash2 size={14} />
                {deletingAll ? 'Deleting All...' : 'Yes, Delete All Recordings'}
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
