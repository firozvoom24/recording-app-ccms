package com.example.telephony

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.example.CcmsApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class PhoneStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? CcmsApplication ?: return
        val coordinator = app.container.callEventCoordinator

        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> {
                val pendingResult = goAsync()
                receiverScope.launch {
                    try {
                        withTimeoutOrNull(8_000L) {
                            app.container.repository.ensureInitialized()
                            app.container.repository.reconcileInterruptedCalls()
                            app.container.repository.logAudit(
                                eventType = "DEVICE_BOOT_COMPLETED",
                                actor = "SYSTEM_RECEIVER",
                                subjectUuid = null,
                                details = "Device rebooted; reconciled interrupted calls and scheduled WorkManager sync",
                            )
                            val device = app.container.repository.deviceFlow.firstOrNull()
                            val config = app.container.repository.configFlow.firstOrNull()
                            if (device?.isEnrolled == true) {
                                app.container.syncScheduler.schedulePeriodicJobs(config)
                                if (hasReadPhoneState(context)) {
                                    runCatching { startMonitoringServiceIfPermitted(context) }
                                }
                                if (app.container.repository.hasPendingSyncItems()) {
                                    app.container.syncScheduler.triggerImmediateSync(
                                        wifiOnly = config?.wifiOnlyUpload ?: false,
                                        requireCharging = config?.requireChargingForUpload ?: false,
                                    )
                                }
                            }
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }

            TelephonyManager.ACTION_PHONE_STATE_CHANGED -> {
                val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
                @Suppress("DEPRECATION")
                val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)

                val pendingResult = goAsync()
                receiverScope.launch {
                    try {
                        withTimeoutOrNull(8_000L) {
                            when (state) {
                                TelephonyManager.EXTRA_STATE_RINGING -> {
                                    ensureServiceIfEnrolled(app, context, callActive = false)
                                    coordinator.onTelephonyRingingSuspend(incomingNumber)
                                }

                                TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                                    ensureServiceIfEnrolled(app, context, callActive = true)
                                    coordinator.onTelephonyOffHookSuspend(incomingNumber)
                                }

                                TelephonyManager.EXTRA_STATE_IDLE -> {
                                    coordinator.onTelephonyIdleSuspend()
                                }
                            }
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    private suspend fun ensureServiceIfEnrolled(
        app: CcmsApplication,
        context: Context,
        callActive: Boolean = false,
    ) {
        if (!hasReadPhoneState(context)) return
        val device = app.container.repository.deviceFlow.firstOrNull()
        val needsStart = !CallMonitorService.isRunning.value ||
            (callActive && !CallMonitorService.hasMicrophoneForegroundType.value)
        if (device?.isEnrolled == true && needsStart) {
            runCatching { startMonitoringServiceIfPermitted(context, callActive = callActive) }
        }
    }

    companion object {
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private fun hasReadPhoneState(context: Context): Boolean {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_PHONE_STATE,
            ) == PackageManager.PERMISSION_GRANTED
        }

        fun startMonitoringServiceIfPermitted(context: Context, callActive: Boolean = false) {
            val intent = Intent(context, CallMonitorService::class.java).apply {
                putExtra(CallMonitorService.EXTRA_CALL_ACTIVE, callActive)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
