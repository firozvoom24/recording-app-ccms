package com.example.telephony

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.CcmsApplication
import com.example.MainActivity
import com.example.R

object CallHelperNotificationManager {
    private const val PREFS_NAME = "ccms_helper_prefs"
    private const val KEY_ENROLLED = "is_enrolled"
    private const val FLAG_FILE_NAME = "ccms_enrolled.flag"
    const val NOTIFICATION_ID_HELPER_ALERT = 4109

    fun setEnrolledState(context: Context, isEnrolled: Boolean) {
        val appCtx = context.applicationContext
        runCatching {
            val flagFile = java.io.File(appCtx.filesDir, FLAG_FILE_NAME)
            if (isEnrolled) {
                if (!flagFile.exists()) flagFile.createNewFile()
            } else {
                if (flagFile.exists()) flagFile.delete()
            }
        }
        appCtx
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENROLLED, isEnrolled)
            .apply()
        syncNotification(appCtx, isEnrolledOverride = isEnrolled)
    }

    fun isEnrolledCached(context: Context): Boolean {
        val appCtx = context.applicationContext
        val flagExists = runCatching {
            java.io.File(appCtx.filesDir, FLAG_FILE_NAME).exists()
        }.getOrDefault(false)
        return flagExists || appCtx
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENROLLED, false)
    }

    fun ensureAlertChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val existing = nm.getNotificationChannel(CcmsApplication.CHANNEL_HELPER_ALERT)
            if (existing == null) {
                val channel = NotificationChannel(
                    CcmsApplication.CHANNEL_HELPER_ALERT,
                    context.getString(R.string.notification_channel_helper_alert),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = context.getString(R.string.notification_channel_helper_alert_desc)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    fun syncNotification(
        context: Context,
        isEnrolledOverride: Boolean? = null,
        helperActiveOverride: Boolean? = null,
    ) {
        val appCtx = context.applicationContext
        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val enrolled = isEnrolledOverride ?: isEnrolledCached(appCtx)
        if (!enrolled) {
            nm.cancel(NOTIFICATION_ID_HELPER_ALERT)
            return
        }

        val hasCaptureAudioOutput = ContextCompat.checkSelfPermission(
            appCtx,
            Manifest.permission.CAPTURE_AUDIO_OUTPUT,
        ) == PackageManager.PERMISSION_GRANTED
        if (hasCaptureAudioOutput) {
            nm.cancel(NOTIFICATION_ID_HELPER_ALERT)
            return
        }

        val helperActive = helperActiveOverride ?: CcmsCallAccessibilityService.isEnabled(appCtx)
        if (helperActive) {
            nm.cancel(NOTIFICATION_ID_HELPER_ALERT)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val hasNotifyPermission = ContextCompat.checkSelfPermission(
                appCtx,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasNotifyPermission) return
        }

        ensureAlertChannel(appCtx)

        val alreadyPosted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                nm.activeNotifications.any { it.id == NOTIFICATION_ID_HELPER_ALERT }
            }.getOrDefault(false)
        } else {
            false
        }
        if (alreadyPosted) {
            return
        }

        val settingsIntent = CcmsCallAccessibilityService.openAccessibilitySettingsIntent(appCtx)
        val settingsPendingIntent = PendingIntent.getActivity(
            appCtx,
            NOTIFICATION_ID_HELPER_ALERT,
            settingsIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val openAppIntent = android.content.Intent(appCtx, MainActivity::class.java).apply {
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            appCtx,
            NOTIFICATION_ID_HELPER_ALERT + 1,
            openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val bodyText =
            "CCMS Call Audio Helper is OFF. Tap to activate Accessibility so caller & receiver call voices can record."

        val notification = NotificationCompat.Builder(appCtx, CcmsApplication.CHANNEL_HELPER_ALERT)
            .setSmallIcon(R.mipmap.ic_launcher_round)
            .setContentTitle("Activate Call Audio Helper")
            .setContentText("CCMS Call Audio Helper is OFF. Tap to enable in Accessibility.")
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(settingsPendingIntent)
            .addAction(0, "Enable Helper", settingsPendingIntent)
            .addAction(0, "Open App", openAppPendingIntent)
            .build()

        runCatching {
            nm.notify(NOTIFICATION_ID_HELPER_ALERT, notification)
        }
    }
}
