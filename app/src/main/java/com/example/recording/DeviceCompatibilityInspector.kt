package com.example.recording

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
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
        val isBatteryIgnored = checkBatteryOptimizationIgnored()
        val isXiaomi = checkIsXiaomiHyperOs()
        val isAutoRevokeExempt = checkIsAutoRevokeWhitelisted()

        val captureAudioGranted = isGranted(Manifest.permission.CAPTURE_AUDIO_OUTPUT)
        val recordAudioGranted = isGranted(Manifest.permission.RECORD_AUDIO)
        val readPhoneStateGranted = isGranted(Manifest.permission.READ_PHONE_STATE)
        val readCallLogGranted = isGranted(Manifest.permission.READ_CALL_LOG)
        val readPhoneNumbersGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            isGranted(Manifest.permission.READ_PHONE_NUMBERS)
        } else {
            readPhoneStateGranted
        }
        val postNotificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            isGranted(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }

        val permissions = listOf(
            PermissionStatusItem(
                permission = Manifest.permission.READ_PHONE_STATE,
                label = "Phone State",
                granted = readPhoneStateGranted,
                requiredFor = "Detect cellular call ringing, off-hook, and idle states",
            ),
            PermissionStatusItem(
                permission = Manifest.permission.RECORD_AUDIO,
                label = "Microphone / Audio",
                granted = recordAudioGranted,
                requiredFor = "Required audio capture permission",
            ),
            PermissionStatusItem(
                permission = Manifest.permission.READ_CALL_LOG,
                label = "Call Log",
                granted = readCallLogGranted,
                requiredFor = "Resolve exact dialed and incoming caller phone numbers",
            ),
            PermissionStatusItem(
                permission = "android.permission.READ_PHONE_NUMBERS",
                label = "Phone Numbers",
                granted = readPhoneNumbersGranted,
                requiredFor = "Identify device SIM mobile number (Caller/Receiver)",
            ),
            PermissionStatusItem(
                permission = "android.permission.POST_NOTIFICATIONS",
                label = "Notifications",
                granted = postNotificationsGranted,
                requiredFor = "Display transparent foreground call monitoring disclosure",
            ),
            PermissionStatusItem(
                permission = Manifest.permission.CAPTURE_AUDIO_OUTPUT,
                label = "Capture Audio Output (System)",
                granted = captureAudioGranted,
                requiredFor = "Privileged OEM VOICE_CALL capture (optional when Accessibility Helper is active)",
                privilegedSystemOnly = true,
            ),
        )

        val (state, reason, blocker) = evaluateCapability(
            hasTelephony = hasTelephony,
            readPhoneStateGranted = readPhoneStateGranted,
            recordAudioGranted = recordAudioGranted,
            captureAudioGranted = captureAudioGranted,
            isAccessibilityEnabled = isAccessibilityEnabled,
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
            return if (isAccessibilityEnabled) {
                Triple(
                    RecordingCapabilityState.ACCESSIBILITY_ASSISTED,
                    "CCMS Call Audio Accessibility Helper is active on Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}). Using third-party audio capture (VOICE_RECOGNITION / VOICE_COMMUNICATION / MIC); remote caller volume depends on device OEM mixer.",
                    null,
                )
            } else {
                Triple(
                    RecordingCapabilityState.MIC_FALLBACK,
                    "System CAPTURE_AUDIO_OUTPUT is unavailable and Accessibility Call Audio Helper is off. Attempting microphone fallback; enable CCMS Call Audio Helper in Accessibility Settings for better Android 12–15 third-party capture.",
                    "Enable CCMS Call Audio Helper in Android Accessibility Settings.",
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                list.add(Manifest.permission.READ_PHONE_NUMBERS)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                list.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            return list.toTypedArray()
        }
    }
}
