package com.example.ui.components

import android.Manifest
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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

fun hasCoreRecordingPermissions(compatibility: DeviceCompatibilityReport): Boolean {
    val core = setOf(
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.RECORD_AUDIO,
    )
    return compatibility.permissions
        .filter { it.permission in core }
        .all { it.granted }
}

@Composable
fun PermissionSetupCard(
    compatibility: DeviceCompatibilityReport,
    isPostEnrollment: Boolean,
    onRequestRuntimePermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val basicPerms = remember(compatibility) {
        val essentials = setOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.RECORD_AUDIO,
        )
        compatibility.permissions.filter { it.permission in essentials }
    }
    val allCoreGranted = remember(compatibility) { hasCoreRecordingPermissions(compatibility) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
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
                        text = if (isPostEnrollment) "Recording Permissions" else "1. Basic Permissions",
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                StatusPill(
                    label = if (allCoreGranted) "READY" else "REQUIRED",
                    color = if (allCoreGranted) StatusVerifiedEmerald else StatusWarningAmber,
                )
            }

            basicPerms.forEach { perm ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (perm.granted) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (perm.granted) StatusVerifiedEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = perm.label,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            if (!allCoreGranted) {
                Button(
                    onClick = onRequestRuntimePermissions,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("grant_permissions_button"),
                ) {
                    Text("Allow Permissions")
                }
            } else {
                OutlinedButton(
                    onClick = onRequestRuntimePermissions,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("grant_permissions_button"),
                ) {
                    Text("Permissions Granted")
                }
            }
        }
    }
}

@Composable
fun OptionalAudioBatteryDialog(
    compatibility: DeviceCompatibilityReport,
    onDismiss: () -> Unit,
    onRequestRuntimePermissions: () -> Unit,
    onRunUploadDiagnostics: () -> Unit,
    onShowDeviceReport: () -> Unit,
) {
    val context = LocalContext.current
    val coreGranted = hasCoreRecordingPermissions(compatibility)
    val batteryReady = compatibility.isBatteryOptimizationIgnored
    val overlayReady = compatibility.isOverlayPermissionGranted
    val helperReady = compatibility.hasCaptureAudioOutput || compatibility.isAccessibilityHelperEnabled

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Voice & Background Settings") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "To prevent Android/MIUI from stopping recording when minimized: allow Display Over Apps (stays ON permanently), set Battery to No Restrictions, and on Xiaomi turn ON Autostart + Lock app in Recents.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (!coreGranted) {
                    Button(
                        onClick = onRequestRuntimePermissions,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("dialog_grant_permissions_button"),
                    ) {
                        Text("Allow Phone & Mic Permissions")
                    }
                }

                if (!overlayReady) {
                    Button(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    CcmsCallAccessibilityService.openOverlaySettingsIntent(context),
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
                            .testTag("grant_overlay_exemption_button"),
                    ) {
                        Text("Allow Display Over Apps (Keep Mic Alive)")
                    }
                } else {
                    Text(
                        text = "Display Over Apps: Granted (Background Mic Exempt)",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = StatusVerifiedEmerald,
                    )
                }

                if (!batteryReady) {
                    OutlinedButton(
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
                            .testTag("disable_battery_optimization_button"),
                    ) {
                        Icon(Icons.Filled.BatteryChargingFull, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.size(8.dp))
                        Text("Allow Unrestricted Battery")
                    }
                } else {
                    Text(
                        text = "Battery optimization: Unrestricted",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = StatusVerifiedEmerald,
                    )
                }

                if (compatibility.isXiaomiHyperOs) {
                    OutlinedButton(
                        onClick = { CcmsCallAccessibilityService.openXiaomiAutostart(context) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("xiaomi_autostart_button"),
                    ) {
                        Text("Xiaomi: Turn ON Autostart")
                    }
                    OutlinedButton(
                        onClick = { CcmsCallAccessibilityService.openXiaomiBatteryNoRestrictions(context) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("xiaomi_battery_no_restrictions_button"),
                    ) {
                        Text("Xiaomi: Select 'No restrictions'")
                    }
                    Text(
                        text = "Tip for Xiaomi/Redmi: Open Recent Apps, long-press CCMS Agent, and tap Lock so minimizing never closes Call Audio Helper.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (!helperReady) {
                    OutlinedButton(
                        onClick = {
                            context.startActivity(
                                CcmsCallAccessibilityService.openAccessibilitySettingsIntent(context),
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("enable_accessibility_helper_button"),
                    ) {
                        Icon(Icons.Filled.Hearing, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.size(8.dp))
                        Text("Optional: Call Audio Helper")
                    }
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
                        Text("App Info (Restricted Settings)")
                    }
                } else {
                    Text(
                        text = "CCMS Call Audio Helper: Active",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = StatusVerifiedEmerald,
                    )
                }

                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onRunUploadDiagnostics()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("upload_diagnostics_button"),
                ) {
                    Text("Run Upload Check (Phone + Server)")
                }

                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onShowDeviceReport()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("compatibility_details_button"),
                ) {
                    Text("Technical Device Info")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        },
    )
}
