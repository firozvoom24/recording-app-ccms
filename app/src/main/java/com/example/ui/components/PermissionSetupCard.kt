package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.recording.DeviceCompatibilityReport
import com.example.telephony.CcmsCallAccessibilityService
import com.example.ui.theme.StatusVerifiedEmerald
import com.example.ui.theme.StatusWarningAmber

@Composable
fun PermissionSetupCard(
    compatibility: DeviceCompatibilityReport,
    isPostEnrollment: Boolean,
    onRequestRuntimePermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val runtimePerms = remember(compatibility) {
        compatibility.permissions.filter { !it.privilegedSystemOnly }
    }
    val allRuntimeGranted = runtimePerms.all { it.granted }
    val batteryReady = compatibility.isBatteryOptimizationIgnored
    val audioHelperReady = compatibility.hasCaptureAudioOutput || compatibility.isAccessibilityHelperEnabled
    val autoRevokeReady = compatibility.isAutoRevokeExempt

    val missingSteps = listOf(allRuntimeGranted, batteryReady, audioHelperReady).count { !it }
    var showXiaomiAdvanced by remember(compatibility.isAccessibilityHelperEnabled, batteryReady) {
        mutableStateOf(
            compatibility.isXiaomiHyperOs && (!audioHelperReady || !batteryReady || !isPostEnrollment),
        )
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.VerifiedUser,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = if (isPostEnrollment) "Permissions & Background Guard" else "1. Guided App Setup",
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                StatusPill(
                    label = if (missingSteps == 0) "READY" else "$missingSteps STEP${if (missingSteps > 1) "S" else ""} LEFT",
                    color = if (missingSteps == 0) StatusVerifiedEmerald else StatusWarningAmber,
                )
            }

            // STEP 1: Runtime Phone & Audio Permissions
            StepStatusRow(
                done = allRuntimeGranted,
                title = "Step 1 · Phone, Call Log, Audio & Notifications",
                subtitle = if (allRuntimeGranted) {
                    "All required runtime permissions granted"
                } else {
                    val missing = runtimePerms.filter { !it.granted }.joinToString(", ") { it.label }
                    "Missing: $missing"
                },
            )
            if (!allRuntimeGranted || !isPostEnrollment) {
                if (!allRuntimeGranted) {
                    Button(
                        onClick = onRequestRuntimePermissions,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("grant_permissions_button"),
                    ) {
                        Text("1. Grant Phone & Audio Permissions")
                    }
                } else {
                    OutlinedButton(
                        onClick = onRequestRuntimePermissions,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("grant_permissions_button"),
                    ) {
                        Text("1. Phone & Audio Permissions Granted")
                    }
                }
            }

            // STEP 2: Unrestricted Battery Optimization
            StepStatusRow(
                done = batteryReady,
                title = "Step 2 · Battery Unrestricted (Keep Helper Alive)",
                subtitle = if (batteryReady) {
                    "Android battery optimization is Unrestricted"
                } else {
                    "Tap below and choose Allow so OS does not kill background recording"
                },
            )
            if (!batteryReady) {
                Button(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                CcmsCallAccessibilityService.openBatteryOptimizationSettingsIntent(context),
                            )
                        }.onFailure {
                            context.startActivity(
                                CcmsCallAccessibilityService.openAppInfoSettingsIntent(context),
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag(if (isPostEnrollment) "disable_battery_optimization_button" else "setup_battery_optimization_button"),
                ) {
                    Icon(Icons.Filled.BatteryChargingFull, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.size(8.dp))
                    Text("2. Allow Unrestricted Battery")
                }
            }

            // Xiaomi HyperOS / MIUI Anti-Kill Guard
            if (compatibility.isXiaomiHyperOs) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = StatusWarningAmber.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, StatusWarningAmber.copy(alpha = 0.35f)),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Security,
                                    contentDescription = null,
                                    tint = StatusWarningAmber,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "Xiaomi HyperOS / MIUI Keep-Alive",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            TextButton(
                                onClick = { showXiaomiAdvanced = !showXiaomiAdvanced },
                                modifier = Modifier.testTag("toggle_xiaomi_guard_button"),
                            ) {
                                Text(if (showXiaomiAdvanced) "Hide" else "Setup")
                            }
                        }
                        if (showXiaomiAdvanced) {
                            Text(
                                text = "HyperOS disables Accessibility Helper after a few minutes unless Background Autostart is ON and Battery Saver is set to No restrictions.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(
                                onClick = { CcmsCallAccessibilityService.openXiaomiAutostart(context) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("xiaomi_autostart_button"),
                            ) {
                                Text("Enable Background Autostart")
                            }
                            OutlinedButton(
                                onClick = { CcmsCallAccessibilityService.openXiaomiBatteryNoRestrictions(context) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("xiaomi_battery_no_restrictions_button"),
                            ) {
                                Text("Set HyperOS Battery -> No Restrictions")
                            }
                        }
                    }
                }
            }

            if (!autoRevokeReady) {
                OutlinedButton(
                    onClick = { CcmsCallAccessibilityService.openAutoRevokeOrAppInfo(context) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("disable_auto_revoke_button"),
                ) {
                    Text("Turn OFF 'Pause app activity if unused'")
                }
            }

            // STEP 3: Call Audio Helper (Accessibility) + Restricted Settings Guide
            StepStatusRow(
                done = audioHelperReady,
                title = "Step 3 · Call Audio Helper (Accessibility)",
                subtitle = when {
                    compatibility.hasCaptureAudioOutput -> "System CAPTURE_AUDIO_OUTPUT active"
                    compatibility.isAccessibilityHelperEnabled -> "CCMS Call Audio Helper is ON"
                    else -> "Required on Android 12–15 so call audio captures reliably"
                },
            )

            if (!audioHelperReady) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (compatibility.isXiaomiHyperOs) {
                                "If you see 'Controlled by restricted setting' or 'App was denied access':\n1) Tap 'B. Open Accessibility' once (then tap Close)\n2) Tap 'A. Allow Restricted Settings' -> scroll to bottom (or ⋮) -> enable 'Allow restricted settings'\n3) Tap 'B. Open Accessibility' again -> turn ON CCMS Call Audio Helper."
                            } else {
                                "If Accessibility shows 'Restricted setting': first tap 'A. Allow Restricted Settings' -> tap ⋮ (top right) -> 'Allow restricted settings', then tap 'B. Open Accessibility'."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = {
                                context.startActivity(
                                    CcmsCallAccessibilityService.openAppInfoSettingsIntent(context),
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("unlock_restricted_settings_button"),
                        ) {
                            Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(8.dp))
                            Text("A. Allow Restricted Settings (App Info)")
                        }
                        Button(
                            onClick = {
                                context.startActivity(
                                    CcmsCallAccessibilityService.openAccessibilitySettingsIntent(context),
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag(if (isPostEnrollment) "enable_accessibility_helper_button" else "open_accessibility_button"),
                        ) {
                            Icon(Icons.Filled.Hearing, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(8.dp))
                            Text("B. Open Accessibility -> Call Audio Helper")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StepStatusRow(
    done: Boolean,
    title: String,
    subtitle: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = if (done) Icons.Filled.CheckCircle else Icons.Filled.Warning,
            contentDescription = if (done) "Completed" else "Action needed",
            tint = if (done) StatusVerifiedEmerald else StatusWarningAmber,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
