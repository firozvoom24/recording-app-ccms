package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Update
import com.example.data.local.entity.AuditEntity
import com.example.data.local.entity.CallEntity
import com.example.data.local.entity.ConfigurationEntity
import com.example.data.local.entity.DeviceEntity
import com.example.data.local.entity.RecordingEntity
import com.example.data.local.entity.SyncQueueEntity
import kotlinx.coroutines.flow.Flow

data class CallWithRecording(
    @Embedded val call: CallEntity,
    @Relation(
        parentColumn = "call_uuid",
        entityColumn = "call_uuid",
    )
    val recording: RecordingEntity?,
)

@Dao
interface DeviceDao {
    @Query("SELECT * FROM devices LIMIT 1")
    fun observeDevice(): Flow<DeviceEntity?>

    @Query("SELECT * FROM devices LIMIT 1")
    suspend fun getDevice(): DeviceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDevice(device: DeviceEntity)

    @Query(
        "UPDATE devices SET last_heartbeat_utc = :timestampUtc WHERE device_uuid = :deviceUuid",
    )
    suspend fun updateLastHeartbeat(deviceUuid: String, timestampUtc: Long)

    @Query(
        "UPDATE devices SET last_sync_utc = :timestampUtc WHERE device_uuid = :deviceUuid",
    )
    suspend fun updateLastSync(deviceUuid: String, timestampUtc: Long)

    @Query(
        "UPDATE devices SET consent_accepted = :accepted, consent_timestamp_utc = :timestampUtc, consent_policy_version = :version WHERE device_uuid = :deviceUuid",
    )
    suspend fun updateConsent(
        deviceUuid: String,
        accepted: Boolean,
        timestampUtc: Long,
        version: String,
    )
}

@Dao
interface CallDao {
    @Transaction
    @Query("SELECT * FROM calls ORDER BY call_start_utc DESC")
    fun observeCallsWithRecordings(): Flow<List<CallWithRecording>>

    @Query("SELECT * FROM calls WHERE call_uuid = :callUuid LIMIT 1")
    suspend fun getCallByUuid(callUuid: String): CallEntity?

    @Query("SELECT * FROM calls WHERE call_state IN ('RINGING', 'ANSWERED') ORDER BY call_start_utc DESC")
    suspend fun getActiveCalls(): List<CallEntity>

    @Query("SELECT COUNT(*) FROM calls")
    fun observeTotalCallCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM calls")
    suspend fun getTotalCallCount(): Int

    @Query("SELECT COUNT(*) FROM calls WHERE direction = :direction")
    fun observeCallCountByDirection(direction: String): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCall(call: CallEntity)

    @Query("UPDATE calls SET metadata_synced = 1, updated_at_utc = :updatedAtUtc WHERE call_uuid = :callUuid")
    suspend fun markMetadataSynced(callUuid: String, updatedAtUtc: Long)

    @Query("UPDATE calls SET recording_status = :status, updated_at_utc = :updatedAtUtc WHERE call_uuid = :callUuid")
    suspend fun updateRecordingStatus(callUuid: String, status: String, updatedAtUtc: Long)
}

@Dao
interface RecordingDao {
    @Query("SELECT * FROM recordings ORDER BY created_at_utc DESC")
    fun observeAllRecordings(): Flow<List<RecordingEntity>>

    @Query("SELECT * FROM recordings ORDER BY created_at_utc DESC LIMIT 1")
    fun observeLatestRecording(): Flow<RecordingEntity?>

    @Query("SELECT * FROM recordings WHERE recording_uuid = :recordingUuid LIMIT 1")
    suspend fun getRecordingByUuid(recordingUuid: String): RecordingEntity?

    @Query("SELECT * FROM recordings WHERE call_uuid = :callUuid LIMIT 1")
    suspend fun getRecordingByCallUuid(callUuid: String): RecordingEntity?

    @Query("SELECT COUNT(*) FROM recordings")
    suspend fun getTotalRecordingCount(): Int

    @Query("SELECT COUNT(*) FROM recordings WHERE status IN ('COMPLETED', 'UPLOAD_PENDING', 'UPLOADING', 'UPLOADED', 'VERIFIED')")
    fun observeSuccessfulRecordingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM recordings WHERE status IN ('FAILED', 'INTERRUPTED', 'NOT_AVAILABLE')")
    fun observeFailedOrBlockedRecordingCount(): Flow<Int>

    @Query("SELECT COALESCE(SUM(file_size_bytes), 0) FROM recordings WHERE deleted_locally_at_utc IS NULL")
    fun observeLocalStorageBytes(): Flow<Long>

    @Query(
        "SELECT * FROM recordings WHERE server_upload_confirmed = 1 AND server_checksum_confirmed = 1 AND legal_hold = 0 AND deleted_locally_at_utc IS NULL AND uploaded_at_utc IS NOT NULL AND uploaded_at_utc < :cutoffUtc",
    )
    suspend fun getEligibleForLocalPurge(cutoffUtc: Long): List<RecordingEntity>

    @Query(
        "SELECT * FROM recordings WHERE server_upload_confirmed = 0 AND encrypted_file_path IS NOT NULL AND status IN ('UPLOAD_PENDING', 'UPLOADING', 'COMPLETED', 'FAILED') ORDER BY created_at_utc DESC",
    )
    suspend fun getUnconfirmedLocalRecordings(): List<RecordingEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(recording: RecordingEntity): Long

    @Update
    suspend fun updateRecording(recording: RecordingEntity)

    @Query(
        "UPDATE recordings SET status = :status, server_upload_confirmed = :uploadConfirmed, server_checksum_confirmed = :checksumConfirmed, uploaded_at_utc = :uploadedAtUtc WHERE recording_uuid = :recordingUuid",
    )
    suspend fun markUploadResult(
        recordingUuid: String,
        status: String,
        uploadConfirmed: Boolean,
        checksumConfirmed: Boolean,
        uploadedAtUtc: Long?,
    )

    @Query(
        "UPDATE recordings SET deleted_locally_at_utc = :deletedAtUtc, encrypted_file_path = NULL WHERE recording_uuid = :recordingUuid",
    )
    suspend fun markLocallyDeleted(recordingUuid: String, deletedAtUtc: Long)
}

@Dao
interface SyncQueueDao {
    @Query("SELECT COUNT(*) FROM sync_queue WHERE status IN ('PENDING', 'RETRY_SCHEDULED', 'IN_PROGRESS', 'FAILED')")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM sync_queue WHERE status IN ('PENDING', 'RETRY_SCHEDULED', 'IN_PROGRESS', 'FAILED')")
    suspend fun getPendingCount(): Int

    @Query(
        "SELECT * FROM sync_queue WHERE status IN ('PENDING', 'RETRY_SCHEDULED') AND next_retry_utc <= :nowUtc ORDER BY retry_count ASC, created_at_utc DESC",
    )
    suspend fun getDueItems(nowUtc: Long): List<SyncQueueEntity>

    @Query(
        "SELECT * FROM sync_queue WHERE status IN ('PENDING', 'RETRY_SCHEDULED', 'FAILED') ORDER BY retry_count ASC, created_at_utc DESC",
    )
    suspend fun getAllPendingItems(): List<SyncQueueEntity>

    @Query(
        "UPDATE sync_queue SET status = 'RETRY_SCHEDULED', updated_at_utc = :nowUtc WHERE status = 'IN_PROGRESS' AND updated_at_utc < :staleBeforeUtc",
    )
    suspend fun resetStuckInProgress(staleBeforeUtc: Long, nowUtc: Long)

    @Query(
        "SELECT last_error FROM sync_queue WHERE status IN ('PENDING', 'RETRY_SCHEDULED', 'IN_PROGRESS', 'FAILED') AND last_error IS NOT NULL ORDER BY updated_at_utc DESC LIMIT 1",
    )
    fun observeLatestSyncError(): Flow<String?>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueueIfAbsent(item: SyncQueueEntity): Long

    @Query(
        "UPDATE sync_queue SET status = 'PENDING', next_retry_utc = :nowUtc, updated_at_utc = :nowUtc WHERE entity_type = :entityType AND entity_uuid = :entityUuid AND status = 'COMPLETED'",
    )
    suspend fun requeueIfCompleted(entityType: String, entityUuid: String, nowUtc: Long): Int

    @Query(
        "UPDATE sync_queue SET status = :status, retry_count = :retryCount, next_retry_utc = :nextRetryUtc, last_error = :lastError, updated_at_utc = :updatedAtUtc WHERE queue_id = :queueId",
    )
    suspend fun updateStatus(
        queueId: Long,
        status: String,
        retryCount: Int,
        nextRetryUtc: Long,
        lastError: String?,
        updatedAtUtc: Long,
    )

    @Query("DELETE FROM sync_queue WHERE status = 'COMPLETED' AND updated_at_utc < :olderThanUtc")
    suspend fun pruneCompleted(olderThanUtc: Long)
}

@Dao
interface ConfigurationDao {
    @Query("SELECT * FROM configurations WHERE config_key = 'default' LIMIT 1")
    fun observeConfig(): Flow<ConfigurationEntity?>

    @Query("SELECT * FROM configurations WHERE config_key = 'default' LIMIT 1")
    suspend fun getConfig(): ConfigurationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConfig(config: ConfigurationEntity)
}

@Dao
interface AuditDao {
    @Query("SELECT * FROM audit_logs ORDER BY timestamp_utc DESC LIMIT 200")
    fun observeRecentAudits(): Flow<List<AuditEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAudit(audit: AuditEntity)
}

@Dao
interface TransactionalCallDao {
    @Transaction
    suspend fun persistCallAndRecordingAtomically(
        callDao: CallDao,
        recordingDao: RecordingDao,
        syncQueueDao: SyncQueueDao,
        call: CallEntity,
        recording: RecordingEntity?,
        queueItems: List<SyncQueueEntity>,
    ) {
        callDao.upsertCall(call)
        if (recording != null) {
            val insertedId = recordingDao.insertIfAbsent(recording)
            if (insertedId == -1L) {
                recordingDao.updateRecording(recording)
            }
        }
        queueItems.forEach { item ->
            syncQueueDao.enqueueIfAbsent(item)
        }
    }
}
