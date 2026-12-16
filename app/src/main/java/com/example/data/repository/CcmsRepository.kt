package com.example.data.repository

import android.os.Build
import com.example.data.local.CcmsDatabase
import com.example.data.local.dao.CallWithRecording
import com.example.data.local.entity.AuditEntity
import com.example.data.local.entity.CallEntity
import com.example.data.local.entity.CallState
import com.example.data.local.entity.ConfigurationEntity
import com.example.data.local.entity.DeviceEntity
import com.example.data.local.entity.RecordingEligibilityPolicy
import com.example.data.local.entity.RecordingEntity
import com.example.data.local.entity.RecordingStatus
import com.example.data.local.entity.SyncEntityType
import com.example.data.local.entity.SyncQueueEntity
import com.example.data.local.entity.SyncStatus
import com.example.network.BackendConfig
import com.example.network.CcmsApiService
import com.example.network.CompleteRecordingUploadRequest
import com.example.network.CompleteRecordingUploadResponse
import com.example.network.CreateCallRequest
import com.example.network.DeviceHeartbeatRequest
import com.example.network.DeviceHealthCollector
import com.example.network.DeviceHealthSnapshot
import com.example.network.EnrollDeviceRequest
import com.example.network.InitiateRecordingRequest
import com.example.network.LocalBlobUploader
import com.example.network.UploadAuthorizeRequest
import com.example.recording.DeviceCompatibilityInspector
import com.example.recording.DeviceCompatibilityReport
import com.example.recording.RecordingCapabilityState
import com.example.recording.RecordingStartResult
import com.example.recording.RecordingStopResult
import com.example.security.EncryptedAudioStorage
import com.example.security.TokenManager
import com.example.telephony.ActiveCallContext
import com.example.telephony.CompletedCallOutcome
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import retrofit2.HttpException
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

data class DashboardMetrics(
    val totalCalls: Int = 0,
    val incomingCalls: Int = 0,
    val outgoingCalls: Int = 0,
    val successfulRecordings: Int = 0,
    val failedOrBlockedRecordings: Int = 0,
    val pendingUploads: Int = 0,
    val localStorageBytes: Long = 0L,
)

class CcmsRepository(
    private val database: CcmsDatabase,
    private val tokenManager: TokenManager,
    private val apiService: CcmsApiService,
    private val blobUploader: LocalBlobUploader,
    private val encryptedAudioStorage: EncryptedAudioStorage,
    private val healthCollector: DeviceHealthCollector,
    private val compatibilityInspector: DeviceCompatibilityInspector,
) {
    private val deviceDao = database.deviceDao()
    private val callDao = database.callDao()
    private val recordingDao = database.recordingDao()
    private val syncQueueDao = database.syncQueueDao()
    private val configDao = database.configurationDao()
    private val auditDao = database.auditDao()
    private val txCallDao = database.transactionalCallDao()
    private val syncMutex = Mutex()

    val deviceFlow: Flow<DeviceEntity?> = deviceDao.observeDevice()
    val callsWithRecordingsFlow: Flow<List<CallWithRecording>> = callDao.observeCallsWithRecordings()
    val configFlow: Flow<ConfigurationEntity?> = configDao.observeConfig()
    val recentAuditsFlow: Flow<List<AuditEntity>> = auditDao.observeRecentAudits()

    val totalCallsFlow: Flow<Int> = callDao.observeTotalCallCount()
    val incomingCallsFlow: Flow<Int> = callDao.observeCallCountByDirection("INCOMING")
    val outgoingCallsFlow: Flow<Int> = callDao.observeCallCountByDirection("OUTGOING")
    val successfulRecordingsFlow: Flow<Int> = recordingDao.observeSuccessfulRecordingCount()
    val failedOrBlockedFlow: Flow<Int> = recordingDao.observeFailedOrBlockedRecordingCount()
    val pendingUploadsFlow: Flow<Int> = syncQueueDao.observePendingCount()
    val localStorageBytesFlow: Flow<Long> = recordingDao.observeLocalStorageBytes()
    val latestSyncErrorFlow: Flow<String?> = syncQueueDao.observeLatestSyncError()
    val latestRecordingFailureFlow: Flow<String?> = recordingDao.observeLatestRecording().map { rec ->
        if (rec != null && rec.status == RecordingStatus.FAILED.name && !rec.failureReason.isNullOrBlank()) {
            rec.failureReason
        } else {
            null
        }
    }

    suspend fun hasPendingSyncItems(): Boolean =
        syncQueueDao.getPendingCount() > 0 || recordingDao.getUnconfirmedLocalRecordings().isNotEmpty()

    suspend fun ensureInitialized() {
        val now = System.currentTimeMillis()
        if (deviceDao.getDevice() == null) {
            val deviceUuid = tokenManager.getDeviceUuid() ?: UUID.randomUUID().toString()
            val shortCode = "DEV-${deviceUuid.take(8).uppercase(Locale.US)}"
            deviceDao.upsertDevice(
                DeviceEntity(
                    deviceUuid = deviceUuid,
                    deviceCode = shortCode,
                    manufacturer = Build.MANUFACTURER,
                    model = Build.MODEL,
                    androidVersion = Build.VERSION.RELEASE ?: "unknown",
                    apiLevel = Build.VERSION.SDK_INT,
                    appVersion = healthCollector.readAppVersion(),
                    assignedEmployeeId = null,
                    assignedEmployeeName = null,
                    enrollmentDateUtc = null,
                    lastHeartbeatUtc = null,
                    lastSyncUtc = null,
                    deviceStatus = "UNENROLLED",
                    isEnrolled = false,
                    consentAccepted = false,
                    consentTimestampUtc = null,
                    consentPolicyVersion = null,
                ),
            )
        }
        if (configDao.getConfig() == null) {
            configDao.upsertConfig(
                ConfigurationEntity(
                    configKey = "default",
                    syncIntervalMinutes = 15,
                    recordingEligibilityPolicy = RecordingEligibilityPolicy.ALL_ELIGIBLE.name,
                    maxLocalStorageMb = 1024,
                    localRetentionDays = 7,
                    wifiOnlyUpload = false,
                    requireChargingForUpload = false,
                    deviceActive = true,
                    legalHoldActive = false,
                    callerNoticeRequired = true,
                    configVersion = "local-default-v1",
                    updatedAtUtc = now,
                ),
            )
        }
    }

    suspend fun recordEmployeeConsent(accepted: Boolean, policyVersion: String = "DPDP-CCMS-2026.1") {
        ensureInitialized()
        val device = deviceDao.getDevice() ?: return
        val now = System.currentTimeMillis()
        deviceDao.updateConsent(
            deviceUuid = device.deviceUuid,
            accepted = accepted,
            timestampUtc = now,
            version = policyVersion,
        )
        logAudit(
            eventType = if (accepted) "EMPLOYEE_CONSENT_ACCEPTED" else "EMPLOYEE_CONSENT_REVOKED",
            actor = "DEVICE_USER",
            subjectUuid = device.deviceUuid,
            details = "Consent policy=$policyVersion accepted=$accepted",
        )
    }

    suspend fun enrollDevice(
        enrollmentToken: String,
    ): Result<DeviceEntity> {
        ensureInitialized()
        val current = deviceDao.getDevice()
            ?: return Result.failure(IllegalStateException("Device record missing"))
        if (!current.consentAccepted) {
            return Result.failure(IllegalStateException("Employee privacy consent must be accepted before enrollment."))
        }
        if (!BackendConfig.isHttpsOrLocal()) {
            return Result.failure(IllegalStateException("Configured Backend API URL in BuildConfig is invalid."))
        }
        val sanitizedToken = enrollmentToken.replace(Regex("\\s+"), "")
        if (sanitizedToken.isBlank()) {
            return Result.failure(IllegalArgumentException("One-time enrollment token is required."))
        }

        return try {
            val response = apiService.enrollDevice(
                EnrollDeviceRequest(
                    enrollmentToken = sanitizedToken,
                    deviceUuid = current.deviceUuid,
                    deviceCode = current.deviceCode,
                    manufacturer = current.manufacturer,
                    model = current.model,
                    androidVersion = current.androidVersion,
                    apiLevel = current.apiLevel,
                    appVersion = current.appVersion,
                    consentAccepted = current.consentAccepted,
                    consentPolicyVersion = current.consentPolicyVersion ?: "DPDP-CCMS-2026.1",
                ),
            )
            tokenManager.saveTokens(
                accessToken = response.accessToken,
                refreshToken = response.refreshToken,
                deviceUuid = response.deviceUuid,
            )
            val now = System.currentTimeMillis()
            val updated = current.copy(
                deviceUuid = response.deviceUuid,
                deviceCode = response.deviceCode,
                assignedEmployeeId = response.assignedEmployeeId,
                assignedEmployeeName = response.assignedEmployeeName,
                enrollmentDateUtc = now,
                deviceStatus = response.deviceStatus,
                isEnrolled = true,
            )
            deviceDao.upsertDevice(updated)
            logAudit(
                eventType = "DEVICE_ENROLLED",
                actor = "DEVICE_AGENT",
                subjectUuid = updated.deviceUuid,
                details = "Enrolled code=${updated.deviceCode} employee=${updated.assignedEmployeeId ?: "unassigned"}",
            )
            // Attempt initial remote config sync
            refreshRemoteConfig()
            Result.success(updated)
        } catch (ex: Exception) {
            val readableError = formatReadableNetworkError(ex)
            logAudit(
                eventType = "DEVICE_ENROLLMENT_FAILED",
                actor = "DEVICE_AGENT",
                subjectUuid = current.deviceUuid,
                details = "Enrollment error: $readableError",
            )
            Result.failure(IllegalStateException(readableError, ex))
        }
    }

    suspend fun unenrollAndResetSession() {
        val current = deviceDao.getDevice() ?: return
        tokenManager.clearSession()
        deviceDao.upsertDevice(
            current.copy(
                isEnrolled = false,
                deviceStatus = "UNENROLLED",
                assignedEmployeeId = null,
                assignedEmployeeName = null,
            ),
        )
        logAudit(
            eventType = "DEVICE_UNENROLLED",
            actor = "PROVISIONING_ADMIN",
            subjectUuid = current.deviceUuid,
            details = "Local session tokens cleared and device marked UNENROLLED",
        )
    }

    suspend fun persistActiveCallStart(context: ActiveCallContext) {
        ensureInitialized()
        val device = deviceDao.getDevice() ?: return
        val now = System.currentTimeMillis()
        val callEntity = CallEntity(
            callUuid = context.callUuid,
            deviceUuid = device.deviceUuid,
            phoneNumber = context.phoneNumber,
            callerNumber = if (context.direction == com.example.data.local.entity.CallDirection.INCOMING) context.phoneNumber else null,
            receiverNumber = if (context.direction == com.example.data.local.entity.CallDirection.OUTGOING) context.phoneNumber else null,
            callerName = if (context.direction == com.example.data.local.entity.CallDirection.OUTGOING) device.assignedEmployeeName else null,
            receiverName = if (context.direction == com.example.data.local.entity.CallDirection.INCOMING) device.assignedEmployeeName else null,
            direction = context.direction.name,
            callState = context.currentState.name,
            callStartUtc = context.callStartUtc,
            callAnswerUtc = context.callAnswerUtc,
            callEndUtc = null,
            ringDurationMs = 0L,
            connectedDurationMs = 0L,
            simSlotIndex = context.simSlotIndex,
            recordingStatus = RecordingStatus.PENDING.name,
            recordingUuid = null,
            metadataSynced = false,
            createdAtUtc = now,
            updatedAtUtc = now,
        )
        callDao.upsertCall(callEntity)
    }

    suspend fun finalizeCallAndRecording(
        outcome: CompletedCallOutcome,
        recordingStartBlocked: RecordingStartResult.Blocked?,
        recordingStopResult: RecordingStopResult?,
    ) {
        ensureInitialized()
        val device = deviceDao.getDevice() ?: return
        val config = configDao.getConfig()
        val now = System.currentTimeMillis()
        val yearMonth = formatYearMonth(outcome.callStartUtc)

        val assignedAndActive = device.isEnrolled &&
            !device.assignedEmployeeId.isNullOrBlank() &&
            device.deviceStatus.equals("ACTIVE", ignoreCase = true) &&
            (config?.deviceActive != false)
        if (!assignedAndActive) {
            if (recordingStopResult is RecordingStopResult.Completed) {
                encryptedAudioStorage.deleteEncryptedFile(recordingStopResult.storedAudio.encryptedFile.absolutePath)
            }
            logAudit(
                eventType = "CALL_SKIPPED_UNASSIGNED_OR_INACTIVE",
                actor = "TELEPHONY_MONITOR",
                subjectUuid = outcome.callUuid,
                details = "Skipped saving call/recording: enrolled=${device.isEnrolled} assigned=${device.assignedEmployeeId ?: "none"} status=${device.deviceStatus}",
            )
            return
        }

        val isConnectedCall = outcome.finalState == CallState.COMPLETED && outcome.connectedDurationMs > 0L

        val recordingEntity: RecordingEntity?
        val finalRecordingStatus: String
        val recordingUuid: String?

        when {
            !isConnectedCall -> {
                finalRecordingStatus = RecordingStatus.NOT_AVAILABLE.name
                recordingUuid = null
                recordingEntity = null
            }

            recordingStopResult is RecordingStopResult.Completed -> {
                finalRecordingStatus = RecordingStatus.UPLOAD_PENDING.name
                recordingUuid = recordingStopResult.recordingUuid
                recordingEntity = RecordingEntity(
                    recordingUuid = recordingUuid,
                    callUuid = outcome.callUuid,
                    encryptedFilePath = recordingStopResult.storedAudio.encryptedFile.absolutePath,
                    storageYearMonth = recordingStopResult.storedAudio.yearMonthFolder,
                    mimeType = recordingStopResult.mimeType,
                    audioSourceUsed = recordingStopResult.audioSourceLabel,
                    capabilityState = recordingStopResult.capabilityStateName,
                    durationMs = recordingStopResult.durationMs,
                    fileSizeBytes = recordingStopResult.storedAudio.encryptedByteSize,
                    sha256Checksum = recordingStopResult.storedAudio.sha256Checksum,
                    encryptionAlgorithm = recordingStopResult.storedAudio.encryptionAlgorithm,
                    keyAlias = recordingStopResult.storedAudio.keyAlias,
                    status = RecordingStatus.UPLOAD_PENDING.name,
                    failureReason = null,
                    serverUploadConfirmed = false,
                    serverChecksumConfirmed = false,
                    legalHold = config?.legalHoldActive == true,
                    createdAtUtc = now,
                    uploadedAtUtc = null,
                    deletedLocallyAtUtc = null,
                )
            }

            recordingStopResult is RecordingStopResult.Failed -> {
                finalRecordingStatus = recordingStopResult.status.name
                recordingUuid = recordingStopResult.recordingUuid
                recordingEntity = RecordingEntity(
                    recordingUuid = recordingUuid,
                    callUuid = outcome.callUuid,
                    encryptedFilePath = null,
                    storageYearMonth = yearMonth,
                    mimeType = "audio/mp4",
                    audioSourceUsed = recordingStopResult.audioSourceLabel,
                    capabilityState = RecordingCapabilityState.RECORDING_FAILED.name,
                    durationMs = 0L,
                    fileSizeBytes = 0L,
                    sha256Checksum = null,
                    encryptionAlgorithm = "AES-256-GCM",
                    keyAlias = "none",
                    status = recordingStopResult.status.name,
                    failureReason = recordingStopResult.reason,
                    serverUploadConfirmed = false,
                    serverChecksumConfirmed = false,
                    legalHold = config?.legalHoldActive == true,
                    createdAtUtc = now,
                    uploadedAtUtc = null,
                    deletedLocallyAtUtc = null,
                )
            }

            recordingStartBlocked != null -> {
                finalRecordingStatus = recordingStartBlocked.recordingStatus.name
                recordingUuid = UUID.randomUUID().toString()
                recordingEntity = RecordingEntity(
                    recordingUuid = recordingUuid,
                    callUuid = outcome.callUuid,
                    encryptedFilePath = null,
                    storageYearMonth = yearMonth,
                    mimeType = "audio/mp4",
                    audioSourceUsed = "NONE_BLOCKED",
                    capabilityState = recordingStartBlocked.capabilityState.name,
                    durationMs = 0L,
                    fileSizeBytes = 0L,
                    sha256Checksum = null,
                    encryptionAlgorithm = "NONE",
                    keyAlias = "none",
                    status = recordingStartBlocked.recordingStatus.name,
                    failureReason = recordingStartBlocked.reason,
                    serverUploadConfirmed = false,
                    serverChecksumConfirmed = false,
                    legalHold = config?.legalHoldActive == true,
                    createdAtUtc = now,
                    uploadedAtUtc = null,
                    deletedLocallyAtUtc = null,
                )
            }

            else -> {
                finalRecordingStatus = RecordingStatus.NOT_AVAILABLE.name
                recordingUuid = null
                recordingEntity = null
            }
        }

        val callEntity = CallEntity(
            callUuid = outcome.callUuid,
            deviceUuid = device.deviceUuid,
            phoneNumber = outcome.phoneNumber,
            callerNumber = outcome.callerNumber,
            receiverNumber = outcome.receiverNumber,
            callerName = outcome.callerName ?: if (outcome.direction == com.example.data.local.entity.CallDirection.OUTGOING) device.assignedEmployeeName else null,
            receiverName = outcome.receiverName ?: if (outcome.direction == com.example.data.local.entity.CallDirection.INCOMING) device.assignedEmployeeName else null,
            direction = outcome.direction.name,
            callState = outcome.finalState.name,
            callStartUtc = outcome.callStartUtc,
            callAnswerUtc = outcome.callAnswerUtc,
            callEndUtc = outcome.callEndUtc,
            ringDurationMs = outcome.ringDurationMs,
            connectedDurationMs = outcome.connectedDurationMs,
            simSlotIndex = outcome.simSlotIndex,
            recordingStatus = finalRecordingStatus,
            recordingUuid = recordingUuid,
            metadataSynced = false,
            createdAtUtc = outcome.callStartUtc,
            updatedAtUtc = now,
        )

        val queueItems = mutableListOf(
            SyncQueueEntity(
                entityType = SyncEntityType.CALL_METADATA.name,
                entityUuid = outcome.callUuid,
                status = SyncStatus.PENDING.name,
                retryCount = 0,
                nextRetryUtc = now,
                lastError = null,
                createdAtUtc = now,
                updatedAtUtc = now,
            ),
        )

        if (recordingEntity != null) {
            queueItems.add(
                SyncQueueEntity(
                    entityType = SyncEntityType.RECORDING_BLOB.name,
                    entityUuid = recordingEntity.recordingUuid,
                    status = SyncStatus.PENDING.name,
                    retryCount = 0,
                    nextRetryUtc = now,
                    lastError = null,
                    createdAtUtc = now,
                    updatedAtUtc = now,
                ),
            )
        }

        txCallDao.persistCallAndRecordingAtomically(
            callDao = callDao,
            recordingDao = recordingDao,
            syncQueueDao = syncQueueDao,
            call = callEntity,
            recording = recordingEntity,
            queueItems = queueItems,
        )

        logAudit(
            eventType = "CALL_RECORDED_OR_LOGGED",
            actor = "TELEPHONY_MONITOR",
            subjectUuid = outcome.callUuid,
            details = "direction=${outcome.direction} state=${outcome.finalState} recStatus=$finalRecordingStatus",
        )
    }

    suspend fun sendHeartbeat(): Result<Unit> {
        ensureInitialized()
        val device = deviceDao.getDevice()
            ?: return Result.failure(IllegalStateException("Device not initialized"))
        if (!device.isEnrolled) {
            return Result.failure(IllegalStateException("Device is not enrolled with a CCMS backend server."))
        }

        val health = healthCollector.collect()
        val pendingCount = syncQueueDao.getPendingCount()
        val now = System.currentTimeMillis()

        return try {
            val response = apiService.sendHeartbeat(
                DeviceHeartbeatRequest(
                    deviceUuid = device.deviceUuid,
                    batteryLevel = health.batteryPercent,
                    networkType = health.networkType,
                    availableStorageBytes = health.availableStorageBytes,
                    appVersion = health.appVersion,
                    androidVersion = health.androidVersion,
                    recordingCapability = health.recordingCapability.name,
                    pendingUploadCount = pendingCount,
                    lastSuccessfulSyncUtc = device.lastSyncUtc,
                    timestampUtc = now,
                ),
            )
            val hasAssignmentUpdate = response.recordingEligible != null
            val updatedDevice = device.copy(
                lastHeartbeatUtc = now,
                deviceStatus = response.deviceStatus,
                assignedEmployeeId = if (hasAssignmentUpdate) response.assignedEmployeeId else device.assignedEmployeeId,
                assignedEmployeeName = if (hasAssignmentUpdate) response.assignedEmployeeName else device.assignedEmployeeName,
            )
            deviceDao.upsertDevice(updatedDevice)
            if (response.recordingEligible != null) {
                configDao.getConfig()?.let { existingCfg ->
                    val newActive = response.recordingEligible && response.deviceStatus.equals("ACTIVE", ignoreCase = true)
                    if (existingCfg.deviceActive != newActive) {
                        configDao.upsertConfig(existingCfg.copy(deviceActive = newActive, updatedAtUtc = now))
                    }
                }
            }
            logAudit(
                eventType = "HEARTBEAT_SENT",
                actor = "HEARTBEAT_WORKER",
                subjectUuid = device.deviceUuid,
                details = "status=${response.deviceStatus} eligible=${response.recordingEligible ?: true} battery=${health.batteryPercent}% net=${health.networkType}",
            )
            Result.success(Unit)
        } catch (ex: Exception) {
            logAudit(
                eventType = "HEARTBEAT_FAILED",
                actor = "HEARTBEAT_WORKER",
                subjectUuid = device.deviceUuid,
                details = "Heartbeat error: ${ex.message ?: ex.javaClass.simpleName}",
            )
            Result.failure(ex)
        }
    }

    suspend fun refreshRemoteConfig(): Result<ConfigurationEntity> {
        ensureInitialized()
        val device = deviceDao.getDevice()
            ?: return Result.failure(IllegalStateException("Device not initialized"))
        if (!device.isEnrolled) {
            return Result.failure(IllegalStateException("Cannot fetch remote config before device enrollment."))
        }

        return try {
            val remote = apiService.fetchDeviceConfig()
            val entity = ConfigurationEntity(
                configKey = "default",
                syncIntervalMinutes = remote.syncIntervalMinutes.coerceAtLeast(15),
                recordingEligibilityPolicy = remote.recordingEligibilityPolicy,
                maxLocalStorageMb = remote.maxLocalStorageMb,
                localRetentionDays = remote.localRetentionDays,
                wifiOnlyUpload = remote.wifiOnlyUpload,
                requireChargingForUpload = remote.requireChargingForUpload,
                deviceActive = remote.deviceActive,
                legalHoldActive = remote.legalHoldActive,
                callerNoticeRequired = remote.callerNoticeRequired,
                configVersion = remote.configVersion,
                updatedAtUtc = System.currentTimeMillis(),
            )
            configDao.upsertConfig(entity)
            logAudit(
                eventType = "CONFIG_REFRESHED",
                actor = "CONFIG_SYNC",
                subjectUuid = device.deviceUuid,
                details = "version=${entity.configVersion} policy=${entity.recordingEligibilityPolicy}",
            )
            Result.success(entity)
        } catch (ex: Exception) {
            Result.failure(ex)
        }
    }

    suspend fun processSyncQueue(ignoreBackoff: Boolean = false): Result<Int> = syncMutex.withLock {
        ensureInitialized()
        val device = deviceDao.getDevice()
            ?: return Result.failure(IllegalStateException("Device not initialized"))
        if (!device.isEnrolled) {
            return Result.failure(IllegalStateException("Device is not enrolled; queued items remain preserved locally."))
        }

        val now = System.currentTimeMillis()
        reconcileUnconfirmedLocalRecordings(now)
        syncQueueDao.resetStuckInProgress(staleBeforeUtc = now - 60_000L, nowUtc = now)
        val dueItems = if (ignoreBackoff) {
            syncQueueDao.getAllPendingItems()
        } else {
            syncQueueDao.getDueItems(now)
        }
        var syncedCount = 0
        var failedCount = 0
        var lastErrMsg: String? = null

        for (item in dueItems) {
            syncQueueDao.updateStatus(
                queueId = item.queueId,
                status = SyncStatus.IN_PROGRESS.name,
                retryCount = item.retryCount,
                nextRetryUtc = item.nextRetryUtc,
                lastError = item.lastError,
                updatedAtUtc = System.currentTimeMillis(),
            )
            val stepResult = when (item.entityType) {
                SyncEntityType.CALL_METADATA.name -> syncCallMetadata(item.entityUuid)
                SyncEntityType.RECORDING_BLOB.name -> syncRecordingItem(item.entityUuid, device.deviceUuid)
                else -> Result.success(Unit)
            }

            if (stepResult.isSuccess) {
                syncQueueDao.updateStatus(
                    queueId = item.queueId,
                    status = SyncStatus.COMPLETED.name,
                    retryCount = item.retryCount,
                    nextRetryUtc = now,
                    lastError = null,
                    updatedAtUtc = System.currentTimeMillis(),
                )
                syncedCount++
            } else {
                val failureEx = stepResult.exceptionOrNull()
                val errMsg = failureEx?.let { ex ->
                    if (ex is Exception) formatReadableNetworkError(ex) else ex.message
                } ?: "Unknown sync failure"
                val httpCode = (failureEx as? HttpException ?: failureEx?.cause as? HttpException)?.code()
                lastErrMsg = errMsg
                failedCount++
                val nextRetries = item.retryCount + 1
                if (httpCode == 403) {
                    syncQueueDao.updateStatus(
                        queueId = item.queueId,
                        status = SyncStatus.FAILED.name,
                        retryCount = nextRetries,
                        nextRetryUtc = System.currentTimeMillis(),
                        lastError = errMsg,
                        updatedAtUtc = System.currentTimeMillis(),
                    )
                } else {
                    val backoffMs = (30_000L shl nextRetries.coerceAtMost(6)).coerceAtMost(3_600_000L)
                    syncQueueDao.updateStatus(
                        queueId = item.queueId,
                        status = SyncStatus.RETRY_SCHEDULED.name,
                        retryCount = nextRetries,
                        nextRetryUtc = System.currentTimeMillis() + backoffMs,
                        lastError = errMsg,
                        updatedAtUtc = System.currentTimeMillis(),
                    )
                }
            }
        }

        if (syncedCount > 0) {
            deviceDao.updateLastSync(device.deviceUuid, System.currentTimeMillis())
        }
        return if (failedCount > 0) {
            val summary = if (syncedCount > 0) {
                "Synced $syncedCount item(s), $failedCount pending retry: $lastErrMsg"
            } else {
                lastErrMsg ?: "Sync failed for $failedCount item(s)."
            }
            Result.failure(IllegalStateException(summary))
        } else {
            Result.success(syncedCount)
        }
    }

    private suspend fun syncCallMetadata(callUuid: String): Result<Unit> {
        val call = callDao.getCallByUuid(callUuid) ?: return Result.success(Unit)
        return try {
            apiService.createCall(
                CreateCallRequest(
                    callUuid = call.callUuid,
                    deviceUuid = call.deviceUuid,
                    phoneNumber = call.phoneNumber,
                    callerNumber = call.callerNumber,
                    receiverNumber = call.receiverNumber,
                    callerName = call.callerName,
                    receiverName = call.receiverName,
                    direction = call.direction,
                    callState = call.callState,
                    callStartUtc = call.callStartUtc,
                    callAnswerUtc = call.callAnswerUtc,
                    callEndUtc = call.callEndUtc,
                    ringDurationMs = call.ringDurationMs,
                    connectedDurationMs = call.connectedDurationMs,
                    simSlotIndex = call.simSlotIndex,
                    recordingStatus = call.recordingStatus,
                    recordingUuid = call.recordingUuid,
                ),
            )
            callDao.markMetadataSynced(callUuid, System.currentTimeMillis())
            Result.success(Unit)
        } catch (ex: Exception) {
            Result.failure(IllegalStateException(formatReadableNetworkError(ex), ex))
        }
    }

    private suspend fun syncRecordingItem(recordingUuid: String, deviceUuid: String): Result<Unit> {
        val rec = recordingDao.getRecordingByUuid(recordingUuid) ?: return Result.success(Unit)

        // Ensure parent call row exists on the backend before calling /recordings/initiate
        val parentCall = callDao.getCallByUuid(rec.callUuid)
        if (parentCall != null && !parentCall.metadataSynced) {
            val metaResult = syncCallMetadata(parentCall.callUuid)
            if (metaResult.isFailure) {
                return metaResult
            }
        }

        val hasLocalBlob = !rec.encryptedFilePath.isNullOrBlank() && !rec.sha256Checksum.isNullOrBlank()
        if (!hasLocalBlob) {
            return reportMetadataOnlyRecording(rec, deviceUuid, rec.status, rec.failureReason)
        }

        val stagedUpload = encryptedAudioStorage.verifyAndStageUploadFile(rec)
        if (stagedUpload == null) {
            val reason = "Local encrypted file failed SHA-256 / GCM integrity check or decryption prior to upload."
            val failedAt = System.currentTimeMillis()
            recordingDao.markUploadResult(rec.recordingUuid, RecordingStatus.FAILED.name, false, false, null)
            recordingDao.markLocallyDeleted(rec.recordingUuid, failedAt)
            callDao.updateRecordingStatus(rec.callUuid, RecordingStatus.FAILED.name, failedAt)
            return reportMetadataOnlyRecording(rec, deviceUuid, RecordingStatus.FAILED.name, reason)
        }

        return try {
            val initialRemoteStatus = if (rec.status == RecordingStatus.UPLOADING.name) {
                RecordingStatus.UPLOAD_PENDING.name
            } else {
                rec.status
            }
            apiService.initiateRecording(
                InitiateRecordingRequest(
                    recordingUuid = rec.recordingUuid,
                    callUuid = rec.callUuid,
                    deviceUuid = deviceUuid,
                    mimeType = rec.mimeType,
                    audioSourceUsed = rec.audioSourceUsed,
                    capabilityState = rec.capabilityState,
                    durationMs = rec.durationMs,
                    fileSizeBytes = stagedUpload.byteSize,
                    sha256Checksum = stagedUpload.sha256Checksum,
                    encryptionAlgorithm = "TLS_IN_TRANSIT",
                    status = initialRemoteStatus,
                    failureReason = rec.failureReason,
                ),
            )

            recordingDao.markUploadResult(
                recordingUuid = rec.recordingUuid,
                status = RecordingStatus.UPLOADING.name,
                uploadConfirmed = false,
                checksumConfirmed = false,
                uploadedAtUtc = null,
            )

            val completed = uploadStagedRecording(
                recordingUuid = rec.recordingUuid,
                mimeType = rec.mimeType,
                stagedFile = stagedUpload.uploadFile,
                byteSize = stagedUpload.byteSize,
                sha256Checksum = stagedUpload.sha256Checksum,
            )

            if (!completed.checksumVerified) {
                recordingDao.markUploadResult(
                    recordingUuid = rec.recordingUuid,
                    status = RecordingStatus.UPLOAD_PENDING.name,
                    uploadConfirmed = false,
                    checksumConfirmed = false,
                    uploadedAtUtc = null,
                )
                return Result.failure(IllegalStateException("Server reported SHA-256 checksum mismatch for ${rec.recordingUuid}"))
            }

            val uploadedAt = System.currentTimeMillis()
            recordingDao.markUploadResult(
                recordingUuid = rec.recordingUuid,
                status = RecordingStatus.VERIFIED.name,
                uploadConfirmed = true,
                checksumConfirmed = true,
                uploadedAtUtc = uploadedAt,
            )
            callDao.updateRecordingStatus(rec.callUuid, RecordingStatus.VERIFIED.name, uploadedAt)
            Result.success(Unit)
        } catch (ex: Exception) {
            recordingDao.markUploadResult(
                recordingUuid = rec.recordingUuid,
                status = RecordingStatus.UPLOAD_PENDING.name,
                uploadConfirmed = false,
                checksumConfirmed = false,
                uploadedAtUtc = null,
            )
            Result.failure(IllegalStateException(formatReadableNetworkError(ex), ex))
        } finally {
            stagedUpload.uploadFile.delete()
        }
    }

    private suspend fun uploadStagedRecording(
        recordingUuid: String,
        mimeType: String,
        stagedFile: java.io.File,
        byteSize: Long,
        sha256Checksum: String,
    ): CompleteRecordingUploadResponse {
        val singleShotThresholdBytes = 700_000L
        if (byteSize > singleShotThresholdBytes) {
            return try {
                uploadViaChunks(recordingUuid, mimeType, stagedFile, byteSize, sha256Checksum)
            } catch (ex: HttpException) {
                if (ex.code() == 404 || ex.code() == 405) {
                    uploadSingleShotWithLegacyFallback(recordingUuid, mimeType, stagedFile, byteSize, sha256Checksum)
                } else {
                    throw ex
                }
            }
        }
        return try {
            apiService.directUpload(
                recordingUuid = recordingUuid,
                sha256Checksum = sha256Checksum,
                fileSizeBytes = byteSize,
                audioBody = stagedFile.asRequestBody(mimeType.toMediaType()),
            )
        } catch (ex: HttpException) {
            when (ex.code()) {
                413 -> uploadViaChunks(recordingUuid, mimeType, stagedFile, byteSize, sha256Checksum)
                404, 405 -> uploadSingleShotWithLegacyFallback(recordingUuid, mimeType, stagedFile, byteSize, sha256Checksum)
                else -> throw ex
            }
        }
    }

    private suspend fun uploadSingleShotWithLegacyFallback(
        recordingUuid: String,
        mimeType: String,
        stagedFile: java.io.File,
        byteSize: Long,
        sha256Checksum: String,
    ): CompleteRecordingUploadResponse {
        return try {
            apiService.directUpload(
                recordingUuid = recordingUuid,
                sha256Checksum = sha256Checksum,
                fileSizeBytes = byteSize,
                audioBody = stagedFile.asRequestBody(mimeType.toMediaType()),
            )
        } catch (ex: HttpException) {
            if (ex.code() == 404 || ex.code() == 405) {
                val auth = apiService.authorizeUpload(
                    recordingUuid = recordingUuid,
                    request = UploadAuthorizeRequest(
                        fileSizeBytes = byteSize,
                        sha256Checksum = sha256Checksum,
                        contentType = mimeType,
                    ),
                )
                blobUploader.uploadEncryptedFile(
                    uploadUrl = auth.uploadUrl,
                    encryptedFile = stagedFile,
                    contentType = mimeType,
                )
                apiService.completeUpload(
                    recordingUuid = recordingUuid,
                    request = CompleteRecordingUploadRequest(
                        sha256Checksum = sha256Checksum,
                        fileSizeBytes = byteSize,
                        blobPath = auth.blobPath,
                    ),
                )
            } else {
                throw ex
            }
        }
    }

    private suspend fun uploadViaChunks(
        recordingUuid: String,
        mimeType: String,
        stagedFile: java.io.File,
        byteSize: Long,
        sha256Checksum: String,
    ): CompleteRecordingUploadResponse {
        val chunkSize = 512 * 1024
        val totalChunks = ((byteSize + chunkSize - 1L) / chunkSize).toInt().coerceAtLeast(1)
        val mediaType = mimeType.toMediaType()
        var lastResponse: CompleteRecordingUploadResponse? = null
        stagedFile.inputStream().use { input ->
            val buffer = ByteArray(chunkSize)
            for (index in 0 until totalChunks) {
                var offset = 0
                while (offset < chunkSize) {
                    val read = input.read(buffer, offset, chunkSize - offset)
                    if (read <= 0) break
                    offset += read
                }
                if (offset <= 0) break
                val slice = if (offset == buffer.size) buffer else buffer.copyOf(offset)
                lastResponse = apiService.chunkUpload(
                    recordingUuid = recordingUuid,
                    chunkIndex = index,
                    totalChunks = totalChunks,
                    sha256Checksum = sha256Checksum,
                    fileSizeBytes = byteSize,
                    chunkBody = slice.toRequestBody(mediaType),
                )
            }
        }
        return lastResponse ?: throw IllegalStateException("Chunked upload produced no server response")
    }

    private suspend fun reportMetadataOnlyRecording(
        rec: RecordingEntity,
        deviceUuid: String,
        status: String,
        failureReason: String?,
    ): Result<Unit> {
        return try {
            apiService.initiateRecording(
                InitiateRecordingRequest(
                    recordingUuid = rec.recordingUuid,
                    callUuid = rec.callUuid,
                    deviceUuid = deviceUuid,
                    mimeType = rec.mimeType,
                    audioSourceUsed = rec.audioSourceUsed,
                    capabilityState = rec.capabilityState,
                    durationMs = rec.durationMs,
                    fileSizeBytes = rec.fileSizeBytes,
                    sha256Checksum = rec.sha256Checksum,
                    encryptionAlgorithm = rec.encryptionAlgorithm,
                    status = status,
                    failureReason = failureReason,
                ),
            )
            Result.success(Unit)
        } catch (ex: Exception) {
            Result.failure(IllegalStateException(formatReadableNetworkError(ex), ex))
        }
    }

    suspend fun purgeExpiredLocalRecordings(): Int {
        val config = configDao.getConfig() ?: return 0
        if (config.legalHoldActive) return 0
        val now = System.currentTimeMillis()
        val cutoff = now - (config.localRetentionDays.coerceAtLeast(1) * 86_400_000L)
        val candidates = recordingDao.getEligibleForLocalPurge(cutoff)
        var purged = 0
        for (rec in candidates) {
            if (encryptedAudioStorage.canPurgeLocally(rec, config.localRetentionDays, now)) {
                encryptedAudioStorage.deleteEncryptedFile(rec.encryptedFilePath)
                recordingDao.markLocallyDeleted(rec.recordingUuid, now)
                purged++
            }
        }
        if (purged > 0) {
            logAudit(
                eventType = "RETENTION_PURGE_EXECUTED",
                actor = "RETENTION_WORKER",
                subjectUuid = null,
                details = "Purged $purged verified local encrypted recording(s) past ${config.localRetentionDays}d retention",
            )
        }
        return purged
    }

    suspend fun reconcileInterruptedCalls(excludeCallUuid: String? = null) {
        val dangling = callDao.getActiveCalls()
        if (dangling.isEmpty()) return
        val now = System.currentTimeMillis()
        for (call in dangling) {
            if (excludeCallUuid != null && call.callUuid == excludeCallUuid) {
                continue
            }
            callDao.upsertCall(
                call.copy(
                    callState = CallState.INTERRUPTED.name,
                    callEndUtc = now,
                    recordingStatus = RecordingStatus.INTERRUPTED.name,
                    updatedAtUtc = now,
                ),
            )
            val requeued = syncQueueDao.requeueIfCompleted(
                entityType = SyncEntityType.CALL_METADATA.name,
                entityUuid = call.callUuid,
                nowUtc = now,
            )
            if (requeued == 0) {
                syncQueueDao.enqueueIfAbsent(
                    SyncQueueEntity(
                        entityType = SyncEntityType.CALL_METADATA.name,
                        entityUuid = call.callUuid,
                        status = SyncStatus.PENDING.name,
                        retryCount = 0,
                        nextRetryUtc = now,
                        lastError = null,
                        createdAtUtc = now,
                        updatedAtUtc = now,
                    ),
                )
            }
            logAudit(
                eventType = "CALL_INTERRUPTED_RECONCILED",
                actor = "PROCESS_RECOVERY",
                subjectUuid = call.callUuid,
                details = "Call was interrupted by OS restart or process termination",
            )
        }
    }

    suspend fun logAudit(
        eventType: String,
        actor: String,
        subjectUuid: String?,
        details: String,
    ) {
        auditDao.insertAudit(
            AuditEntity(
                auditId = UUID.randomUUID().toString(),
                eventType = eventType,
                actor = actor,
                subjectUuid = subjectUuid,
                details = details,
                timestampUtc = System.currentTimeMillis(),
                synced = false,
            ),
        )
    }

    fun inspectCompatibility(): DeviceCompatibilityReport = compatibilityInspector.inspect()

    fun collectHealthSnapshot(): DeviceHealthSnapshot = healthCollector.collect()

    fun getActualEncryptedFolderBytes(): Long = encryptedAudioStorage.calculateTotalLocalBytes()

    fun clearLocalEncryptedCacheOnly(): Int = encryptedAudioStorage.purgeAllLocalEncryptedFiles()

    private suspend fun reconcileUnconfirmedLocalRecordings(nowUtc: Long) {
        val unconfirmed = recordingDao.getUnconfirmedLocalRecordings()
        for (rec in unconfirmed) {
            val filePath = rec.encryptedFilePath ?: continue
            val encFile = File(filePath)
            if (!encFile.exists() || encFile.length() == 0L) continue

            val parentCall = callDao.getCallByUuid(rec.callUuid)
            if (parentCall != null && !parentCall.metadataSynced) {
                val resetMeta = syncQueueDao.requeueIfCompleted(
                    entityType = SyncEntityType.CALL_METADATA.name,
                    entityUuid = parentCall.callUuid,
                    nowUtc = nowUtc,
                )
                if (resetMeta == 0) {
                    syncQueueDao.enqueueIfAbsent(
                        SyncQueueEntity(
                            entityType = SyncEntityType.CALL_METADATA.name,
                            entityUuid = parentCall.callUuid,
                            status = SyncStatus.PENDING.name,
                            retryCount = 0,
                            nextRetryUtc = nowUtc,
                            lastError = null,
                            createdAtUtc = nowUtc,
                            updatedAtUtc = nowUtc,
                        ),
                    )
                }
            }

            val resetRec = syncQueueDao.requeueIfCompleted(
                entityType = SyncEntityType.RECORDING_BLOB.name,
                entityUuid = rec.recordingUuid,
                nowUtc = nowUtc,
            )
            if (resetRec == 0) {
                syncQueueDao.enqueueIfAbsent(
                    SyncQueueEntity(
                        entityType = SyncEntityType.RECORDING_BLOB.name,
                        entityUuid = rec.recordingUuid,
                        status = SyncStatus.PENDING.name,
                        retryCount = 0,
                        nextRetryUtc = nowUtc,
                        lastError = null,
                        createdAtUtc = nowUtc,
                        updatedAtUtc = nowUtc,
                    ),
                )
            }
        }
    }

    suspend fun runLiveUploadDiagnostics(): String {
        ensureInitialized()
        val device = deviceDao.getDevice()
        val sb = StringBuilder()
        sb.appendLine("1) Device & Server")
        sb.appendLine("- API URL: ${BackendConfig.API_BASE_URL}")
        sb.appendLine("- Device Code: ${device?.deviceCode ?: "Unknown"}")
        sb.appendLine("- Device UUID: ${device?.deviceUuid ?: "Unknown"}")
        sb.appendLine("- Enrolled: ${device?.isEnrolled == true} (${device?.deviceStatus ?: "UNENROLLED"})")
        sb.appendLine()

        val totalLocalCalls = callDao.getTotalCallCount()
        val totalLocalRecordings = recordingDao.getTotalRecordingCount()
        val unconfirmed = recordingDao.getUnconfirmedLocalRecordings()
        val pendingQueue = syncQueueDao.getAllPendingItems()
        sb.appendLine("2) Phone Local Queue & Audio Files")
        sb.appendLine("- Calls stored on phone: $totalLocalCalls | Recordings: $totalLocalRecordings")
        sb.appendLine("- Unconfirmed local recordings: ${unconfirmed.size}")
        if (unconfirmed.isEmpty()) {
            sb.appendLine("  (Note: Older server UPLOAD_PENDING rows from before APK reinstall cannot be re-uploaded from phone; place a fresh call after Server Upload Health shows Ready=true.)")
        }
        unconfirmed.take(5).forEach { rec ->
            val path = rec.encryptedFilePath
            val file = path?.let(::File)
            val exists = file?.exists() == true
            val size = file?.length() ?: 0L
            val intact = if (exists) encryptedAudioStorage.verifyIntegrity(rec) else false
            sb.appendLine(
                "  * ${rec.recordingUuid.take(8)} | ${rec.status} | fileExists=$exists (${size}B) | decryptOk=$intact",
            )
        }
        sb.appendLine("- Pending sync_queue items: ${pendingQueue.size}")
        pendingQueue.take(5).forEach { item ->
            sb.appendLine(
                "  * ${item.entityType} (${item.entityUuid.take(8)}) | ${item.status} | retries=${item.retryCount} | err=${item.lastError ?: "none"}",
            )
        }
        sb.appendLine()

        if (device?.isEnrolled != true) {
            sb.appendLine("3) Server Check: SKIPPED (Device is not enrolled)")
            return sb.toString().trim()
        }

        sb.appendLine("3) Server Auth Check (/api/v1/devices/config)")
        try {
            val cfg = apiService.fetchDeviceConfig()
            sb.appendLine("- Auth OK (deviceActive=${cfg.deviceActive}, policy=${cfg.recordingEligibilityPolicy})")
        } catch (ex: HttpException) {
            val code = ex.code()
            val detail = formatReadableNetworkError(ex)
            if (code == 401 || code == 403) {
                sb.appendLine("- FAILED ($detail): Token invalid/revoked — re-issue enrollment token in Admin Panel and re-enroll.")
            } else {
                sb.appendLine("- FAILED ($detail)")
            }
        } catch (ex: Exception) {
            sb.appendLine("- NETWORK ERROR: ${formatReadableNetworkError(ex)}")
        }
        sb.appendLine()

        sb.appendLine("4) Server Upload Health (/api/v1/recordings/upload-health)")
        try {
            val health = apiService.checkUploadHealth()
            sb.appendLine("- Mode: ${health.storageMode}")
            sb.appendLine("- Ready: ${health.ready}")
            sb.appendLine("- Direct Upload: ${health.directUploadSupported}")
            sb.appendLine("- Target: ${health.target}")
            sb.appendLine("- Details: ${health.details}")
        } catch (ex: HttpException) {
            val code = ex.code()
            val detail = formatReadableNetworkError(ex)
            when (code) {
                404 -> sb.appendLine(
                    "- OUTDATED BACKEND (HTTP 404): Server at ${BackendConfig.API_BASE_URL} does NOT have the updated backend build yet (missing /upload-health, /direct-upload, and local disk fallback). Rebuild & restart the backend container.",
                )
                401, 403 -> sb.appendLine("- AUTH ERROR ($detail): Re-enroll device with a fresh token.")
                else -> sb.appendLine("- SERVER ERROR ($detail)")
            }
        } catch (ex: Exception) {
            sb.appendLine("- NETWORK ERROR: ${formatReadableNetworkError(ex)}")
        }

        return sb.toString().trim()
    }

    private fun formatYearMonth(timestampUtcMs: Long): String {
        val sdf = SimpleDateFormat("yyyy/MM", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return sdf.format(Date(timestampUtcMs))
    }

    private fun formatReadableNetworkError(ex: Exception): String {
        if (ex is HttpException) {
            val code = ex.code()
            val rawBody = try {
                ex.response()?.errorBody()?.string().orEmpty().trim()
            } catch (_: Exception) {
                ""
            }
            val parsedReason = when {
                code == 413 -> "Upload blocked by Nginx 1MB limit (HTTP 413). Update backend + set 'client_max_body_size 200M;' in Nginx."
                rawBody.startsWith("{") -> {
                    try {
                        val json = JSONObject(rawBody)
                        json.optString("error").ifBlank { json.optString("message") }
                    } catch (_: Exception) {
                        ""
                    }
                }
                rawBody.contains("<html", ignoreCase = true) -> {
                    rawBody.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim().take(160)
                }
                else -> rawBody.take(180)
            }
            return if (parsedReason.isNotBlank()) {
                if (parsedReason.startsWith("HTTP ")) parsedReason else "HTTP $code: $parsedReason"
            } else {
                val authChallenge = ex.response()?.headers()?.get("WWW-Authenticate")
                val path = ex.response()?.raw()?.request?.url?.encodedPath ?: "/api/v1/devices/enroll"
                if (!authChallenge.isNullOrBlank()) {
                    "HTTP $code ($path): $authChallenge"
                } else {
                    "HTTP $code ($path): Empty server response body"
                }
            }
        }
        return ex.message ?: ex.javaClass.simpleName
    }
}
