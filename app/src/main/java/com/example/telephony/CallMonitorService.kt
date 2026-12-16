package com.example.telephony

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.CcmsApplication
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class CallMonitorService : Service() {

    private var telephonyManager: TelephonyManager? = null
    private var telephonyCallback: Any? = null
    @Suppress("DEPRECATION")
    private var legacyListener: PhoneStateListener? = null
    private var accessibilityObserver: ContentObserver? = null
    @Volatile
    private var stoppedByUser = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stoppedByUser = true
            stopMonitoring()
            stopSelf()
            return START_NOT_STICKY
        }

        stoppedByUser = false
        val callActive = intent?.getBooleanExtra(EXTRA_CALL_ACTIVE, false) == true
        val notification = buildDisclosureNotification(callActive)
        var micFgsActive = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val hasMicPermission = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
            // IMPORTANT: Only hold FOREGROUND_SERVICE_TYPE_MICROPHONE during an active call.
            // Holding MICROPHONE 24/7 while idle causes Android 12-15 / MIUI to kill the app on minimize,
            // which in turn kills CCMS Call Audio Helper.
            val primaryType = if (
                callActive &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                hasMicPermission
            ) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            }
            try {
                startForeground(NOTIFICATION_ID, notification, primaryType)
                micFgsActive = callActive && hasMicPermission &&
                    (Build.VERSION.SDK_INT < Build.VERSION_CODES.R ||
                        primaryType == ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                if (!callActive || micFgsActive) {
                    _lastMicFgsError.value = null
                }
            } catch (ex: Exception) {
                micFgsActive = false
                if (callActive) {
                    _lastMicFgsError.value = "${ex.javaClass.simpleName}: ${ex.message ?: "blocked"}"
                }
                try {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                    )
                } catch (_: Exception) {
                    _hasMicrophoneForegroundType.value = false
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
            micFgsActive = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
        }

        _hasMicrophoneForegroundType.value = micFgsActive
        registerTelephonyObserver()
        registerAccessibilityObserver()
        CallHelperNotificationManager.syncNotification(this)
        _isRunning.value = true
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (stoppedByUser) return
        val hasPhoneState = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_PHONE_STATE,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPhoneState) return

        runCatching {
            val restartIntent = Intent(applicationContext, PhoneStateReceiver::class.java).apply {
                action = PhoneStateReceiver.ACTION_ENSURE_MONITOR
            }
            val flags = PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
            val pi = PendingIntent.getBroadcast(applicationContext, 4103, restartIntent, flags)
            val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            am?.set(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + 1_200L,
                pi,
            )
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        (applicationContext as? CcmsApplication)?.container?.syncScheduler?.triggerImmediateSync()
        stopMonitoring()
        stopSelf(startId)
    }

    override fun onDestroy() {
        stopMonitoring()
        super.onDestroy()
    }

    private fun registerTelephonyObserver() {
        val hasPhoneState = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_PHONE_STATE,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPhoneState) return

        val tm = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return
        telephonyManager = tm
        val coordinator = (applicationContext as CcmsApplication).container.callEventCoordinator

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (telephonyCallback == null) {
                val cb = Api31CallStateCallback(coordinator)
                telephonyCallback = cb
                tm.registerTelephonyCallback(mainExecutor, cb)
            }
        } else {
            @Suppress("DEPRECATION")
            if (legacyListener == null) {
                val listener = object : PhoneStateListener() {
                    @Deprecated("Deprecated in Java")
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                        when (state) {
                            TelephonyManager.CALL_STATE_RINGING -> coordinator.onTelephonyRinging(phoneNumber)
                            TelephonyManager.CALL_STATE_OFFHOOK -> coordinator.onTelephonyOffHook(phoneNumber)
                            TelephonyManager.CALL_STATE_IDLE -> coordinator.onTelephonyIdle()
                        }
                    }
                }
                legacyListener = listener
                tm.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
            }
        }
    }

    private fun registerAccessibilityObserver() {
        if (accessibilityObserver != null) return
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                CallHelperNotificationManager.syncNotification(this@CallMonitorService)
            }
        }
        accessibilityObserver = observer
        runCatching {
            contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                false,
                observer,
            )
        }
    }

    private fun stopMonitoring() {
        accessibilityObserver?.let { observer ->
            runCatching { contentResolver.unregisterContentObserver(observer) }
        }
        accessibilityObserver = null
        val tm = telephonyManager
        if (tm != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (telephonyCallback as? TelephonyCallback)?.let { tm.unregisterTelephonyCallback(it) }
                telephonyCallback = null
            } else {
                @Suppress("DEPRECATION")
                legacyListener?.let { tm.listen(it, PhoneStateListener.LISTEN_NONE) }
                legacyListener = null
            }
        }
        _hasMicrophoneForegroundType.value = false
        _isRunning.value = false
    }

    private fun buildDisclosureNotification(callActive: Boolean): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CcmsApplication.CHANNEL_MONITORING)
            .setSmallIcon(R.mipmap.ic_launcher_round)
            .setContentTitle(
                if (callActive) "CCMS Call Recording Active" else "CCMS Compliance Monitoring Active",
            )
            .setContentText(
                if (callActive) {
                    "Encrypting active call audio for company compliance"
                } else {
                    "Enterprise call metadata & encrypted sync engine standing by"
                },
            )
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private class Api31CallStateCallback(
        private val coordinator: CallEventCoordinator,
    ) : TelephonyCallback(), TelephonyCallback.CallStateListener {
        override fun onCallStateChanged(state: Int) {
            when (state) {
                TelephonyManager.CALL_STATE_RINGING -> coordinator.onTelephonyRinging(null)
                TelephonyManager.CALL_STATE_OFFHOOK -> coordinator.onTelephonyOffHook(null)
                TelephonyManager.CALL_STATE_IDLE -> coordinator.onTelephonyIdle()
            }
        }
    }

    companion object {
        const val ACTION_STOP = "com.example.action.STOP_CALL_MONITOR"
        const val EXTRA_CALL_ACTIVE = "com.example.extra.CALL_ACTIVE"
        private const val NOTIFICATION_ID = 4102

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _hasMicrophoneForegroundType = MutableStateFlow(false)
        val hasMicrophoneForegroundType: StateFlow<Boolean> = _hasMicrophoneForegroundType.asStateFlow()

        private val _lastMicFgsError = MutableStateFlow<String?>(null)
        val lastMicFgsError: StateFlow<String?> = _lastMicFgsError.asStateFlow()
    }
}
