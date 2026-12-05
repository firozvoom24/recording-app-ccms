package com.example.ui.screens

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Settings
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
import com.example.recording.DeviceCompatibilityInspector
import com.example.recording.DeviceCompatibilityReport
import com.example.ui.ActionFeedback
import com.example.ui.components.FeedbackBanner
import com.example.ui.components.KeyValueRow
import com.example.ui.components.OptionalAudioBatteryDialog
import com.example.ui.components.PermissionSetupCard
import com.example.ui.components.StatusPill
import com.example.ui.components.formatUtcTimestamp
import com.example.ui.components.hasCoreRecordingPermissions
import com.example.ui.theme.StatusVerifiedEmerald
import com.example.ui.theme.StatusWarningAmber

@Composable
fun BackgroundAgentScreen(
    device: DeviceEntity?,
    metrics: DashboardMetrics,
    compatibility: DeviceCompatibilityReport,
    monitoringRunning: Boolean,
    latestSyncError: String?,
    latestRecordingFailure: String? = null,
    diagnosticReport: String?,
    feedback: ActionFeedback,
    onDismissFeedback: () -> Unit,
    onPermissionsUpdated: () -> Unit = {},
    onSyncNow: () -> Unit,
    onRunUploadDiagnostics: () -> Unit,
    onDismissDiagnosticReport: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        onPermissionsUpdated()
    }
    var showOptionalSettingsDialog by remember { mutableStateOf(false) }
    var showCompatibilityDialog by remember { mutableStateOf(false) }
    val coreGranted = remember(compatibility) { hasCoreRecordingPermissions(compatibility) }
    val hasBgMicExemption = compatibility.isAccessibilityHelperEnabled || compatibility.isOverlayPermissionGranted
    val needsVoiceCaptureSetup = remember(compatibility) {
        !compatibility.hasCaptureAudioOutput &&
            (!compatibility.isBatteryOptimizationIgnored || !hasBgMicExemption)
    }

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
                                contentDescription = "Call recording active",
                                tint = if (coreGranted) StatusVerifiedEmerald else StatusWarningAmber,
                                modifier = Modifier.size(28.dp),
                            )
                            Column {
                                Text(
                                    text = if (coreGranted) "Call Recorder Ready" else "Permissions Needed",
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
                            label = if (monitoringRunning && coreGranted) "ACTIVE" else if (coreGranted) "READY" else "ACTION",
                            color = if (coreGranted) StatusVerifiedEmerald else StatusWarningAmber,
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    KeyValueRow(
                        "Call Recording",
                        if (!coreGranted) "Waiting for Phone & Mic permission"
                        else if (monitoringRunning) "Active (Automatic)"
                        else "Ready (Starts on Call)",
                    )
                    KeyValueRow("Calls Recorded", metrics.totalCalls.toString())
                    KeyValueRow(
                        "Pending Uploads",
                        if (metrics.pendingUploads == 0) "All synced" else "${metrics.pendingUploads} waiting",
                    )
                    KeyValueRow("Last Sync", formatUtcTimestamp(device?.lastSyncUtc), monospace = true)

                    if (!latestRecordingFailure.isNullOrBlank() || (coreGranted && needsVoiceCaptureSetup)) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = StatusWarningAmber.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, StatusWarningAmber.copy(alpha = 0.6f)),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val warningText = when {
                                    !latestRecordingFailure.isNullOrBlank() ->
                                        "Last call audio issue: $latestRecordingFailure"
                                    !hasBgMicExemption && !compatibility.isBatteryOptimizationIgnored ->
                                        "Android ${compatibility.androidVersion} needs Display Over Apps (or Call Audio Helper) & Unrestricted Battery so background calls keep real voice when minimized."
                                    !hasBgMicExemption ->
                                        "Allow Display Over Apps (stays ON permanently) or Call Audio Helper so Android ${compatibility.androidVersion} records voice when minimized."
                                    else ->
                                        "Battery Saver is still restricting background calls. Set Battery to No Restrictions so calls stay recorded."
                                }
                                Text(
                                    text = warningText,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                OutlinedButton(
                                    onClick = { showOptionalSettingsDialog = true },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("fix_voice_capture_button"),
                                ) {
                                    Text("Fix Voice Capture Settings")
                                }
                            }
                        }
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
                                "${metrics.pendingUploads} call recording(s) waiting to upload — tap Sync Now."
                            }
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(10.dp),
                            )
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
                            Text("Sync Now")
                        }
                        OutlinedButton(
                            onClick = { showOptionalSettingsDialog = true },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("optional_settings_button"),
                        ) {
                            Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Settings")
                        }
                    }
                }
            }

            if (!coreGranted) {
                PermissionSetupCard(
                    compatibility = compatibility,
                    isPostEnrollment = true,
                    onRequestRuntimePermissions = {
                        permissionLauncher.launch(DeviceCompatibilityInspector.requiredRuntimePermissions())
                    },
                )
            }
        }
    }

    if (showOptionalSettingsDialog) {
        OptionalAudioBatteryDialog(
            compatibility = compatibility,
            onDismiss = { showOptionalSettingsDialog = false },
            onRequestRuntimePermissions = {
                permissionLauncher.launch(DeviceCompatibilityInspector.requiredRuntimePermissions())
            },
            onRunUploadDiagnostics = onRunUploadDiagnostics,
            onShowDeviceReport = { showCompatibilityDialog = true },
        )
    }

    if (showCompatibilityDialog) {
        AlertDialog(
            onDismissRequest = { showCompatibilityDialog = false },
            title = { Text("Device Compatibility") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text = compatibility.toMarkdownReport(),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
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
