package com.example.telephony

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lightweight AccessibilityService that enables Android 10–15 background call-audio capture
 * exemption (same mechanism used by Cube ACR / ACR Phone helpers). It never reads window content.
 */
class CcmsCallAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        _isConnected.value = true
        CallHelperNotificationManager.syncNotification(this, helperActiveOverride = true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally minimal; does not inspect UI hierarchy or screen text.
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onUnbind(intent: Intent?): Boolean {
        _isConnected.value = false
        CallHelperNotificationManager.syncNotification(this, helperActiveOverride = false)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        _isConnected.value = false
        CallHelperNotificationManager.syncNotification(this)
        super.onDestroy()
    }

    companion object {
        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun isHelperProcess(context: Context): Boolean {
            val processName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                android.app.Application.getProcessName()
            } else {
                val pid = android.os.Process.myPid()
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
                am?.runningAppProcesses?.firstOrNull { it.pid == pid }?.processName
            }
            return processName?.endsWith(":helper") == true
        }

        fun isEnabled(context: Context): Boolean {
            val enabledInSettings = try {
                val expected = ComponentName(context, CcmsCallAccessibilityService::class.java)
                val enabled = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                ) ?: ""
                val splitter = TextUtils.SimpleStringSplitter(':')
                splitter.setString(enabled)
                var found = false
                while (splitter.hasNext()) {
                    val component = ComponentName.unflattenFromString(splitter.next())
                    if (component == expected) {
                        found = true
                        break
                    }
                }
                found
            } catch (_: Exception) {
                false
            }
            return enabledInSettings || _isConnected.value
        }

        fun openAccessibilitySettingsIntent(context: Context? = null): Intent {
            return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                if (context != null) {
                    val component = ComponentName(context, CcmsCallAccessibilityService::class.java).flattenToString()
                    putExtra(":settings:fragment_args_key", component)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        fun openOverlaySettingsIntent(context: Context): Intent {
            return Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        @SuppressLint("BatteryLife")
        fun openBatteryOptimizationSettingsIntent(context: Context): Intent {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            } else {
                Intent(Settings.ACTION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
        }

        fun openAppInfoSettingsIntent(context: Context): Intent {
            return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        fun openXiaomiBatteryNoRestrictions(context: Context) {
            val appLabel = runCatching {
                val ai = context.applicationInfo
                context.packageManager.getApplicationLabel(ai).toString()
            }.getOrDefault("CCMS Agent")

            val candidates = listOf(
                Intent().apply {
                    component = ComponentName(
                        "com.miui.powerkeeper",
                        "com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
                    )
                    putExtra("package_name", context.packageName)
                    putExtra("package_label", appLabel)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
                openAppInfoSettingsIntent(context),
            )
            launchFirstResolved(context, candidates)
        }

        fun openXiaomiAutostart(context: Context) {
            val candidates = listOf(
                Intent().apply {
                    component = ComponentName(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.autostart.AutoStartManagementActivity",
                    )
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
                Intent("miui.intent.action.OP_AUTO_START").apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
                openAppInfoSettingsIntent(context),
            )
            launchFirstResolved(context, candidates)
        }

        fun openAutoRevokeOrAppInfo(context: Context) {
            val candidates = mutableListOf<Intent>()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                candidates.add(
                    Intent(Intent.ACTION_AUTO_REVOKE_PERMISSIONS).apply {
                        data = Uri.parse("package:${context.packageName}")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
            }
            candidates.add(openAppInfoSettingsIntent(context))
            launchFirstResolved(context, candidates)
        }

        private fun launchFirstResolved(context: Context, candidates: List<Intent>) {
            for (intent in candidates) {
                try {
                    if (intent.resolveActivity(context.packageManager) != null) {
                        context.startActivity(intent)
                        return
                    }
                } catch (_: Exception) {
                    // Try next fallback
                }
            }
            runCatching { context.startActivity(openAppInfoSettingsIntent(context)) }
        }
    }
}
