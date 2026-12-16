package com.example.network

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class EnrollDeviceRequest(
    @Json(name = "enrollment_token") val enrollmentToken: String,
    @Json(name = "device_uuid") val deviceUuid: String,
    @Json(name = "device_code") val deviceCode: String,
    val manufacturer: String,
    val model: String,
    @Json(name = "android_version") val androidVersion: String,
    @Json(name = "api_level") val apiLevel: Int,
    @Json(name = "app_version") val appVersion: String,
    @Json(name = "consent_accepted") val consentAccepted: Boolean,
    @Json(name = "consent_policy_version") val consentPolicyVersion: String,
)

@JsonClass(generateAdapter = true)
data class EnrollDeviceResponse(
    @Json(name = "device_uuid") val deviceUuid: String,
    @Json(name = "device_code") val deviceCode: String,
    @Json(name = "access_token") val accessToken: String,
    @Json(name = "refresh_token") val refreshToken: String,
    @Json(name = "assigned_employee_id") val assignedEmployeeId: String? = null,
    @Json(name = "assigned_employee_name") val assignedEmployeeName: String? = null,
    @Json(name = "device_status") val deviceStatus: String = "ACTIVE",
    @Json(name = "enrolled_at_utc") val enrolledAtUtc: String? = null,
)

@JsonClass(generateAdapter = true)
data class RefreshTokenRequest(
    @Json(name = "refresh_token") val refreshToken: String,
)

@JsonClass(generateAdapter = true)
data class RefreshTokenResponse(
    @Json(name = "access_token") val accessToken: String,
    @Json(name = "refresh_token") val refreshToken: String? = null,
)

@JsonClass(generateAdapter = true)
data class DeviceHeartbeatRequest(
    @Json(name = "device_uuid") val deviceUuid: String,
    @Json(name = "battery_level") val batteryLevel: Int,
    @Json(name = "network_type") val networkType: String,
    @Json(name = "available_storage_bytes") val availableStorageBytes: Long,
    @Json(name = "app_version") val appVersion: String,
    @Json(name = "android_version") val androidVersion: String,
    @Json(name = "recording_capability") val recordingCapability: String,
    @Json(name = "pending_upload_count") val pendingUploadCount: Int,
    @Json(name = "last_successful_sync_utc") val lastSuccessfulSyncUtc: Long?,
    @Json(name = "timestamp_utc") val timestampUtc: Long,
)

@JsonClass(generateAdapter = true)
data class DeviceHeartbeatResponse(
    val status: String,
    @Json(name = "device_status") val deviceStatus: String = "ACTIVE",
    @Json(name = "server_time_utc") val serverTimeUtc: Long? = null,
    @Json(name = "config_version") val configVersion: String? = null,
    @Json(name = "assigned_employee_id") val assignedEmployeeId: String? = null,
    @Json(name = "assigned_employee_name") val assignedEmployeeName: String? = null,
    @Json(name = "recording_eligible") val recordingEligible: Boolean? = null,
)

@JsonClass(generateAdapter = true)
data class DeviceConfigResponse(
    @Json(name = "sync_interval_minutes") val syncIntervalMinutes: Int,
    @Json(name = "recording_eligibility_policy") val recordingEligibilityPolicy: String,
    @Json(name = "max_local_storage_mb") val maxLocalStorageMb: Int,
    @Json(name = "local_retention_days") val localRetentionDays: Int,
    @Json(name = "wifi_only_upload") val wifiOnlyUpload: Boolean,
    @Json(name = "require_charging_for_upload") val requireChargingForUpload: Boolean = false,
    @Json(name = "device_active") val deviceActive: Boolean,
    @Json(name = "legal_hold_active") val legalHoldActive: Boolean = false,
    @Json(name = "caller_notice_required") val callerNoticeRequired: Boolean = true,
    @Json(name = "config_version") val configVersion: String,
)

@JsonClass(generateAdapter = true)
data class CreateCallRequest(
    @Json(name = "call_uuid") val callUuid: String,
    @Json(name = "device_uuid") val deviceUuid: String,
    @Json(name = "phone_number") val phoneNumber: String?,
    @Json(name = "caller_number") val callerNumber: String? = null,
    @Json(name = "receiver_number") val receiverNumber: String? = null,
    @Json(name = "caller_name") val callerName: String? = null,
    @Json(name = "receiver_name") val receiverName: String? = null,
    val direction: String,
    @Json(name = "call_state") val callState: String,
    @Json(name = "call_start_utc") val callStartUtc: Long,
    @Json(name = "call_answer_utc") val callAnswerUtc: Long?,
    @Json(name = "call_end_utc") val callEndUtc: Long?,
    @Json(name = "ring_duration_ms") val ringDurationMs: Long,
    @Json(name = "connected_duration_ms") val connectedDurationMs: Long,
    @Json(name = "sim_slot_index") val simSlotIndex: Int?,
    @Json(name = "recording_status") val recordingStatus: String,
    @Json(name = "recording_uuid") val recordingUuid: String?,
)

@JsonClass(generateAdapter = true)
data class CreateCallResponse(
    @Json(name = "call_uuid") val callUuid: String,
    val status: String,
)

@JsonClass(generateAdapter = true)
data class InitiateRecordingRequest(
    @Json(name = "recording_uuid") val recordingUuid: String,
    @Json(name = "call_uuid") val callUuid: String,
    @Json(name = "device_uuid") val deviceUuid: String,
    @Json(name = "mime_type") val mimeType: String,
    @Json(name = "audio_source_used") val audioSourceUsed: String,
    @Json(name = "capability_state") val capabilityState: String,
    @Json(name = "duration_ms") val durationMs: Long,
    @Json(name = "file_size_bytes") val fileSizeBytes: Long,
    @Json(name = "sha256_checksum") val sha256Checksum: String?,
    @Json(name = "encryption_algorithm") val encryptionAlgorithm: String,
    val status: String,
    @Json(name = "failure_reason") val failureReason: String?,
)

@JsonClass(generateAdapter = true)
data class InitiateRecordingResponse(
    @Json(name = "recording_uuid") val recordingUuid: String,
    val status: String,
)

@JsonClass(generateAdapter = true)
data class UploadAuthorizeRequest(
    @Json(name = "file_size_bytes") val fileSizeBytes: Long,
    @Json(name = "sha256_checksum") val sha256Checksum: String,
    @Json(name = "content_type") val contentType: String = "application/octet-stream",
)

@JsonClass(generateAdapter = true)
data class UploadAuthorizeResponse(
    @Json(name = "recording_uuid") val recordingUuid: String,
    @Json(name = "upload_url") val uploadUrl: String,
    @Json(name = "blob_path") val blobPath: String,
    @Json(name = "expires_at_utc") val expiresAtUtc: Long,
)

@JsonClass(generateAdapter = true)
data class CompleteRecordingUploadRequest(
    @Json(name = "sha256_checksum") val sha256Checksum: String,
    @Json(name = "file_size_bytes") val fileSizeBytes: Long,
    @Json(name = "blob_path") val blobPath: String?,
)

@JsonClass(generateAdapter = true)
data class CompleteRecordingUploadResponse(
    @Json(name = "recording_uuid") val recordingUuid: String,
    val status: String,
    @Json(name = "checksum_verified") val checksumVerified: Boolean,
    @Json(name = "legal_hold") val legalHold: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class UploadHealthResponse(
    @Json(name = "storage_mode") val storageMode: String,
    val target: String,
    val ready: Boolean,
    val details: String,
    @Json(name = "direct_upload_supported") val directUploadSupported: Boolean = false,
)

