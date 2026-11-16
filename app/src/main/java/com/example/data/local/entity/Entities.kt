package com.example.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class CallDirection {
    INCOMING,
    OUTGOING,
}

enum class CallState {
    RINGING,
    ANSWERED,
    COMPLETED,
    MISSED,
    REJECTED,
    INTERRUPTED,
}

enum class RecordingStatus {
    NOT_AVAILABLE,
    PENDING,
    RECORDING,
    COMPLETED,
    FAILED,
    INTERRUPTED,
    UPLOAD_PENDING,
    UPLOADING,
    UPLOADED,
    VERIFIED,
}

enum class SyncEntityType {
    CALL_METADATA,
    RECORDING_BLOB,
    HEARTBEAT,
}

enum class SyncStatus {
    PENDING,
    IN_PROGRESS,
    COMPLETED,
    FAILED,
    RETRY_SCHEDULED,
}

enum class RecordingEligibilityPolicy {
    ALL_ELIGIBLE,
    INCOMING_ONLY,
    OUTGOING_ONLY,
    DISABLED,
}

@Entity(
    tableName = "devices",
    indices = [
        Index(value = ["device_code"], unique = true),
    ],
)
data class DeviceEntity(
    @PrimaryKey
    @ColumnInfo(name = "device_uuid")
    val deviceUuid: String,
    @ColumnInfo(name = "device_code")
    val deviceCode: String,
    val manufacturer: String,
    val model: String,
    @ColumnInfo(name = "android_version")
    val androidVersion: String,
    @ColumnInfo(name = "api_level")
    val apiLevel: Int,
    @ColumnInfo(name = "app_version")
    val appVersion: String,
    @ColumnInfo(name = "assigned_employee_id")
    val assignedEmployeeId: String?,
    @ColumnInfo(name = "assigned_employee_name")
    val assignedEmployeeName: String?,
    @ColumnInfo(name = "enrollment_date_utc")
    val enrollmentDateUtc: Long?,
    @ColumnInfo(name = "last_heartbeat_utc")
    val lastHeartbeatUtc: Long?,
    @ColumnInfo(name = "last_sync_utc")
    val lastSyncUtc: Long?,
    @ColumnInfo(name = "device_status")
    val deviceStatus: String,
    @ColumnInfo(name = "is_enrolled")
    val isEnrolled: Boolean,
    @ColumnInfo(name = "consent_accepted")
    val consentAccepted: Boolean,
    @ColumnInfo(name = "consent_timestamp_utc")
    val consentTimestampUtc: Long?,
    @ColumnInfo(name = "consent_policy_version")
    val consentPolicyVersion: String?,
)

@Entity(
    tableName = "calls",
    foreignKeys = [
        ForeignKey(
            entity = DeviceEntity::class,
            parentColumns = ["device_uuid"],
            childColumns = ["device_uuid"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["device_uuid"]),
        Index(value = ["call_start_utc"]),
        Index(value = ["call_state"]),
        Index(value = ["recording_status"]),
    ],
)
data class CallEntity(
    @PrimaryKey
    @ColumnInfo(name = "call_uuid")
    val callUuid: String,
    @ColumnInfo(name = "device_uuid")
    val deviceUuid: String,
    @ColumnInfo(name = "phone_number")
    val phoneNumber: String?,
    @ColumnInfo(name = "caller_number")
    val callerNumber: String? = null,
    @ColumnInfo(name = "receiver_number")
    val receiverNumber: String? = null,
    @ColumnInfo(name = "caller_name")
    val callerName: String? = null,
    @ColumnInfo(name = "receiver_name")
    val receiverName: String? = null,
    val direction: String,
    @ColumnInfo(name = "call_state")
    val callState: String,
    @ColumnInfo(name = "call_start_utc")
    val callStartUtc: Long,
    @ColumnInfo(name = "call_answer_utc")
    val callAnswerUtc: Long?,
    @ColumnInfo(name = "call_end_utc")
    val callEndUtc: Long?,
    @ColumnInfo(name = "ring_duration_ms")
    val ringDurationMs: Long,
    @ColumnInfo(name = "connected_duration_ms")
    val connectedDurationMs: Long,
    @ColumnInfo(name = "sim_slot_index")
    val simSlotIndex: Int?,
    @ColumnInfo(name = "recording_status")
    val recordingStatus: String,
    @ColumnInfo(name = "recording_uuid")
    val recordingUuid: String?,
    @ColumnInfo(name = "metadata_synced")
    val metadataSynced: Boolean,
    @ColumnInfo(name = "created_at_utc")
    val createdAtUtc: Long,
    @ColumnInfo(name = "updated_at_utc")
    val updatedAtUtc: Long,
)

@Entity(
    tableName = "recordings",
    foreignKeys = [
        ForeignKey(
            entity = CallEntity::class,
            parentColumns = ["call_uuid"],
            childColumns = ["call_uuid"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["call_uuid"], unique = true),
        Index(value = ["status"]),
        Index(value = ["created_at_utc"]),
    ],
)
data class RecordingEntity(
    @PrimaryKey
    @ColumnInfo(name = "recording_uuid")
    val recordingUuid: String,
    @ColumnInfo(name = "call_uuid")
    val callUuid: String,
    @ColumnInfo(name = "encrypted_file_path")
    val encryptedFilePath: String?,
    @ColumnInfo(name = "storage_year_month")
    val storageYearMonth: String,
    @ColumnInfo(name = "mime_type")
    val mimeType: String,
    @ColumnInfo(name = "audio_source_used")
    val audioSourceUsed: String,
    @ColumnInfo(name = "capability_state")
    val capabilityState: String,
    @ColumnInfo(name = "duration_ms")
    val durationMs: Long,
    @ColumnInfo(name = "file_size_bytes")
    val fileSizeBytes: Long,
    @ColumnInfo(name = "sha256_checksum")
    val sha256Checksum: String?,
    @ColumnInfo(name = "encryption_algorithm")
    val encryptionAlgorithm: String,
    @ColumnInfo(name = "key_alias")
    val keyAlias: String,
    val status: String,
    @ColumnInfo(name = "failure_reason")
    val failureReason: String?,
    @ColumnInfo(name = "server_upload_confirmed")
    val serverUploadConfirmed: Boolean,
    @ColumnInfo(name = "server_checksum_confirmed")
    val serverChecksumConfirmed: Boolean,
    @ColumnInfo(name = "legal_hold")
    val legalHold: Boolean,
    @ColumnInfo(name = "created_at_utc")
    val createdAtUtc: Long,
    @ColumnInfo(name = "uploaded_at_utc")
    val uploadedAtUtc: Long?,
    @ColumnInfo(name = "deleted_locally_at_utc")
    val deletedLocallyAtUtc: Long?,
)

@Entity(
    tableName = "sync_queue",
    indices = [
        Index(value = ["entity_type", "entity_uuid"], unique = true),
        Index(value = ["status", "next_retry_utc"]),
    ],
)
data class SyncQueueEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "queue_id")
    val queueId: Long = 0,
    @ColumnInfo(name = "entity_type")
    val entityType: String,
    @ColumnInfo(name = "entity_uuid")
    val entityUuid: String,
    val status: String,
    @ColumnInfo(name = "retry_count")
    val retryCount: Int,
    @ColumnInfo(name = "next_retry_utc")
    val nextRetryUtc: Long,
    @ColumnInfo(name = "last_error")
    val lastError: String?,
    @ColumnInfo(name = "created_at_utc")
    val createdAtUtc: Long,
    @ColumnInfo(name = "updated_at_utc")
    val updatedAtUtc: Long,
)

@Entity(tableName = "configurations")
data class ConfigurationEntity(
    @PrimaryKey
    @ColumnInfo(name = "config_key")
    val configKey: String = "default",
    @ColumnInfo(name = "sync_interval_minutes")
    val syncIntervalMinutes: Int,
    @ColumnInfo(name = "recording_eligibility_policy")
    val recordingEligibilityPolicy: String,
    @ColumnInfo(name = "max_local_storage_mb")
    val maxLocalStorageMb: Int,
    @ColumnInfo(name = "local_retention_days")
    val localRetentionDays: Int,
    @ColumnInfo(name = "wifi_only_upload")
    val wifiOnlyUpload: Boolean,
    @ColumnInfo(name = "require_charging_for_upload")
    val requireChargingForUpload: Boolean,
    @ColumnInfo(name = "device_active")
    val deviceActive: Boolean,
    @ColumnInfo(name = "legal_hold_active")
    val legalHoldActive: Boolean,
    @ColumnInfo(name = "caller_notice_required")
    val callerNoticeRequired: Boolean,
    @ColumnInfo(name = "config_version")
    val configVersion: String,
    @ColumnInfo(name = "updated_at_utc")
    val updatedAtUtc: Long,
)

@Entity(
    tableName = "audit_logs",
    indices = [
        Index(value = ["timestamp_utc"]),
        Index(value = ["event_type"]),
    ],
)
data class AuditEntity(
    @PrimaryKey
    @ColumnInfo(name = "audit_id")
    val auditId: String,
    @ColumnInfo(name = "event_type")
    val eventType: String,
    val actor: String,
    @ColumnInfo(name = "subject_uuid")
    val subjectUuid: String?,
    val details: String,
    @ColumnInfo(name = "timestamp_utc")
    val timestampUtc: Long,
    val synced: Boolean,
)
