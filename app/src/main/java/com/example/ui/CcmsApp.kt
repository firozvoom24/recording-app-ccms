package com.example.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.ui.navigation.BackgroundAgentRoute
import com.example.ui.navigation.ConsentAndEnrollRoute
import com.example.ui.screens.BackgroundAgentScreen
import com.example.ui.screens.ConsentAndEnrollScreen

@Composable
fun CcmsApp(
    viewModel: CcmsViewModel = viewModel(),
) {
    val navController = rememberNavController()
    val device by viewModel.deviceState.collectAsStateWithLifecycle()
    val config by viewModel.configState.collectAsStateWithLifecycle()
    val metrics by viewModel.metricsState.collectAsStateWithLifecycle()
    val compatibility by viewModel.compatibilityReport.collectAsStateWithLifecycle()
    val monitoringRunning by viewModel.monitoringRunning.collectAsStateWithLifecycle()
    val latestSyncError by viewModel.latestSyncError.collectAsStateWithLifecycle()
    val latestRecordingFailure by viewModel.latestRecordingFailure.collectAsStateWithLifecycle()
    val diagnosticReport by viewModel.diagnosticReport.collectAsStateWithLifecycle()
    val feedback by viewModel.feedback.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, device?.isEnrolled) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshDiagnostics()
                if (device?.isEnrolled == true) {
                    viewModel.ensureBackgroundAgentRunning()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(device?.isEnrolled) {
        if (device?.isEnrolled == true) {
            navController.navigate(BackgroundAgentRoute) {
                popUpTo(ConsentAndEnrollRoute) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            NavHost(
                navController = navController,
                startDestination = ConsentAndEnrollRoute,
            ) {
                composable<ConsentAndEnrollRoute> {
                    ConsentAndEnrollScreen(
                        device = device,
                        compatibility = compatibility,
                        feedback = feedback,
                        onDismissFeedback = viewModel::clearFeedback,
                        onPermissionsUpdated = viewModel::refreshDiagnostics,
                        onConsentChanged = viewModel::setConsentAccepted,
                        onActivateWithToken = { token ->
                            viewModel.activateWithOneTimeToken(token) {
                                navController.navigate(BackgroundAgentRoute) {
                                    popUpTo(ConsentAndEnrollRoute) { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                        },
                    )
                }

                composable<BackgroundAgentRoute> {
                    BackgroundAgentScreen(
                        device = device,
                        metrics = metrics,
                        compatibility = compatibility,
                        monitoringRunning = monitoringRunning,
                        latestSyncError = latestSyncError,
                        latestRecordingFailure = latestRecordingFailure,
                        deviceActive = config?.deviceActive ?: true,
                        diagnosticReport = diagnosticReport,
                        feedback = feedback,
                        onDismissFeedback = viewModel::clearFeedback,
                        onPermissionsUpdated = viewModel::refreshDiagnostics,
                        onSyncNow = viewModel::triggerSyncNow,
                        onRunUploadDiagnostics = viewModel::runUploadDiagnostics,
                        onDismissDiagnosticReport = viewModel::dismissDiagnosticReport,
                    )
                }
            }
        }
    }
}
