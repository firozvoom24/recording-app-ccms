package com.example.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.CcmsApplication
import com.example.data.local.entity.ConfigurationEntity
import com.example.data.local.entity.DeviceEntity
import com.example.data.repository.DashboardMetrics
import com.example.network.DeviceHealthSnapshot
import com.example.recording.DeviceCompatibilityReport
import com.example.telephony.CallMonitorService
import com.example.telephony.PhoneStateReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface ActionFeedback {
    data object Idle : ActionFeedback
    data class Loading(val message: String) : ActionFeedback
    data class Success(val message: String) : ActionFeedback
    data class Error(val message: String) : ActionFeedback
}

class CcmsViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as CcmsApplication).container
    private val repository = container.repository
    private val syncScheduler = container.syncScheduler

    val deviceState: StateFlow<DeviceEntity?> = repository.deviceFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val configState: StateFlow<ConfigurationEntity?> = repository.configFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val monitoringRunning: StateFlow<Boolean> = CallMonitorService.isRunning

    val latestSyncError: StateFlow<String?> = repository.latestSyncErrorFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val latestRecordingFailure: StateFlow<String?> = repository.latestRecordingFailureFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val metricsState: StateFlow<DashboardMetrics> = combine(
        combine(
            repository.totalCallsFlow,
            repository.incomingCallsFlow,
            repository.outgoingCallsFlow,
            repository.successfulRecordingsFlow,
        ) { total, incoming, outgoing, successful ->
            listOf(total, incoming, outgoing, successful)
        },
        combine(
            repository.failedOrBlockedFlow,
            repository.pendingUploadsFlow,
            repository.localStorageBytesFlow,
        ) { failed, pending, bytes ->
            Triple(failed, pending, bytes)
        },
    ) { callStats, storageStats ->
        DashboardMetrics(
            totalCalls = callStats[0],
            incomingCalls = callStats[1],
            outgoingCalls = callStats[2],
            successfulRecordings = callStats[3],
            failedOrBlockedRecordings = storageStats.first,
            pendingUploads = storageStats.second,
            localStorageBytes = storageStats.third,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DashboardMetrics())

    private val _compatibilityReport = MutableStateFlow(repository.inspectCompatibility())
    val compatibilityReport: StateFlow<DeviceCompatibilityReport> = _compatibilityReport.asStateFlow()

    private val _healthSnapshot = MutableStateFlow(repository.collectHealthSnapshot())
    val healthSnapshot: StateFlow<DeviceHealthSnapshot> = _healthSnapshot.asStateFlow()

    private val _feedback = MutableStateFlow<ActionFeedback>(ActionFeedback.Idle)
    val feedback: StateFlow<ActionFeedback> = _feedback.asStateFlow()

    private val _diagnosticReport = MutableStateFlow<String?>(null)
    val diagnosticReport: StateFlow<String?> = _diagnosticReport.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            repository.ensureInitialized()
            refreshDiagnostics()
            val dev = repository.deviceFlow.firstOrNull()
            if (dev?.isEnrolled == true) {
                ensureBackgroundAgentRunning()
            }
        }
    }

    fun refreshDiagnostics() {
        _compatibilityReport.value = repository.inspectCompatibility()
        _healthSnapshot.value = repository.collectHealthSnapshot()
        com.example.telephony.CallHelperNotificationManager.syncNotification(getApplication())
    }

    fun clearFeedback() {
        _feedback.value = ActionFeedback.Idle
    }

    fun setConsentAccepted(accepted: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.recordEmployeeConsent(accepted)
            _feedback.value = if (accepted) {
                ActionFeedback.Success("Privacy consent recorded.")
            } else {
                ActionFeedback.Error("Consent revoked; background monitoring disabled.")
            }
        }
    }

    fun activateWithOneTimeToken(
        enrollmentToken: String,
        onActivated: () -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _feedback.value = ActionFeedback.Loading("Activating device with one-time token...")
            val result = repository.enrollDevice(enrollmentToken = enrollmentToken)
            result.fold(
                onSuccess = { enrolled ->
                    ensureBackgroundAgentRunning()
                    _feedback.value = ActionFeedback.Success(
                        "Activated ${enrolled.deviceCode}. Running in background.",
                    )
                    launch(Dispatchers.Main) { onActivated() }
                },
                onFailure = { err ->
                    _feedback.value = ActionFeedback.Error(
                        err.message ?: "Activation failed while contacting backend.",
                    )
                },
            )
        }
    }

    fun ensureBackgroundAgentRunning() {
        val report = repository.inspectCompatibility()
        _compatibilityReport.value = report
        val cfg = configState.value
        com.example.telephony.CallHelperNotificationManager.setEnrolledState(getApplication(), true)
        syncScheduler.schedulePeriodicJobs(cfg)

        val phoneStateGranted = report.permissions.firstOrNull {
            it.permission == Manifest.permission.READ_PHONE_STATE
        }?.granted == true

        if (phoneStateGranted) {
            runCatching { PhoneStateReceiver.startMonitoringServiceIfPermitted(getApplication()) }
        }
        viewModelScope.launch(Dispatchers.IO) {
            if (repository.hasPendingSyncItems()) {
                val res = repository.processSyncQueue(ignoreBackoff = true)
                if (res.isFailure || repository.hasPendingSyncItems()) {
                    syncScheduler.triggerImmediateSync(
                        wifiOnly = cfg?.wifiOnlyUpload ?: false,
                        requireCharging = cfg?.requireChargingForUpload ?: false,
                    )
                }
            }
        }
    }

    fun triggerSyncNow() {
        viewModelScope.launch(Dispatchers.IO) {
            _feedback.value = ActionFeedback.Loading("Synchronizing queued data...")
            val result = repository.processSyncQueue(ignoreBackoff = true)
            result.fold(
                onSuccess = { count ->
                    _feedback.value = ActionFeedback.Success(
                        if (count == 0) "Background queue is up to date." else "Synchronized $count item(s).",
                    )
                },
                onFailure = { err ->
                    val cfg = configState.value
                    syncScheduler.scheduleRetryAfterDelay(
                        delaySeconds = 30L,
                        wifiOnly = cfg?.wifiOnlyUpload ?: false,
                        requireCharging = cfg?.requireChargingForUpload ?: false,
                    )
                    _feedback.value = ActionFeedback.Error(err.message ?: "Sync failed.")
                },
            )
            refreshDiagnostics()
        }
    }

    fun runUploadDiagnostics() {
        viewModelScope.launch(Dispatchers.IO) {
            _feedback.value = ActionFeedback.Loading("Running phone + server upload diagnostics...")
            val report = runCatching { repository.runLiveUploadDiagnostics() }
                .getOrElse { err -> "Diagnostics failed: ${err.message ?: err.javaClass.simpleName}" }
            _diagnosticReport.value = report
            _feedback.value = ActionFeedback.Idle
        }
    }

    fun dismissDiagnosticReport() {
        _diagnosticReport.value = null
    }

    fun stopMonitoringService() {
        val ctx = getApplication<Application>()
        val stopIntent = Intent(ctx, CallMonitorService::class.java).apply {
            action = CallMonitorService.ACTION_STOP
        }
        ctx.startService(stopIntent)
    }
}
