package com.example.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.CcmsApplication
import com.example.data.local.entity.ConfigurationEntity
import java.util.concurrent.TimeUnit

class SyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as CcmsApplication).container
        val repo = container.repository
        val cfg = container.database.configurationDao().getConfig()
        val result = repo.processSyncQueue(ignoreBackoff = false)
        val stillPending = repo.hasPendingSyncItems()
        val wifiOnly = cfg?.wifiOnlyUpload ?: false
        val requireCharging = cfg?.requireChargingForUpload ?: false

        return when {
            result.isSuccess && !stillPending -> Result.success()
            result.isSuccess && stillPending -> {
                container.syncScheduler.scheduleRetryAfterDelay(
                    delaySeconds = 45L,
                    wifiOnly = wifiOnly,
                    requireCharging = requireCharging,
                )
                Result.success()
            }
            runAttemptCount < 8 -> Result.retry()
            else -> {
                if (stillPending) {
                    container.syncScheduler.scheduleRetryAfterDelay(
                        delaySeconds = 120L,
                        wifiOnly = wifiOnly,
                        requireCharging = requireCharging,
                    )
                }
                Result.success()
            }
        }
    }
}

class HeartbeatWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as CcmsApplication).container
        val repo = container.repository
        val device = container.database.deviceDao().getDevice()
        if (device?.isEnrolled == true) {
            com.example.telephony.CallHelperNotificationManager.setEnrolledState(applicationContext, true)
            if (androidx.core.content.ContextCompat.checkSelfPermission(
                    applicationContext,
                    android.Manifest.permission.READ_PHONE_STATE,
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED &&
                !com.example.telephony.CallMonitorService.isRunning.value
            ) {
                runCatching {
                    com.example.telephony.PhoneStateReceiver.startMonitoringServiceIfPermitted(
                        applicationContext,
                        callActive = false,
                    )
                }
            }
        }
        val hb = repo.sendHeartbeat()
        repo.refreshRemoteConfig()
        return if (hb.isSuccess) Result.success() else Result.retry()
    }
}

class RetentionCleanupWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val repo = (applicationContext as CcmsApplication).container.repository
        repo.purgeExpiredLocalRecordings()
        return Result.success()
    }
}

class SyncScheduler(private val context: Context) {
    fun triggerImmediateSync(wifiOnly: Boolean = false, requireCharging: Boolean = false) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresCharging(requireCharging)
            .build()

        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            UNIQUE_IMMEDIATE_SYNC,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun scheduleRetryAfterDelay(
        delaySeconds: Long,
        wifiOnly: Boolean = false,
        requireCharging: Boolean = false,
    ) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresCharging(requireCharging)
            .build()

        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .setInitialDelay(delaySeconds.coerceAtLeast(15L), TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            UNIQUE_IMMEDIATE_SYNC,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun triggerImmediateHeartbeat() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<HeartbeatWorker>()
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            UNIQUE_IMMEDIATE_HEARTBEAT,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun schedulePeriodicJobs(config: ConfigurationEntity?) {
        val intervalMinutes = (config?.syncIntervalMinutes ?: 15).coerceAtLeast(15).toLong()
        val wifiOnly = config?.wifiOnlyUpload ?: false
        val requireCharging = config?.requireChargingForUpload ?: false

        val syncConstraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresCharging(requireCharging)
            .build()

        val periodicSync = PeriodicWorkRequestBuilder<SyncWorker>(intervalMinutes, TimeUnit.MINUTES)
            .setConstraints(syncConstraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        val heartbeatConstraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val periodicHeartbeat = PeriodicWorkRequestBuilder<HeartbeatWorker>(intervalMinutes, TimeUnit.MINUTES)
            .setConstraints(heartbeatConstraints)
            .build()

        val periodicRetention = PeriodicWorkRequestBuilder<RetentionCleanupWorker>(12, TimeUnit.HOURS)
            .build()

        val wm = WorkManager.getInstance(context)
        wm.enqueueUniquePeriodicWork(UNIQUE_PERIODIC_SYNC, ExistingPeriodicWorkPolicy.UPDATE, periodicSync)
        wm.enqueueUniquePeriodicWork(UNIQUE_PERIODIC_HEARTBEAT, ExistingPeriodicWorkPolicy.UPDATE, periodicHeartbeat)
        wm.enqueueUniquePeriodicWork(UNIQUE_PERIODIC_RETENTION, ExistingPeriodicWorkPolicy.KEEP, periodicRetention)
    }

    companion object {
        private const val UNIQUE_IMMEDIATE_SYNC = "ccms_immediate_sync"
        private const val UNIQUE_IMMEDIATE_HEARTBEAT = "ccms_immediate_heartbeat"
        private const val UNIQUE_PERIODIC_SYNC = "ccms_periodic_sync"
        private const val UNIQUE_PERIODIC_HEARTBEAT = "ccms_periodic_heartbeat"
        private const val UNIQUE_PERIODIC_RETENTION = "ccms_periodic_retention"
    }
}
