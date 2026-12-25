package com.example.recording

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat
import com.example.emm.CcmsDeviceAdminReceiver
import com.example.telephony.CcmsCallAccessibilityService

class DeviceCompatibilityInspector(
    private val context: Context,
) {
    fun inspect(hasVerifiedTwoWayTest: Boolean = false): DeviceCompatibilityReport {
        val pm = context.packageManager
        val hasTelephony = pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        val adminComponent = ComponentName(context, CcmsDeviceAdminReceiver::class.java)
        val isDeviceOwner = runCatching {
            dpm?.isDeviceOwnerApp(context.packageName) == true
        }.getOrDefault(false)
        val isDeviceAdminActive = runCatching {
            dpm?.isAdminActive(adminComponent) == true
        }.getOrDefault(false)

        val isDefaultDialer = checkIsDefaultDialer()
        val isAccessibilityEnabled = CcmsCallAccessibilityService.isEnabled(context)
        val isOverlayGranted = checkOverlayGranted()
        val isBatteryIgnored = checkBatteryOptimizationIgnored()
        val isXiaomi = checkIsXiaomiHyperOs()
        val isAutoRevokeExempt = checkIsAutoRevokeWhitelisted()

        val captureAudioGranted = isGranted(Manifest.permission.CAPTURE_AUDIO_OUTPUT)
        val recordAudioGranted = isGranted(Manifest.permission.RECORD_AUDIO)
        val readPhoneStateGranted = isGranted(Manifest.permission.READ_PHONE_STATE)
        val readCallLogGranted = isGranted(Manifest.permission.READ_CALL_LOG)
        val postNotificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            isGranted(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }

        val permissions = listOf(
            PermissionStatusItem(
                permission = Manifest.permission.READ_PHONE_STATE,
                label = "Phone & Call Detection",
                granted = readPhoneStateGranted,
                requiredFor = "Detect incoming and outgoing calls",
            ),
            PermissionStatusItem(
                permission = Manifest.permission.READ_CALL_LOG,
                label = "Call Log (Caller Number)",
                granted = readCallLogGranted,
                requiredFor = "Identify caller and receiver phone numbers",
            ),
            PermissionStatusItem(
                permission = Manifest.permission.RECORD_AUDIO,
                label = "Microphone (Call Audio)",
                granted = recordAudioGranted,
                requiredFor = "Record call audio",
            ),
            PermissionStatusItem(
                permission = "android.permission.POST_NOTIFICATIONS",
                label = "Notifications (Optional)",
                granted = postNotificationsGranted,
                requiredFor = "Show background status notification",
            ),
            PermissionStatusItem(
                permission = Manifest.permission.CAPTURE_AUDIO_OUTPUT,
                label = "System Line Capture",
                granted = captureAudioGranted,
                requiredFor = "Optional privileged OEM capture",
                privilegedSystemOnly = true,
            ),
        )

        val (state, reason, blocker) = evaluateCapability(
            hasTelephony = hasTelephony,
            readPhoneStateGranted = readPhoneStateGranted,
            recordAudioGranted = recordAudioGranted,
            captureAudioGranted = captureAudioGranted,
            isAccessibilityEnabled = isAccessibilityEnabled,
            isOverlayGranted = isOverlayGranted,
            hasVerifiedTwoWayTest = hasVerifiedTwoWayTest,
        )

        return DeviceCompatibilityReport(
            generatedAtUtc = System.currentTimeMillis(),
            manufacturer = Build.MANUFACTURER,
            brand = Build.BRAND,
            model = Build.MODEL,
            deviceName = Build.DEVICE,
            androidVersion = Build.VERSION.RELEASE ?: "unknown",
            apiLevel = Build.VERSION.SDK_INT,
            hasTelephonyHardware = hasTelephony,
            isDeviceOwner = isDeviceOwner,
            isDeviceAdminActive = isDeviceAdminActive,
            isDefaultDialer = isDefaultDialer,
            hasCaptureAudioOutput = captureAudioGranted,
            isAccessibilityHelperEnabled = isAccessibilityEnabled,
            isOverlayPermissionGranted = isOverlayGranted,
            isBatteryOptimizationIgnored = isBatteryIgnored,
            isXiaomiHyperOs = isXiaomi,
            isAutoRevokeExempt = isAutoRevokeExempt,
            hasVerifiedTwoWayHardwareTest = hasVerifiedTwoWayTest,
            capabilityState = state,
            technicalReason = reason,
            unblockDependency = blocker,
            permissions = permissions,
        )
    }

    private fun evaluateCapability(
        hasTelephony: Boolean,
        readPhoneStateGranted: Boolean,
        recordAudioGranted: Boolean,
        captureAudioGranted: Boolean,
        isAccessibilityEnabled: Boolean,
        isOverlayGranted: Boolean,
        hasVerifiedTwoWayTest: Boolean,
    ): Triple<RecordingCapabilityState, String, String?> {
        if (!hasTelephony) {
            return Triple(
                RecordingCapabilityState.UNSUPPORTED,
                "Device reports no cellular telephony hardware (FEATURE_TELEPHONY=false).",
                "Provision on cellular-capable Android hardware.",
            )
        }
        if (!readPhoneStateGranted || !recordAudioGranted) {
            return Triple(
                RecordingCapabilityState.PERMISSION_REQUIRED,
                "Runtime permissions READ_PHONE_STATE and/or RECORD_AUDIO have not been granted yet.",
                "Grant Phone State and Audio permissions during setup.",
            )
        }
        if (!captureAudioGranted) {
            return when {
                isAccessibilityEnabled -> Triple(
                    RecordingCapabilityState.ACCESSIBILITY_ASSISTED,
                    "CCMS Call Audio Helper is active on Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}). Microphone sources can be tested, but two-way call audio requires privileged system access.",
                    null,
                )
                isOverlayGranted -> Triple(
                    RecordingCapabilityState.MIC_FALLBACK,
                    "Display Over Other Apps is active on Android ${Build.VERSION.SDK_INT}; background microphone foreground service is exempted even without Accessibility Helper.",
                    null,
                )
                else -> Triple(
                    RecordingCapabilityState.MIC_FALLBACK,
                    "Display Over Other Apps and Call Audio Helper are off. Enable them to improve background microphone access; call audio capture remains device-dependent.",
                    "Allow Display Over Other Apps and enable Call Audio Helper, then test on this device.",
                )
            }
        }
        if (!hasVerifiedTwoWayTest) {
            return Triple(
                RecordingCapabilityState.TESTING_REQUIRED,
                "CAPTURE_AUDIO_OUTPUT is granted on ${Build.MANUFACTURER} ${Build.MODEL}. Live cellular verification of both uplink and downlink channels is required before marking SUPPORTED.",
                "Run incoming and outgoing cellular call verification on this hardware.",
            )
        }
        return Triple(
            RecordingCapabilityState.SUPPORTED,
            "Privileged audio capture and two-way cellular recording verified on ${Build.MANUFACTURER} ${Build.MODEL}.",
            null,
        )
    }

    private fun isGranted(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun checkIsDefaultDialer(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val roleManager = context.getSystemService(RoleManager::class.java)
                roleManager?.isRoleHeld(RoleManager.ROLE_DIALER) == true
            } else {
                val telecom = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                telecom?.defaultDialerPackage == context.packageName
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun checkBatteryOptimizationIgnored(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        } catch (_: Exception) {
            false
        }
    }

    private fun checkOverlayGranted(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        return runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
    }

    private fun checkIsAutoRevokeWhitelisted(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true
        return try {
            context.packageManager.isAutoRevokeWhitelisted
        } catch (_: Exception) {
            true
        }
    }

    private fun checkIsXiaomiHyperOs(): Boolean {
        val mfr = Build.MANUFACTURER.orEmpty().lowercase()
        val brand = Build.BRAND.orEmpty().lowercase()
        val display = Build.DISPLAY.orEmpty().lowercase()
        return mfr.contains("xiaomi") ||
            mfr.contains("redmi") ||
            mfr.contains("poco") ||
            brand.contains("xiaomi") ||
            brand.contains("redmi") ||
            brand.contains("poco") ||
            display.contains("hyperos") ||
            display.contains("miui")
    }

    companion object {
        fun requiredRuntimePermissions(): Array<String> {
            val list = mutableListOf(
                Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.READ_CALL_LOG,
                Manifest.permission.RECORD_AUDIO,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                list.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            return list.toTypedArray()
        }
    }
}
