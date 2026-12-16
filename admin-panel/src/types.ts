export type RoleName = 'SUPER_ADMIN' | 'ADMIN' | 'MANAGER' | 'EMPLOYEE';

export interface AuthSession {
  access_token: string;
  refresh_token: string;
  user_id: string;
  email: string;
  full_name: string;
  roles: RoleName[];
}

export interface PageResponse<T> {
  content: T[];
  totalElements: number;
  totalPages: number;
  number: number;
  size: number;
}

export interface UserSummary {
  id: string;
  email: string;
  full_name: string;
  active: boolean;
  roles: RoleName[];
  employee_id: string | null;
  employee_code: string | null;
  department: string | null;
  phone_extension: string | null;
  manager_id: string | null;
  manager_name: string | null;
}

export interface CreateUserPayload {
  email: string;
  password: string;
  full_name: string;
  roles: RoleName[];
  employee_code?: string;
  department?: string;
  phone_extension?: string;
  manager_id?: string;
}

export interface UpdateUserPayload {
  full_name?: string;
  active?: boolean;
  roles?: RoleName[];
  employee_code?: string;
  department?: string;
  phone_extension?: string;
  manager_id?: string;
}

export interface EmployeeRecord {
  id: string;
  userId: string | null;
  employeeCode: string;
  fullName: string;
  department: string | null;
  managerId: string | null;
  phoneExtension: string | null;
  status: string;
}

export interface RecordingSummary {
  recording_uuid: string;
  call_uuid: string;
  device_uuid: string;
  device_code: string | null;
  employee_id: string | null;
  employee_name: string | null;
  employee_code: string | null;
  employee_phone: string | null;
  department: string | null;
  phone_number: string | null;
  caller_number: string | null;
  receiver_number: string | null;
  caller_name: string | null;
  receiver_name: string | null;
  direction: string | null;
  call_state: string | null;
  call_start_utc: number | null;
  mime_type: string;
  audio_source_used: string;
  capability_state: string;
  duration_ms: number;
  file_size_bytes: number;
  sha256_checksum: string | null;
  encryption_algorithm: string;
  status: string;
  failure_reason: string | null;
  legal_hold: boolean;
  has_audio_blob: boolean;
  created_at: string | null;
}

export interface RecordingFilter {
  employeeId?: string;
  userId?: string;
  deviceUuid?: string;
  status?: string;
  direction?: string;
  phoneNumber?: string;
  fromUtc?: number;
  toUtc?: number;
  page?: number;
  size?: number;
}

export interface DeviceRecord {
  deviceUuid: string;
  deviceCode: string;
  manufacturer: string;
  model: string;
  androidVersion: string;
  apiLevel: number;
  appVersion: string;
  assignedEmployeeId: string | null;
  deviceStatus: string;
  recordingCapability: string;
  consentAccepted: boolean;
  consentPolicyVersion: string | null;
  enrollmentDateUtc: number | null;
  lastHeartbeatUtc: number | null;
  lastSyncUtc: number | null;
}

export interface CreateEnrollmentTokenPayload {
  device_code: string;
  assigned_employee_id?: string;
  expires_in_minutes: number;
}

export interface EnrollmentTokenResponse {
  enrollment_id: string;
  enrollment_token: string;
  device_code: string;
  expires_at_utc: number;
}

export interface DeviceConfig {
  sync_interval_minutes: number;
  recording_eligibility_policy: string;
  max_local_storage_mb: number;
  local_retention_days: number;
  wifi_only_upload: boolean;
  require_charging_for_upload: boolean;
  device_active: boolean;
  legal_hold_active: boolean;
  caller_notice_required: boolean;
  config_version: string;
}

export interface DashboardSummary {
  total_devices: number;
  active_devices: number;
  inactive_devices: number;
  active_device_rule: string;
  total_calls: number;
  incoming_calls: number;
  outgoing_calls: number;
  completed_calls: number;
  missed_calls: number;
  successful_recordings: number;
  failed_recordings: number;
  pending_uploads: number;
  total_recording_storage_bytes: number;
}

export interface AuditLogRecord {
  id: string;
  actorType: string;
  actorId: string;
  action: string;
  resourceType: string;
  resourceId: string | null;
  correlationId: string | null;
  ipAddress: string | null;
  detailsJson: string | null;
  createdAt: string;
}

export interface StorageDiagnostics {
  storage_mode: string;
  target: string;
  ready: boolean;
  details: string;
  direct_upload_supported: boolean;
  upload_pending_count: number;
  uploading_count: number;
  verified_count: number;
  failed_count: number;
}

export interface BulkDeleteRecordingsResponse {
  deleted_count: number;
  skipped_legal_hold: string[];
  failed_ids: string[];
}

export interface EnrollmentTokenSummary {
  id: string;
  device_code: string;
  assigned_employee_id: string | null;
  assigned_employee_name: string | null;
  expires_at_utc: number;
  used_at_utc: number | null;
  enrolled_device_uuid: string | null;
  status: 'ACTIVE' | 'USED' | 'EXPIRED' | string;
  created_at: string | null;
}

export interface DeleteCountResponse {
  deleted_count: number;
}

