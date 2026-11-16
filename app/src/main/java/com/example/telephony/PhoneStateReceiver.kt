package com.example.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.example.CcmsApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class PhoneStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? CcmsApplication ?: return
        val coordinator = app.container.callEventCoordinator

        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> {
                CoroutineScope(Dispatchers.IO).launch {
                    app.container.repository.reconcileInterruptedCalls()
                    app.container.repository.logAudit(
                        eventType = "DEVICE_BOOT_COMPLETED",
                        actor = "SYSTEM_RECEIVER",
                        subjectUuid = null,
                        details = "Device rebooted; reconciled interrupted calls and scheduled WorkManager sync",
                    )
                    app.container.syncScheduler.schedulePeriodicJobs(null)
                }
            }

            TelephonyManager.ACTION_PHONE_STATE_CHANGED -> {
                val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
                @Suppress("DEPRECATION")
                val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)

                when (state) {
                    TelephonyManager.EXTRA_STATE_RINGING -> {
                        coordinator.onTelephonyRinging(incomingNumber)
                    }

                    TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                        coordinator.onTelephonyOffHook(incomingNumber)
                    }

                    TelephonyManager.EXTRA_STATE_IDLE -> {
                        coordinator.onTelephonyIdle()
                    }
                }
            }
        }
    }

    companion object {
        fun startMonitoringServiceIfPermitted(context: Context) {
            val intent = Intent(context, CallMonitorService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
