package com.example.ui.screens

import android.app.Activity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Minimize
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp
import com.example.data.local.entity.DeviceEntity
import com.example.data.repository.DashboardMetrics
import com.example.recording.DeviceCompatibilityReport
import com.example.telephony.CcmsCallAccessibilityService
import com.example.ui.ActionFeedback
import com.example.ui.components.FeedbackBanner
import com.example.ui.components.KeyValueRow
import com.example.ui.components.StatusPill
import com.example.ui.components.capabilityColor
import com.example.ui.components.formatUtcTimestamp
import com.example.ui.theme.StatusVerifiedEmerald
import com.example.ui.theme.StatusWarningAmber

@Composable
fun BackgroundAgentScreen(
    device: DeviceEntity?,
    metrics: DashboardMetrics,
    compatibility: DeviceCompatibilityReport,
    monitoringRunning: Boolean,
    latestSyncError: String?,
    diagnosticReport: String?,
    feedback: ActionFeedback,
    onDismissFeedback: () -> Unit,
    onSyncNow: () -> Unit,
    onRunUploadDiagnostics: () -> Unit,
    onDismissDiagnosticReport: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    var showCompatibilityDialog by remember { mutableStateOf(false) }
    val capColor = capabilityColor(compatibility.capabilityState)

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            FeedbackBanner(feedback = feedback, onDismiss = onDismissFeedback)

            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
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
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = "Background agent active",
                                tint = StatusVerifiedEmerald,
                                modifier = Modifier.size(28.dp),
                            )
                            Column {
                                Text(
                                    text = "Running in Background",
                                    style = MaterialTheme.typography.titleLarge,
                                )
                                Text(
                                    text = device?.assignedEmployeeName ?: device?.deviceCode ?: "Activated",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        StatusPill(
                            label = if (monitoringRunning) "ACTIVE" else "STANDBY",
                            color = if (monitoringRunning) StatusVerifiedEmerald else StatusWarningAmber,
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    KeyValueRow("Background Monitor", if (monitoringRunning) "Running (Foreground Notification)" else "Scheduled via Receiver/WorkManager")
                    KeyValueRow("Recording Capability", compatibility.capabilityState.name)
                    KeyValueRow(
                        "Call Audio Helper",
                        if (compatibility.hasCaptureAudioOutput) {
                            "System Privileged (VOICE_CALL)"
                        } else if (compatibility.isAccessibilityHelperEnabled) {
                            "Enabled (Accessibility)"
                        } else {
                            "Off (Mic Fallback)"
                        },
                    )
                    KeyValueRow(
                        "Battery Protection",
                        if (compatibility.isBatteryOptimizationIgnored) {
                            "Unrestricted (Protected)"
                        } else {
                            "Optimized (May kill Helper)"
                        },
                    )
                    KeyValueRow("Pending Uploads", metrics.pendingUploads.toString())
                    KeyValueRow("Last Sync", formatUtcTimestamp(device?.lastSyncUtc), monospace = true)
                    KeyValueRow("Last Heartbeat", formatUtcTimestamp(device?.lastHeartbeatUtc), monospace = true)

                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = capColor.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, capColor.copy(alpha = 0.45f)),
                    ) {
                        Text(
                            text = "${compatibility.capabilityState.name}: ${compatibility.technicalReason}",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(10.dp),
                        )
                    }

                    if (metrics.pendingUploads > 0 || !latestSyncError.isNullOrBlank()) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = StatusWarningAmber.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, StatusWarningAmber.copy(alpha = 0.5f)),
                        ) {
                            val msg = if (!latestSyncError.isNullOrBlank()) {
                                "Last upload sync error: $latestSyncError"
                            } else {
                                "${metrics.pendingUploads} item(s) waiting to upload — tap Sync to upload immediately."
                            }
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }

                    if (!compatibility.isBatteryOptimizationIgnored) {
                        OutlinedButton(
                            onClick = {
                                try {
                                    context.startActivity(
                                        CcmsCallAccessibilityService.openBatteryOptimizationSettingsIntent(context),
                                    )
                                } catch (_: Exception) {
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
                            Text("Set Battery to Unrestricted (Keep Helper ON)")
                        }
                    }

                    if (!compatibility.isAccessibilityHelperEnabled && !compatibility.hasCaptureAudioOutput) {
                        OutlinedButton(
                            onClick = {
                                context.startActivity(CcmsCallAccessibilityService.openAccessibilitySettingsIntent())
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("enable_accessibility_helper_button"),
                        ) {
                            Text("Enable Call Audio Helper (Accessibility)")
                        }
                        Text(
                            text = "If Accessibility turns off or is greyed out on Android 13–15: open App Info -> 3 dots (top right) -> Allow restricted settings, and set Battery to Unrestricted.",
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
                                .testTag("open_app_info_button"),
                        ) {
                            Text("Open App Info (Restricted Settings / Autostart)")
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Button(
                        onClick = { activity?.moveTaskToBack(true) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("move_to_background_button"),
                    ) {
                        Icon(Icons.Filled.Minimize, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.size(8.dp))
                        Text("Minimize to Background")
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = onSyncNow,
                            enabled = feedback !is ActionFeedback.Loading,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("sync_now_button"),
                        ) {
                            Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Sync")
                        }
                        OutlinedButton(
                            onClick = { showCompatibilityDialog = true },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("compatibility_details_button"),
                        ) {
                            Text("Device Status")
                        }
                    }

                    OutlinedButton(
                        onClick = onRunUploadDiagnostics,
                        enabled = feedback !is ActionFeedback.Loading,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("upload_diagnostics_button"),
                    ) {
                        Text("Run Upload Diagnostics (Phone + Server)")
                    }
                }
            }
        }
    }

    if (showCompatibilityDialog) {
        AlertDialog(
            onDismissRequest = { showCompatibilityDialog = false },
            title = { Text("Device Compatibility") },
            text = {
                Text(
                    text = compatibility.toMarkdownReport(),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = { showCompatibilityDialog = false }) {
                    Text("Close")
                }
            },
        )
    }

    if (diagnosticReport != null) {
        AlertDialog(
            onDismissRequest = onDismissDiagnosticReport,
            title = { Text("Upload Diagnostics") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text = diagnosticReport,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissDiagnosticReport) {
                    Text("Close")
                }
            },
        )
    }
}
