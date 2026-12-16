package com.ccms.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

public final class ApiDtos {
    private ApiDtos() {}

    public record LoginRequest(
        @NotBlank @Email String email,
        @NotBlank String password
    ) {}

    public record AuthTokenResponse(
        @JsonProperty("access_token") String accessToken,
        @JsonProperty("refresh_token") String refreshToken,
        @JsonProperty("user_id") String userId,
        String email,
        @JsonProperty("full_name") String fullName,
        List<String> roles
    ) {}

    public record RefreshRequest(
        @NotBlank @JsonProperty("refresh_token") String refreshToken
    ) {}

    public record RefreshResponse(
        @JsonProperty("access_token") String accessToken,
        @JsonProperty("refresh_token") String refreshToken
    ) {}

    public record CreateEnrollmentTokenRequest(
        @NotBlank @JsonProperty("device_code") String deviceCode,
        @JsonProperty("assigned_employee_id") String assignedEmployeeId,
        @JsonProperty("expires_in_minutes") Integer expiresInMinutes
    ) {}

    public record CreateEnrollmentTokenResponse(
        @JsonProperty("enrollment_id") String enrollmentId,
        @JsonProperty("enrollment_token") String enrollmentToken,
        @JsonProperty("device_code") String deviceCode,
        @JsonProperty("expires_at_utc") long expiresAtUtc
    ) {}

    public record EnrollDeviceRequest(
        @NotBlank @JsonProperty("enrollment_token") String enrollmentToken,
        @NotBlank @JsonProperty("device_uuid") String deviceUuid,
        @NotBlank @JsonProperty("device_code") String deviceCode,
        @NotBlank String manufacturer,
        @NotBlank String model,
        @NotBlank @JsonProperty("android_version") String androidVersion,
        @NotNull @JsonProperty("api_level") Integer apiLevel,
        @NotBlank @JsonProperty("app_version") String appVersion,
        @JsonProperty("consent_accepted") boolean consentAccepted,
        @JsonProperty("consent_policy_version") String consentPolicyVersion
    ) {}

    public record EnrollDeviceResponse(
        @JsonProperty("device_uuid") String deviceUuid,
        @JsonProperty("device_code") String deviceCode,
        @JsonProperty("access_token") String accessToken,
        @JsonProperty("refresh_token") String refreshToken,
        @JsonProperty("assigned_employee_id") String assignedEmployeeId,
        @JsonProperty("assigned_employee_name") String assignedEmployeeName,
        @JsonProperty("device_status") String deviceStatus,
        @JsonProperty("enrolled_at_utc") String enrolledAtUtc
    ) {}

    public record DeviceHeartbeatRequest(
        @NotBlank @JsonProperty("device_uuid") String deviceUuid,
        @JsonProperty("battery_level") int batteryLevel,
        @NotBlank @JsonProperty("network_type") String networkType,
        @JsonProperty("available_storage_bytes") long availableStorageBytes,
        @NotBlank @JsonProperty("app_version") String appVersion,
        @NotBlank @JsonProperty("android_version") String androidVersion,
        @NotBlank @JsonProperty("recording_capability") String recordingCapability,
        @JsonProperty("pending_upload_count") int pendingUploadCount,
        @JsonProperty("last_successful_sync_utc") Long lastSuccessfulSyncUtc,
        @JsonProperty("timestamp_utc") long timestampUtc
    ) {}

    public record DeviceHeartbeatResponse(
        String status,
        @JsonProperty("device_status") String deviceStatus,
        @JsonProperty("server_time_utc") long serverTimeUtc,
        @JsonProperty("config_version") String configVersion,
        @JsonProperty("assigned_employee_id") String assignedEmployeeId,
        @JsonProperty("assigned_employee_name") String assignedEmployeeName,
        @JsonProperty("recording_eligible") boolean recordingEligible
    ) {}

    public record DeviceConfigDto(
        @JsonProperty("sync_interval_minutes") int syncIntervalMinutes,
        @JsonProperty("recording_eligibility_policy") String recordingEligibilityPolicy,
        @JsonProperty("max_local_storage_mb") int maxLocalStorageMb,
        @JsonProperty("local_retention_days") int localRetentionDays,
        @JsonProperty("wifi_only_upload") boolean wifiOnlyUpload,
        @JsonProperty("require_charging_for_upload") boolean requireChargingForUpload,
        @JsonProperty("device_active") boolean deviceActive,
        @JsonProperty("legal_hold_active") boolean legalHoldActive,
        @JsonProperty("caller_notice_required") boolean callerNoticeRequired,
        @JsonProperty("config_version") String configVersion
    ) {}

    public record DeviceStatusPatchRequest(
        @NotBlank @JsonProperty("device_status") String deviceStatus
    ) {}

    public record ReassignDeviceRequest(
        @JsonProperty("assigned_employee_id") String assignedEmployeeId
    ) {}

    public record ReissueDeviceTokenRequest(
        @JsonProperty("assigned_employee_id") String assignedEmployeeId,
        @JsonProperty("expires_in_minutes") Integer expiresInMinutes
    ) {}

    public record EmployeeRequest(
        @NotBlank @JsonProperty("employee_code") String employeeCode,
        @NotBlank @JsonProperty("full_name") String fullName,
        String department,
        @JsonProperty("manager_id") String managerId,
        @JsonProperty("phone_extension") String phoneExtension,
        @JsonProperty("user_id") String userId,
        String status
    ) {}

    public record CreateCallRequest(
        @NotBlank @JsonProperty("call_uuid") String callUuid,
        @NotBlank @JsonProperty("device_uuid") String deviceUuid,
        @JsonProperty("phone_number") String phoneNumber,
        @JsonProperty("caller_number") String callerNumber,
        @JsonProperty("receiver_number") String receiverNumber,
        @JsonProperty("caller_name") String callerName,
        @JsonProperty("receiver_name") String receiverName,
        @NotBlank String direction,
        @NotBlank @JsonProperty("call_state") String callState,
        @JsonProperty("call_start_utc") long callStartUtc,
        @JsonProperty("call_answer_utc") Long callAnswerUtc,
        @JsonProperty("call_end_utc") Long callEndUtc,
        @JsonProperty("ring_duration_ms") long ringDurationMs,
        @JsonProperty("connected_duration_ms") long connectedDurationMs,
        @JsonProperty("sim_slot_index") Integer simSlotIndex,
        @NotBlank @JsonProperty("recording_status") String recordingStatus,
        @JsonProperty("recording_uuid") String recordingUuid
    ) {}

    public record CreateCallResponse(
        @JsonProperty("call_uuid") String callUuid,
        String status
    ) {}

    public record InitiateRecordingRequest(
        @NotBlank @JsonProperty("recording_uuid") String recordingUuid,
        @NotBlank @JsonProperty("call_uuid") String callUuid,
        @NotBlank @JsonProperty("device_uuid") String deviceUuid,
        @NotBlank @JsonProperty("mime_type") String mimeType,
        @NotBlank @JsonProperty("audio_source_used") String audioSourceUsed,
        @NotBlank @JsonProperty("capability_state") String capabilityState,
        @JsonProperty("duration_ms") long durationMs,
        @JsonProperty("file_size_bytes") long fileSizeBytes,
        @JsonProperty("sha256_checksum") String sha256Checksum,
        @NotBlank @JsonProperty("encryption_algorithm") String encryptionAlgorithm,
        @NotBlank String status,
        @JsonProperty("failure_reason") String failureReason
    ) {}

    public record InitiateRecordingResponse(
        @JsonProperty("recording_uuid") String recordingUuid,
        String status
    ) {}

    public record UploadAuthorizeRequest(
        @JsonProperty("file_size_bytes") long fileSizeBytes,
        @NotBlank @JsonProperty("sha256_checksum") String sha256Checksum,
        @JsonProperty("content_type") String contentType
    ) {}

    public record UploadAuthorizeResponse(
        @JsonProperty("recording_uuid") String recordingUuid,
        @JsonProperty("upload_url") String uploadUrl,
        @JsonProperty("blob_path") String blobPath,
        @JsonProperty("expires_at_utc") long expiresAtUtc
    ) {}

    public record CompleteUploadRequest(
        @NotBlank @JsonProperty("sha256_checksum") String sha256Checksum,
        @JsonProperty("file_size_bytes") long fileSizeBytes,
        @JsonProperty("blob_path") String blobPath
    ) {}

    public record CompleteUploadResponse(
        @JsonProperty("recording_uuid") String recordingUuid,
        String status,
        @JsonProperty("checksum_verified") boolean checksumVerified,
        @JsonProperty("legal_hold") boolean legalHold
    ) {}

    public record DashboardSummaryDto(
        @JsonProperty("total_devices") long totalDevices,
        @JsonProperty("active_devices") long activeDevices,
        @JsonProperty("inactive_devices") long inactiveDevices,
        @JsonProperty("active_device_rule") String activeDeviceRule,
        @JsonProperty("total_calls") long totalCalls,
        @JsonProperty("incoming_calls") long incomingCalls,
        @JsonProperty("outgoing_calls") long outgoingCalls,
        @JsonProperty("completed_calls") long completedCalls,
        @JsonProperty("missed_calls") long missedCalls,
        @JsonProperty("successful_recordings") long successfulRecordings,
        @JsonProperty("failed_recordings") long failedRecordings,
        @JsonProperty("pending_uploads") long pendingUploads,
        @JsonProperty("total_recording_storage_bytes") long totalRecordingStorageBytes
    ) {}

    public record CreateUserRequest(
        @NotBlank @Email String email,
        @NotBlank String password,
        @NotBlank @JsonProperty("full_name") String fullName,
        List<String> roles,
        @JsonProperty("employee_code") String employeeCode,
        String department,
        @JsonProperty("phone_extension") String phoneExtension,
        @JsonProperty("manager_id") String managerId
    ) {}

    public record UpdateUserRequest(
        @JsonProperty("full_name") String fullName,
        Boolean active,
        List<String> roles,
        @JsonProperty("employee_code") String employeeCode,
        String department,
        @JsonProperty("phone_extension") String phoneExtension,
        @JsonProperty("manager_id") String managerId
    ) {}

    public record UserSummaryDto(
        String id,
        String email,
        @JsonProperty("full_name") String fullName,
        boolean active,
        List<String> roles,
        @JsonProperty("employee_id") String employeeId,
        @JsonProperty("employee_code") String employeeCode,
        String department,
        @JsonProperty("phone_extension") String phoneExtension,
        @JsonProperty("manager_id") String managerId,
        @JsonProperty("manager_name") String managerName
    ) {}

    public record ChangePasswordRequest(
        @NotBlank @JsonProperty("current_password") String currentPassword,
        @NotBlank @JsonProperty("new_password") String newPassword
    ) {}

    public record RecordingSummaryDto(
        @JsonProperty("recording_uuid") String recordingUuid,
        @JsonProperty("call_uuid") String callUuid,
        @JsonProperty("device_uuid") String deviceUuid,
        @JsonProperty("device_code") String deviceCode,
        @JsonProperty("employee_id") String employeeId,
        @JsonProperty("employee_name") String employeeName,
        @JsonProperty("employee_code") String employeeCode,
        @JsonProperty("employee_phone") String employeePhone,
        String department,
        @JsonProperty("phone_number") String phoneNumber,
        @JsonProperty("caller_number") String callerNumber,
        @JsonProperty("receiver_number") String receiverNumber,
        @JsonProperty("caller_name") String callerName,
        @JsonProperty("receiver_name") String receiverName,
        String direction,
        @JsonProperty("call_state") String callState,
        @JsonProperty("call_start_utc") Long callStartUtc,
        @JsonProperty("mime_type") String mimeType,
        @JsonProperty("audio_source_used") String audioSourceUsed,
        @JsonProperty("capability_state") String capabilityState,
        @JsonProperty("duration_ms") long durationMs,
        @JsonProperty("file_size_bytes") long fileSizeBytes,
        @JsonProperty("sha256_checksum") String sha256Checksum,
        @JsonProperty("encryption_algorithm") String encryptionAlgorithm,
        String status,
        @JsonProperty("failure_reason") String failureReason,
        @JsonProperty("legal_hold") boolean legalHold,
        @JsonProperty("has_audio_blob") boolean hasAudioBlob,
        @JsonProperty("created_at") String createdAt
    ) {}

    public record BulkDeleteRecordingsRequest(
        @NotEmpty @JsonProperty("recording_uuids") List<String> recordingUuids
    ) {}

    public record BulkDeleteRecordingsResponse(
        @JsonProperty("deleted_count") int deletedCount,
        @JsonProperty("skipped_legal_hold") List<String> skippedLegalHold,
        @JsonProperty("failed_ids") List<String> failedIds
    ) {}

    public record EnrollmentTokenSummaryDto(
        String id,
        @JsonProperty("device_code") String deviceCode,
        @JsonProperty("assigned_employee_id") String assignedEmployeeId,
        @JsonProperty("assigned_employee_name") String assignedEmployeeName,
        @JsonProperty("expires_at_utc") long expiresAtUtc,
        @JsonProperty("used_at_utc") Long usedAtUtc,
        @JsonProperty("enrolled_device_uuid") String enrolledDeviceUuid,
        String status,
        @JsonProperty("created_at") String createdAt
    ) {}

    public record BulkDeleteDevicesRequest(
        @NotEmpty @JsonProperty("device_uuids") List<String> deviceUuids
    ) {}

    public record DeleteCountResponse(
        @JsonProperty("deleted_count") int deletedCount
    ) {}
}
