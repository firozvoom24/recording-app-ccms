package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import com.example.data.local.CcmsDatabase
import com.example.data.repository.CcmsRepository
import com.example.network.CcmsApiService
import com.example.network.DeviceHealthCollector
import com.example.network.NetworkFactory
import com.example.recording.CallRecordingEngine
import com.example.recording.DeviceCompatibilityInspector
import com.example.security.AndroidKeystoreCryptoProvider
import com.example.security.CryptoProvider
import com.example.security.EncryptedAudioStorage
import com.example.security.TokenManager
import com.example.sync.SyncScheduler
import com.example.telephony.CallEventCoordinator
import com.example.telephony.CallStateMachine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    val database: CcmsDatabase = CcmsDatabase.build(context)
    val cryptoProvider: CryptoProvider = AndroidKeystoreCryptoProvider.createBestAvailable()
    val tokenManager: TokenManager = TokenManager(context, cryptoProvider)
    val encryptedAudioStorage: EncryptedAudioStorage = EncryptedAudioStorage(context, cryptoProvider)
    val compatibilityInspector: DeviceCompatibilityInspector = DeviceCompatibilityInspector(context)
    val healthCollector: DeviceHealthCollector = DeviceHealthCollector(context, compatibilityInspector)
    val apiService: CcmsApiService = NetworkFactory.createApiService(tokenManager)
    val blobUploader = NetworkFactory.createBlobUploader()
    val recordingEngine: CallRecordingEngine = CallRecordingEngine(
        context = context,
        inspector = compatibilityInspector,
        encryptedAudioStorage = encryptedAudioStorage,
    )
    val repository: CcmsRepository = CcmsRepository(
        database = database,
        tokenManager = tokenManager,
        apiService = apiService,
        blobUploader = blobUploader,
        encryptedAudioStorage = encryptedAudioStorage,
        healthCollector = healthCollector,
        compatibilityInspector = compatibilityInspector,
    )
    val syncScheduler: SyncScheduler = SyncScheduler(context)
    val callStateMachine: CallStateMachine = CallStateMachine()
    val callEventCoordinator: CallEventCoordinator = CallEventCoordinator(
        context = context.applicationContext,
        repository = repository,
        stateMachine = callStateMachine,
        recordingEngine = recordingEngine,
        syncScheduler = syncScheduler,
    )
}

class CcmsApplication : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        if (com.example.telephony.CcmsCallAccessibilityService.isHelperProcess(this)) {
            return
        }
        container = AppContainer(this)
        createNotificationChannels()
        appScope.launch {
            container.repository.ensureInitialized()
            container.repository.reconcileInterruptedCalls(
                excludeCallUuid = container.callStateMachine.currentActiveCall()?.callUuid,
            )
            container.recordingEngine.cleanupStaleStagingFiles()
            container.encryptedAudioStorage.cleanupStaleUploadStaging()
            val device = container.database.deviceDao().getDevice()
            val enrolled = device?.isEnrolled == true
            com.example.telephony.CallHelperNotificationManager.setEnrolledState(this@CcmsApplication, enrolled)
            if (enrolled) {
                val config = container.database.configurationDao().getConfig()
                container.syncScheduler.schedulePeriodicJobs(config)
                container.syncScheduler.triggerImmediateHeartbeat()
                if (container.repository.hasPendingSyncItems()) {
                    val res = container.repository.processSyncQueue(ignoreBackoff = true)
                    if (res.isFailure || container.repository.hasPendingSyncItems()) {
                        container.syncScheduler.triggerImmediateSync(
                            wifiOnly = config?.wifiOnlyUpload ?: false,
                            requireCharging = config?.requireChargingForUpload ?: false,
                        )
                    }
                }
            }
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val monitoring = NotificationChannel(
                CHANNEL_MONITORING,
                getString(R.string.notification_channel_monitoring),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notification_channel_monitoring_desc)
            }
            val sync = NotificationChannel(
                CHANNEL_SYNC,
                getString(R.string.notification_channel_sync),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notification_channel_sync_desc)
            }
            val helperAlert = NotificationChannel(
                CHANNEL_HELPER_ALERT,
                getString(R.string.notification_channel_helper_alert),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = getString(R.string.notification_channel_helper_alert_desc)
            }
            nm.createNotificationChannel(monitoring)
            nm.createNotificationChannel(sync)
            nm.createNotificationChannel(helperAlert)
        }
    }

    companion object {
        const val CHANNEL_MONITORING = "ccms_monitoring_channel"
        const val CHANNEL_SYNC = "ccms_sync_channel"
        const val CHANNEL_HELPER_ALERT = "ccms_helper_alert_channel"
    }
}
