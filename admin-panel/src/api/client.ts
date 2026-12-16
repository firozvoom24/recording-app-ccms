import { getApiBaseUrl } from '../config';
import type {
  AuditLogRecord,
  AuthSession,
  BulkDeleteRecordingsResponse,
  CreateEnrollmentTokenPayload,
  CreateUserPayload,
  DashboardSummary,
  DeleteCountResponse,
  DeviceConfig,
  DeviceRecord,
  EmployeeRecord,
  EnrollmentTokenResponse,
  EnrollmentTokenSummary,
  PageResponse,
  RecordingFilter,
  RecordingSummary,
  StorageDiagnostics,
  UpdateUserPayload,
  UserSummary,
} from '../types';

const SESSION_STORAGE_KEY = 'ccms_admin_session_v1';

export class ApiError extends Error {
  status: number;
  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

export function loadStoredSession(): AuthSession | null {
  try {
    const raw = sessionStorage.getItem(SESSION_STORAGE_KEY);
    if (!raw) return null;
    return JSON.parse(raw) as AuthSession;
  } catch {
    return null;
  }
}

export function saveStoredSession(session: AuthSession | null): void {
  if (!session) {
    sessionStorage.removeItem(SESSION_STORAGE_KEY);
  } else {
    sessionStorage.setItem(SESSION_STORAGE_KEY, JSON.stringify(session));
  }
}

class CcmsAdminApiClient {
  private onSessionUpdate?: (session: AuthSession | null) => void;

  setSessionObserver(cb: (session: AuthSession | null) => void) {
    this.onSessionUpdate = cb;
  }

  private async request<T>(
    path: string,
    init: RequestInit = {},
    allowRefresh = true
  ): Promise<T> {
    const baseUrl = getApiBaseUrl();
    const session = loadStoredSession();
    const headers = new Headers(init.headers || {});
    if (!headers.has('Content-Type') && init.body && !(init.body instanceof FormData)) {
      headers.set('Content-Type', 'application/json');
    }
    if (session?.access_token) {
      headers.set('Authorization', `Bearer ${session.access_token}`);
    }

    const res = await fetch(`${baseUrl}${path}`, { ...init, headers });

    if (res.status === 401 && allowRefresh && session?.refresh_token) {
      const refreshed = await this.tryRefresh(session);
      if (refreshed) {
        return this.request<T>(path, init, false);
      }
      saveStoredSession(null);
      this.onSessionUpdate?.(null);
      throw new ApiError(401, 'Session expired. Please sign in again.');
    }

    if (!res.ok) {
      let msg = `Request failed (${res.status})`;
      try {
        const body = await res.json();
        if (body?.error) msg = body.error;
        else if (body?.message) msg = body.message;
      } catch {
        // ignore non-json body
      }
      throw new ApiError(res.status, msg);
    }

    if (res.status === 204) {
      return undefined as T;
    }
    return (await res.json()) as T;
  }

  private async tryRefresh(session: AuthSession): Promise<boolean> {
    try {
      const res = await fetch(`${getApiBaseUrl()}/api/v1/auth/refresh`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ refresh_token: session.refresh_token }),
      });
      if (!res.ok) return false;
      const data = (await res.json()) as { access_token: string; refresh_token: string };
      const next: AuthSession = {
        ...session,
        access_token: data.access_token,
        refresh_token: data.refresh_token || session.refresh_token,
      };
      saveStoredSession(next);
      this.onSessionUpdate?.(next);
      return true;
    } catch {
      return false;
    }
  }

  async login(email: string, password: string): Promise<AuthSession> {
    const res = await fetch(`${getApiBaseUrl()}/api/v1/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email, password }),
    });
    if (!res.ok) {
      let msg = `Login failed (${res.status})`;
      try {
        const body = await res.json();
        if (body?.error) msg = body.error;
      } catch {
        // ignore
      }
      throw new ApiError(res.status, msg);
    }
    const session = (await res.json()) as AuthSession;
    saveStoredSession(session);
    this.onSessionUpdate?.(session);
    return session;
  }

  async logout(): Promise<void> {
    const session = loadStoredSession();
    try {
      if (session?.refresh_token) {
        await fetch(`${getApiBaseUrl()}/api/v1/auth/logout`, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            ...(session.access_token ? { Authorization: `Bearer ${session.access_token}` } : {}),
          },
          body: JSON.stringify({ refresh_token: session.refresh_token }),
        });
      }
    } finally {
      saveStoredSession(null);
      this.onSessionUpdate?.(null);
    }
  }

  getDashboard(): Promise<DashboardSummary> {
    return this.request<DashboardSummary>('/api/v1/admin/dashboard');
  }

  getStorageDiagnostics(): Promise<StorageDiagnostics> {
    return this.request<StorageDiagnostics>('/api/v1/admin/storage-diagnostics');
  }

  listUsers(): Promise<UserSummary[]> {
    return this.request<UserSummary[]>('/api/v1/users');
  }

  createUser(payload: CreateUserPayload): Promise<UserSummary> {
    return this.request<UserSummary>('/api/v1/users', {
      method: 'POST',
      body: JSON.stringify(payload),
    });
  }

  updateUser(userId: string, payload: UpdateUserPayload): Promise<UserSummary> {
    return this.request<UserSummary>(`/api/v1/users/${encodeURIComponent(userId)}`, {
      method: 'PUT',
      body: JSON.stringify(payload),
    });
  }

  deleteUser(userId: string): Promise<void> {
    return this.request<void>(`/api/v1/users/${encodeURIComponent(userId)}`, {
      method: 'DELETE',
    });
  }

  listEmployees(size = 100): Promise<PageResponse<EmployeeRecord>> {
    return this.request<PageResponse<EmployeeRecord>>(`/api/v1/employees?size=${size}`);
  }

  listRecordings(filter: RecordingFilter): Promise<PageResponse<RecordingSummary>> {
    const params = new URLSearchParams();
    if (filter.employeeId) params.set('employeeId', filter.employeeId);
    if (filter.userId) params.set('userId', filter.userId);
    if (filter.deviceUuid) params.set('deviceUuid', filter.deviceUuid);
    if (filter.status) params.set('status', filter.status);
    if (filter.direction) params.set('direction', filter.direction);
    if (filter.phoneNumber) params.set('phoneNumber', filter.phoneNumber);
    if (filter.fromUtc !== undefined) params.set('fromUtc', String(filter.fromUtc));
    if (filter.toUtc !== undefined) params.set('toUtc', String(filter.toUtc));
    params.set('page', String(filter.page ?? 0));
    params.set('size', String(filter.size ?? 20));
    return this.request<PageResponse<RecordingSummary>>(`/api/v1/recordings?${params.toString()}`);
  }

  async fetchRecordingAudioBlob(recordingUuid: string, allowRefresh = true): Promise<Blob> {
    const baseUrl = getApiBaseUrl();
    const session = loadStoredSession();
    const headers = new Headers();
    if (session?.access_token) {
      headers.set('Authorization', `Bearer ${session.access_token}`);
    }
    const res = await fetch(
      `${baseUrl}/api/v1/recordings/${encodeURIComponent(recordingUuid)}/play`,
      { headers }
    );

    if (res.status === 401 && allowRefresh && session?.refresh_token) {
      const refreshed = await this.tryRefresh(session);
      if (refreshed) {
        return this.fetchRecordingAudioBlob(recordingUuid, false);
      }
    }

    if (!res.ok) {
      let msg = `Playback failed (${res.status})`;
      try {
        const body = await res.json();
        if (body?.error) msg = body.error;
      } catch {
        // ignore
      }
      throw new ApiError(res.status, msg);
    }
    return await res.blob();
  }

  deleteRecording(recordingUuid: string): Promise<void> {
    return this.request<void>(`/api/v1/recordings/${encodeURIComponent(recordingUuid)}`, {
      method: 'DELETE',
    });
  }

  async bulkDeleteRecordings(recordingUuids: string[]): Promise<BulkDeleteRecordingsResponse> {
    const uniqueIds = Array.from(new Set(recordingUuids.map((id) => id.trim()).filter(Boolean)));
    if (uniqueIds.length === 0) {
      return { deleted_count: 0, skipped_legal_hold: [], failed_ids: [] };
    }
    try {
      return await this.request<BulkDeleteRecordingsResponse>('/api/v1/recordings/bulk-delete', {
        method: 'POST',
        body: JSON.stringify({ recording_uuids: uniqueIds }),
      });
    } catch (err) {
      if (err instanceof ApiError && (err.status === 404 || err.status === 405)) {
        let deletedCount = 0;
        const skippedLegalHold: string[] = [];
        const failedIds: string[] = [];
        for (const id of uniqueIds) {
          try {
            await this.deleteRecording(id);
            deletedCount++;
          } catch (singleErr) {
            if (singleErr instanceof ApiError && singleErr.status === 409) {
              skippedLegalHold.push(id);
            } else {
              failedIds.push(id);
            }
          }
        }
        return {
          deleted_count: deletedCount,
          skipped_legal_hold: skippedLegalHold,
          failed_ids: failedIds,
        };
      }
      throw err;
    }
  }

  deleteAllRecordings(): Promise<BulkDeleteRecordingsResponse> {
    return this.request<BulkDeleteRecordingsResponse>('/api/v1/recordings/delete-all', {
      method: 'POST',
    });
  }

  listDevices(size = 50): Promise<PageResponse<DeviceRecord>> {
    return this.request<PageResponse<DeviceRecord>>(`/api/v1/devices?size=${size}`);
  }

  createEnrollmentToken(payload: CreateEnrollmentTokenPayload): Promise<EnrollmentTokenResponse> {
    return this.request<EnrollmentTokenResponse>('/api/v1/devices/enrollment-tokens', {
      method: 'POST',
      body: JSON.stringify(payload),
    });
  }

  updateDeviceStatus(deviceUuid: string, deviceStatus: string): Promise<DeviceRecord> {
    return this.request<DeviceRecord>(`/api/v1/devices/${encodeURIComponent(deviceUuid)}/status`, {
      method: 'PATCH',
      body: JSON.stringify({ device_status: deviceStatus }),
    });
  }

  reassignDevice(deviceUuid: string, assignedEmployeeId: string | null): Promise<DeviceRecord> {
    return this.request<DeviceRecord>(`/api/v1/devices/${encodeURIComponent(deviceUuid)}/assign`, {
      method: 'PATCH',
      body: JSON.stringify({ assigned_employee_id: assignedEmployeeId }),
    });
  }

  reissueDeviceToken(
    deviceUuid: string,
    assignedEmployeeId?: string | null,
    expiresInMinutes = 60
  ): Promise<EnrollmentTokenResponse> {
    return this.request<EnrollmentTokenResponse>(
      `/api/v1/devices/${encodeURIComponent(deviceUuid)}/reissue-token`,
      {
        method: 'POST',
        body: JSON.stringify({
          assigned_employee_id: assignedEmployeeId || undefined,
          expires_in_minutes: expiresInMinutes,
        }),
      }
    );
  }

  updateDeviceConfig(deviceUuid: string, config: DeviceConfig): Promise<DeviceConfig> {
    return this.request<DeviceConfig>(`/api/v1/devices/${encodeURIComponent(deviceUuid)}/config`, {
      method: 'PUT',
      body: JSON.stringify(config),
    });
  }

  deleteDevice(deviceUuid: string): Promise<void> {
    return this.request<void>(`/api/v1/devices/${encodeURIComponent(deviceUuid)}`, {
      method: 'DELETE',
    });
  }

  bulkDeleteDevices(deviceUuids: string[]): Promise<DeleteCountResponse> {
    return this.request<DeleteCountResponse>('/api/v1/devices/bulk-delete', {
      method: 'POST',
      body: JSON.stringify({ device_uuids: deviceUuids }),
    });
  }

  listEnrollmentTokens(): Promise<EnrollmentTokenSummary[]> {
    return this.request<EnrollmentTokenSummary[]>('/api/v1/devices/enrollment-tokens');
  }

  deleteEnrollmentToken(tokenId: string): Promise<void> {
    return this.request<void>(`/api/v1/devices/enrollment-tokens/${encodeURIComponent(tokenId)}`, {
      method: 'DELETE',
    });
  }

  deleteAllEnrollmentTokens(): Promise<DeleteCountResponse> {
    return this.request<DeleteCountResponse>('/api/v1/devices/enrollment-tokens/delete-all', {
      method: 'POST',
    });
  }

  listAuditLogs(page = 0, size = 30): Promise<PageResponse<AuditLogRecord>> {
    return this.request<PageResponse<AuditLogRecord>>(`/api/v1/audit-logs?page=${page}&size=${size}`);
  }
}

export const apiClient = new CcmsAdminApiClient();
