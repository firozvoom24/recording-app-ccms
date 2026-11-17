package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.entity.DeviceEntity
import com.example.recording.DeviceCompatibilityInspector
import com.example.recording.DeviceCompatibilityReport
import com.example.telephony.CcmsCallAccessibilityService
import com.example.ui.ActionFeedback
import com.example.ui.components.FeedbackBanner
import com.example.ui.components.StatusPill
import com.example.ui.theme.StatusVerifiedEmerald
import com.example.ui.theme.StatusWarningAmber

@Composable
fun ConsentAndEnrollScreen(
    device: DeviceEntity?,
    compatibility: DeviceCompatibilityReport,
    feedback: ActionFeedback,
    onDismissFeedback: () -> Unit,
    onPermissionsUpdated: () -> Unit,
    onConsentChanged: (Boolean) -> Unit,
    onActivateWithToken: (oneTimeToken: String) -> Unit,
) {
    var oneTimeToken by remember { mutableStateOf("") }
    val consentAccepted = device?.consentAccepted == true
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current

    val runtimePerms = remember(compatibility) {
        compatibility.permissions.filter { !it.privilegedSystemOnly }
    }
    val allRuntimeGranted = runtimePerms.all { it.granted }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        onPermissionsUpdated()
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Hero Header
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_enterprise_banner_1794555383202),
                        contentDescription = stringResource(id = R.string.cd_enterprise_banner),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(MaterialTheme.shapes.large),
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.background.copy(alpha = 0.80f),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "CCMS Agent Setup",
                                    style = MaterialTheme.typography.headlineSmall,
                                )
                                Text(
                                    text = "Permissions · Consent · One-Time Activation",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            StatusPill(
                                label = "SETUP",
                                color = StatusWarningAmber,
                            )
                        }
                    }
                }
            }

            FeedbackBanner(feedback = feedback, onDismiss = onDismissFeedback)

            // 1. Permissions
            Surface(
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
                                text = "1. Required Permissions",
                                style = MaterialTheme.typography.titleLarge,
                            )
                        }
                        StatusPill(
                            label = if (allRuntimeGranted) "GRANTED" else "REQUIRED",
                            color = if (allRuntimeGranted) StatusVerifiedEmerald else StatusWarningAmber,
                        )
                    }

                    runtimePerms.forEach { perm ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = if (perm.granted) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                                contentDescription = null,
                                tint = if (perm.granted) StatusVerifiedEmerald else StatusWarningAmber,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = perm.label,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            permissionLauncher.launch(DeviceCompatibilityInspector.requiredRuntimePermissions())
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("grant_permissions_button"),
                    ) {
                        Text(if (allRuntimeGranted) "Permissions Granted" else "Grant Required Permissions")
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = if (compatibility.isAccessibilityHelperEnabled) {
                                Icons.Filled.CheckCircle
                            } else {
                                Icons.Filled.Warning
                            },
                            contentDescription = null,
                            tint = if (compatibility.isAccessibilityHelperEnabled) {
                                StatusVerifiedEmerald
                            } else {
                                StatusWarningAmber
                            },
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = if (compatibility.isAccessibilityHelperEnabled) {
                                "Call Audio Helper (Accessibility): Enabled"
                            } else {
                                "Call Audio Helper (Accessibility): Recommended for Android 12–15 recording"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    if (!compatibility.isAccessibilityHelperEnabled && !compatibility.hasCaptureAudioOutput) {
                        OutlinedButton(
                            onClick = {
                                context.startActivity(CcmsCallAccessibilityService.openAccessibilitySettingsIntent())
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("open_accessibility_button"),
                        ) {
                            Text("Enable Call Audio Helper (Accessibility)")
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = if (compatibility.isBatteryOptimizationIgnored) {
                                Icons.Filled.CheckCircle
                            } else {
                                Icons.Filled.Warning
                            },
                            contentDescription = null,
                            tint = if (compatibility.isBatteryOptimizationIgnored) {
                                StatusVerifiedEmerald
                            } else {
                                StatusWarningAmber
                            },
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = if (compatibility.isBatteryOptimizationIgnored) {
                                "Battery Optimization: Unrestricted (Protected)"
                            } else {
                                "Battery Optimization: Set to Unrestricted so Audio Helper stays ON"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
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
                                .testTag("setup_battery_optimization_button"),
                        ) {
                            Text("Set Battery to Unrestricted")
                        }
                    }
                }
            }

            // 2. Consent
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Security,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "2. Employee Consent",
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "This company-managed agent runs transparently in the background to monitor corporate cellular calls, encrypt eligible audio locally with Android Keystore AES-256-GCM, and synchronize records to your organization's backend.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Checkbox(
                            checked = consentAccepted,
                            onCheckedChange = { onConsentChanged(it) },
                            modifier = Modifier.testTag("consent_checkbox"),
                        )
                        Text(
                            text = "I acknowledge and consent to company call compliance monitoring (DPDP-CCMS-2026.1).",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
            }

            // 3. One-Time Token (API URL is strictly in code/BuildConfig, never shown in UI)
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Key,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "3. One-Time Token",
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }

                    OutlinedTextField(
                        value = oneTimeToken,
                        onValueChange = { oneTimeToken = it },
                        label = { Text("Enter One-Time Token") },
                        placeholder = { Text("Paste or enter token") },
                        leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                        trailingIcon = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (oneTimeToken.isNotEmpty()) {
                                    IconButton(
                                        onClick = { oneTimeToken = "" },
                                        modifier = Modifier.testTag("clear_token_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Clear,
                                            contentDescription = "Clear token",
                                        )
                                    }
                                }
                                TextButton(
                                    onClick = {
                                        val pasted = clipboardManager.getText()?.text
                                            ?.replace(Regex("\\s+"), "")
                                        if (!pasted.isNullOrEmpty()) {
                                            oneTimeToken = pasted
                                        }
                                    },
                                    modifier = Modifier.testTag("paste_token_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.ContentPaste,
                                        contentDescription = "Paste token",
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.size(4.dp))
                                    Text("Paste")
                                }
                            }
                        },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                        keyboardOptions = KeyboardOptions(
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Done,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("enrollment_token_input"),
                    )

                    Text(
                        text = "Copy the one-time token from Admin Panel -> Devices & Tokens and tap Paste.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Button(
                        onClick = { onActivateWithToken(oneTimeToken) },
                        enabled = consentAccepted && allRuntimeGranted && feedback !is ActionFeedback.Loading,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("enroll_device_button"),
                    ) {
                        Text("Activate & Run in Background")
                    }
                }
            }
        }
    }
}
