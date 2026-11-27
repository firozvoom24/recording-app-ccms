package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.recording.RecordingCapabilityState
import com.example.ui.ActionFeedback
import com.example.ui.theme.MonoCodeStyle
import com.example.ui.theme.StatusBlockedCrimson
import com.example.ui.theme.StatusInfoBlue
import com.example.ui.theme.StatusVerifiedEmerald
import com.example.ui.theme.StatusWarningAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun StatusPill(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = color.copy(alpha = 0.16f),
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f)),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun MetricCard(
    title: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
        tonalElevation = 2.dp,
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = accent,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun FeedbackBanner(
    feedback: ActionFeedback,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(visible = feedback !is ActionFeedback.Idle, modifier = modifier) {
        val (bg, icon, text) = when (feedback) {
            is ActionFeedback.Loading -> Triple(StatusInfoBlue, Icons.Filled.Info, feedback.message)
            is ActionFeedback.Success -> Triple(StatusVerifiedEmerald, Icons.Filled.CheckCircle, feedback.message)
            is ActionFeedback.Error -> Triple(StatusBlockedCrimson, Icons.Filled.Error, feedback.message)
            ActionFeedback.Idle -> Triple(StatusInfoBlue, Icons.Filled.Info, "")
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            shape = MaterialTheme.shapes.medium,
            color = bg.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, bg.copy(alpha = 0.5f)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (feedback is ActionFeedback.Loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = bg,
                    )
                } else {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = bg,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (feedback !is ActionFeedback.Loading) {
                    TextButton(onClick = onDismiss) {
                        Text("Dismiss")
                    }
                }
            }
        }
    }
}

@Composable
fun KeyValueRow(
    key: String,
    value: String,
    monospace: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = key,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.42f),
        )
        Text(
            text = value,
            style = if (monospace) MonoCodeStyle else MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(0.58f),
        )
    }
}

fun capabilityColor(state: RecordingCapabilityState): Color = when (state) {
    RecordingCapabilityState.SUPPORTED -> StatusVerifiedEmerald
    RecordingCapabilityState.ACCESSIBILITY_ASSISTED -> StatusInfoBlue
    RecordingCapabilityState.MIC_FALLBACK -> StatusWarningAmber
    RecordingCapabilityState.TESTING_REQUIRED -> StatusInfoBlue
    RecordingCapabilityState.PERMISSION_REQUIRED -> StatusWarningAmber
    RecordingCapabilityState.OEM_INTEGRATION_REQUIRED -> StatusBlockedCrimson
    RecordingCapabilityState.UNSUPPORTED -> StatusBlockedCrimson
    RecordingCapabilityState.RECORDING_FAILED -> StatusBlockedCrimson
}

fun capabilityIcon(state: RecordingCapabilityState): ImageVector = when (state) {
    RecordingCapabilityState.SUPPORTED -> Icons.Filled.CheckCircle
    RecordingCapabilityState.ACCESSIBILITY_ASSISTED -> Icons.Filled.Info
    RecordingCapabilityState.MIC_FALLBACK -> Icons.Filled.Warning
    RecordingCapabilityState.TESTING_REQUIRED -> Icons.Filled.Info
    RecordingCapabilityState.PERMISSION_REQUIRED -> Icons.Filled.Warning
    RecordingCapabilityState.OEM_INTEGRATION_REQUIRED,
    RecordingCapabilityState.UNSUPPORTED,
    RecordingCapabilityState.RECORDING_FAILED -> Icons.Filled.Error
}

fun formatUtcTimestamp(utcMs: Long?): String {
    if (utcMs == null || utcMs <= 0L) return "Never"
    val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    return sdf.format(Date(utcMs))
}

fun formatDurationMs(ms: Long): String {
    if (ms <= 0L) return "0s"
    val totalSec = ms / 1000L
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    return when {
        mb >= 1.0 -> String.format(Locale.US, "%.2f MB", mb)
        kb >= 1.0 -> String.format(Locale.US, "%.1f KB", kb)
        else -> "$bytes B"
    }
}
