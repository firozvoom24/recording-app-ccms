package com.example.recording

enum class RecordingCapabilityState {
    SUPPORTED,
    ACCESSIBILITY_ASSISTED,
    MIC_FALLBACK,
    UNSUPPORTED,
    PERMISSION_REQUIRED,
    OEM_INTEGRATION_REQUIRED,
    TESTING_REQUIRED,
    RECORDING_FAILED,
}

data class PermissionStatusItem(
    val permission: String,
    val label: String,
    val granted: Boolean,
    val requiredFor: String,
    val privilegedSystemOnly: Boolean = false,
)

data class DeviceCompatibilityReport(
    val generatedAtUtc: Long,
    val manufacturer: String,
    val brand: String,
    val model: String,
    val deviceName: String,
    val androidVersion: String,
    val apiLevel: Int,
    val hasTelephonyHardware: Boolean,
    val isDeviceOwner: Boolean,
    val isDeviceAdminActive: Boolean,
    val isDefaultDialer: Boolean,
    val hasCaptureAudioOutput: Boolean,
    val isAccessibilityHelperEnabled: Boolean = false,
    val isOverlayPermissionGranted: Boolean = false,
    val isBatteryOptimizationIgnored: Boolean = false,
    val isXiaomiHyperOs: Boolean = false,
    val isAutoRevokeExempt: Boolean = true,
    val hasVerifiedTwoWayHardwareTest: Boolean,
    val capabilityState: RecordingCapabilityState,
    val technicalReason: String,
    val unblockDependency: String?,
    val permissions: List<PermissionStatusItem>,
) {
    fun toMarkdownReport(): String = buildString {
        appendLine("# CCMS Device Compatibility & Recording Feasibility Report")
        appendLine("- Manufacturer: $manufacturer ($brand)")
        appendLine("- Model / Device: $model ($deviceName)")
        appendLine("- Android OS: Android $androidVersion (API $apiLevel)")
        appendLine("- Telephony Hardware Present: $hasTelephonyHardware")
        appendLine("- Device Owner Provisioned: $isDeviceOwner")
        appendLine("- Device Admin Active: $isDeviceAdminActive")
        appendLine("- Default Dialer Role Held: $isDefaultDialer")
        appendLine("- Privileged CAPTURE_AUDIO_OUTPUT: $hasCaptureAudioOutput")
        appendLine("- Accessibility Call Audio Helper: $isAccessibilityHelperEnabled")
        appendLine("- Display Over Other Apps (Overlay FGS Exemption): $isOverlayPermissionGranted")
        appendLine("- Battery Optimization Unrestricted: $isBatteryOptimizationIgnored")
        appendLine("- Auto-Revoke / Pause Unused Exempt: $isAutoRevokeExempt")
        appendLine("- Xiaomi / HyperOS Device: $isXiaomiHyperOs")
        appendLine("- Verified 2-Way Call Audio Test: $hasVerifiedTwoWayHardwareTest")
        appendLine("- Capability State: $capabilityState")
        appendLine("- Technical Reason: $technicalReason")
        if (!unblockDependency.isNullOrBlank()) {
            appendLine("- Unblock Requirement: $unblockDependency")
        }
        appendLine()
        appendLine("## Permission Matrix")
        permissions.forEach { p ->
            val state = if (p.granted) "GRANTED" else if (p.privilegedSystemOnly) "PRIVILEGED_BLOCKED" else "MISSING"
            appendLine("- ${p.label} (${p.permission}): $state — ${p.requiredFor}")
        }
    }
}
