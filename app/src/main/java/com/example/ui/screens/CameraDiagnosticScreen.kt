package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoCameraFront
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.MobileCareViewModel
import com.example.diagnostics.CameraErrorCategory
import com.example.diagnostics.CameraFixAction
import com.example.diagnostics.CameraLensType
import com.example.diagnostics.SystemIntents
import com.example.i18n.AppLanguage
import com.example.i18n.AppStrings
import com.example.ui.components.DiagnosticCard
import com.example.ui.components.DiagnosticSeverity
import com.example.ui.components.MetricRow
import com.example.ui.components.PrimaryTouchButton
import com.example.ui.components.SecondaryTouchButton
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusErrorContainer
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.TextSecondary

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
fun CameraDiagnosticScreen(vm: MobileCareViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val lang by vm.language.collectAsStateWithLifecycle()
    val strings = AppStrings.get(lang)
    val camState by vm.cameraState.collectAsStateWithLifecycle()
    val targetCameraId by vm.previewTargetCameraId.collectAsStateWithLifecycle()
    val sessionNonce by vm.cameraSessionNonce.collectAsStateWithLifecycle()

    var showTroubleshootDialog by remember { mutableStateOf(false) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        vm.refreshCameraDevices()
        if (!granted) {
            vm.reportCameraError(
                CameraErrorCategory.NOT_ALLOWED_PERMISSION,
                "CAMERA permission denied by user"
            )
        }
    }

    // Ensure camera resources are never left active when navigating away
    DisposableEffect(lifecycleOwner) {
        onDispose {
            try {
                ProcessCameraProvider.getInstance(context).get().unbindAll()
            } catch (_: Exception) {
            }
            vm.releaseCameraResources()
        }
    }

    val previewView = remember { PreviewView(context) }

    LaunchedEffect(targetCameraId, sessionNonce) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                provider.unbindAll()
                val desiredId = targetCameraId ?: return@addListener
                val selector = createSelectorForCameraId(desiredId)
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                provider.bindToLifecycle(lifecycleOwner, selector, preview)
            } catch (t: Throwable) {
                vm.reportCameraThrowable(t)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun executeFixAction(action: CameraFixAction) {
        when (action) {
            CameraFixAction.RESTART_SESSION -> vm.restartCameraSession()
            CameraFixAction.RELEASE_RESOURCES -> vm.releaseCameraResources()
            CameraFixAction.RETRY_REAR -> {
                if (!camState.hasPermission) {
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                } else {
                    vm.startCameraByLens(CameraLensType.REAR)
                }
            }
            CameraFixAction.RETRY_FRONT -> {
                if (!camState.hasPermission) {
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                } else {
                    vm.startCameraByLens(CameraLensType.FRONT)
                }
            }
            CameraFixAction.REFRESH_DEVICES -> vm.refreshCameraDevices()
            CameraFixAction.CHECK_PERMISSIONS -> {
                if (!camState.hasPermission) {
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                } else {
                    SystemIntents.openAppDetailsSettings(context)
                }
            }
            CameraFixAction.CHECK_PRIVACY_ACCESS -> SystemIntents.openPrivacySettings(context)
            CameraFixAction.OPEN_TROUBLESHOOTING -> showTroubleshootDialog = true
            CameraFixAction.RUN_TEST_AGAIN -> {
                vm.refreshCameraDevices()
                if (!camState.hasPermission) {
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                } else {
                    vm.restartCameraSession()
                }
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = strings.cameraDiagnosis,
                subtitle = if (lang == AppLanguage.EN) {
                    "NotReadableError, Camera-Busy, Permission & Hardware Test"
                } else {
                    "NotReadableError, ক্যামেরা ব্যস্ত, অনুমতি ও লেন্স সেশন পরীক্ষা"
                },
                icon = Icons.Default.PhotoCamera
            )
        }

        // Live Camera Preview Box
        item {
            DiagnosticCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(strings.camPreviewTitle, style = MaterialTheme.typography.titleMedium)
                    StatusPill(
                        label = when {
                            camState.isPreviewRunning -> "LIVE"
                            camState.errorCategory != CameraErrorCategory.NONE -> camState.errorCodeLabel
                            else -> strings.ready
                        },
                        severity = when {
                            camState.isPreviewRunning -> DiagnosticSeverity.SUCCESS
                            camState.errorCategory != CameraErrorCategory.NONE -> DiagnosticSeverity.ERROR
                            else -> DiagnosticSeverity.INFO
                        }
                    )
                }
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    if (targetCameraId != null && camState.isPreviewRunning) {
                        AndroidView(
                            factory = { previewView },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(16.dp)
                        ) {
                            Icon(
                                Icons.Default.PhotoCamera,
                                contentDescription = null,
                                tint = TextSecondary
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = camState.lastCheckMessage.ifBlank {
                                    if (lang == AppLanguage.EN) "Select Rear, Front, or a camera device below to start test."
                                    else "টেস্ট শুরু করতে নিচে রিয়ার, ফ্রন্ট বা নির্দিষ্ট ক্যামেরা নির্বাচন করুন।"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                MetricRow(
                    label = if (lang == AppLanguage.EN) "Active Lens" else "সক্রিয় লেন্স",
                    value = camState.activeLensLabel
                )
                MetricRow(
                    label = if (lang == AppLanguage.EN) "Camera Permission" else "ক্যামেরা অনুমতি",
                    value = if (camState.hasPermission) strings.permissionGranted else strings.permissionDenied,
                    valueColor = if (camState.hasPermission) StatusSuccess else StatusError
                )
            }
        }

        // Error Explanation + Auto-Suggested Relevant Quick Fixes
        if (camState.errorCategory != CameraErrorCategory.NONE) {
            item {
                DiagnosticCard(
                    borderColor = StatusError,
                    containerColor = StatusErrorContainer
                ) {
                    Text(
                        text = camState.errorCodeLabel,
                        style = MaterialTheme.typography.titleMedium,
                        color = StatusError
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = camState.explanation(lang),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (lang == AppLanguage.EN) "Recommended Quick Fixes:" else "প্রস্তাবিত কুইক ফিক্স:",
                        style = MaterialTheme.typography.labelLarge,
                        color = CyanAccent
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        camState.suggestedFixes.forEach { fix ->
                            PrimaryTouchButton(
                                text = fixButtonLabel(fix, strings),
                                icon = fixButtonIcon(fix),
                                testTag = "auto_fix_${fix.name.lowercase()}",
                                containerColor = ElectricBlue,
                                onClick = { executeFixAction(fix) }
                            )
                        }
                    }
                }
            }
        }

        // All 9 Camera Quick Fix Buttons
        item {
            DiagnosticCard {
                Text(
                    text = if (lang == AppLanguage.EN) "Camera Quick Fix Controls (All 9)" else "ক্যামেরা কুইক ফিক্স বাটনসমূহ (৯টি)",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val allFixes = listOf(
                        CameraFixAction.RESTART_SESSION,
                        CameraFixAction.RELEASE_RESOURCES,
                        CameraFixAction.RETRY_REAR,
                        CameraFixAction.RETRY_FRONT,
                        CameraFixAction.REFRESH_DEVICES,
                        CameraFixAction.CHECK_PERMISSIONS,
                        CameraFixAction.CHECK_PRIVACY_ACCESS,
                        CameraFixAction.OPEN_TROUBLESHOOTING,
                        CameraFixAction.RUN_TEST_AGAIN
                    )
                    allFixes.forEach { fix ->
                        SecondaryTouchButton(
                            text = fixButtonLabel(fix, strings),
                            icon = fixButtonIcon(fix),
                            testTag = "cam_btn_${fix.name.lowercase()}",
                            onClick = { executeFixAction(fix) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        // Individual Camera Devices List
        item {
            Text(strings.camDevicesFound, style = MaterialTheme.typography.titleMedium)
        }

        if (camState.devices.isEmpty()) {
            item {
                DiagnosticCard {
                    Text(strings.camNoDevices, style = MaterialTheme.typography.bodyMedium, color = StatusError)
                }
            }
        } else {
            items(camState.devices, key = { it.cameraId }) { cam ->
                DiagnosticCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(cam.label, style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "ID: ${cam.cameraId} • Flash: ${if (cam.hasFlash) "Yes" else "No"} • ${cam.hardwareLevelLabel}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        PrimaryTouchButton(
                            text = if (lang == AppLanguage.EN) "Test" else "টেস্ট",
                            icon = Icons.Default.PlayArrow,
                            testTag = "test_camera_${cam.cameraId}",
                            onClick = {
                                if (!camState.hasPermission) {
                                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                } else {
                                    vm.startCameraDevice(cam.cameraId)
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showTroubleshootDialog) {
        AlertDialog(
            onDismissRequest = { showTroubleshootDialog = false },
            title = { Text(strings.camTroubleshooting) },
            text = {
                Text(
                    if (lang == AppLanguage.EN) {
                        """
                        1. Close any video call, screen recorder, WhatsApp, or flashlight apps holding the camera.
                        2. Tap 'Release Camera Resources' then 'Restart Camera Session'.
                        3. Verify 'Camera Access' is enabled in Android Quick Settings / Privacy Dashboard.
                        4. Android security does not allow third-party apps to restart the OS camera daemon; if the sensor remains locked, reboot the phone.
                        """.trimIndent()
                    } else {
                        """
                        ১. ভিডিও কল, স্ক্রিন রেকর্ডার, WhatsApp বা টর্চলাইট অ্যাপ ব্যাকগ্রাউন্ডে থাকলে বন্ধ করুন।
                        ২. 'ক্যামেরা রিসোর্স রিলিজ করুন' চেপে তারপর 'ক্যামেরা সেশন রিস্টার্ট করুন' ব্যবহার করুন।
                        ৩. Android প্রাইভেসি ড্যাশবোর্ডে 'Camera Access' চালু আছে কিনা দেখুন।
                        ৪. Android নিরাপত্তার কারণে কোনো অ্যাপ সিস্টেম ক্যামেরা সার্ভিস রিস্টার্ট করতে পারে না; সমস্যা থাকলে ফোনটি রিস্টার্ট করুন।
                        """.trimIndent()
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = { showTroubleshootDialog = false }) {
                    Text("OK")
                }
            }
        )
    }
}

@OptIn(ExperimentalCamera2Interop::class)
private fun createSelectorForCameraId(targetCameraId: String): CameraSelector =
    CameraSelector.Builder()
        .addCameraFilter { cameraInfos ->
            cameraInfos.filter { info ->
                Camera2CameraInfo.from(info).cameraId == targetCameraId
            }
        }
        .build()

private fun fixButtonLabel(fix: CameraFixAction, strings: com.example.i18n.UiStrings): String =
    when (fix) {
        CameraFixAction.RESTART_SESSION -> strings.camRestartSession
        CameraFixAction.RELEASE_RESOURCES -> strings.camStopRelease
        CameraFixAction.RETRY_REAR -> strings.camStartRear
        CameraFixAction.RETRY_FRONT -> strings.camStartFront
        CameraFixAction.REFRESH_DEVICES -> strings.camRefreshDevices
        CameraFixAction.CHECK_PERMISSIONS -> strings.camCheckPerms
        CameraFixAction.CHECK_PRIVACY_ACCESS -> strings.camCheckPrivacy
        CameraFixAction.OPEN_TROUBLESHOOTING -> strings.camTroubleshooting
        CameraFixAction.RUN_TEST_AGAIN -> strings.camRunAgain
    }

private fun fixButtonIcon(fix: CameraFixAction) =
    when (fix) {
        CameraFixAction.RESTART_SESSION -> Icons.Default.Cameraswitch
        CameraFixAction.RELEASE_RESOURCES -> Icons.Default.Stop
        CameraFixAction.RETRY_REAR -> Icons.Default.PhotoCamera
        CameraFixAction.RETRY_FRONT -> Icons.Default.PhotoCameraFront
        CameraFixAction.REFRESH_DEVICES -> Icons.Default.Refresh
        CameraFixAction.CHECK_PERMISSIONS -> Icons.Default.Lock
        CameraFixAction.CHECK_PRIVACY_ACCESS -> Icons.Default.Security
        CameraFixAction.OPEN_TROUBLESHOOTING -> Icons.Default.HelpOutline
        CameraFixAction.RUN_TEST_AGAIN -> Icons.Default.Build
    }
