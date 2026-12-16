package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.MobileCareViewModel
import com.example.R
import com.example.diagnostics.CameraErrorCategory
import com.example.diagnostics.DeviceDiagnosticEngine
import com.example.diagnostics.NetworkHealthStatus
import com.example.i18n.AppLanguage
import com.example.i18n.AppStrings
import com.example.ui.components.DiagnosticCard
import com.example.ui.components.DiagnosticSeverity
import com.example.ui.components.MetricRow
import com.example.ui.components.PrimaryTouchButton
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.SurfaceElevated
import com.example.ui.theme.TextSecondary

enum class AppSectionRoute(val routeKey: String) {
    DASHBOARD("dashboard"),
    NETWORK("network_diagnosis"),
    CAMERA("camera_diagnosis"),
    DEVICE("device_diagnosis"),
    STORAGE("storage_cleaner"),
    DUPLICATES("duplicate_finder"),
    CACHE("cache_cleaner"),
    BATTERY("battery_performance"),
    QUICK_FIX("quick_fix_center"),
    REPORTS("diagnostic_reports"),
    SETTINGS("settings"),
    AI_DOCTOR("ai_doctor")
}

@Composable
fun DashboardScreen(
    vm: MobileCareViewModel,
    onNavigate: (AppSectionRoute) -> Unit
) {
    val lang by vm.language.collectAsStateWithLifecycle()
    val strings = AppStrings.get(lang)
    val isScanning by vm.isFullScanRunning.collectAsStateWithLifecycle()
    val progress by vm.scanProgress.collectAsStateWithLifecycle()
    val device by vm.deviceState.collectAsStateWithLifecycle()
    val network by vm.networkState.collectAsStateWithLifecycle()
    val camera by vm.cameraState.collectAsStateWithLifecycle()
    val cache by vm.cacheSummary.collectAsStateWithLifecycle()
    val issues by vm.detectedIssues.collectAsStateWithLifecycle()
    val logs by vm.logs.collectAsStateWithLifecycle()

    val camSeverity = when (camera.errorCategory) {
        CameraErrorCategory.NONE -> DiagnosticSeverity.SUCCESS
        CameraErrorCategory.NOT_ALLOWED_PERMISSION -> DiagnosticSeverity.WARNING
        else -> DiagnosticSeverity.ERROR
    }
    val netSeverity = when (network.status) {
        NetworkHealthStatus.HEALTHY -> DiagnosticSeverity.SUCCESS
        NetworkHealthStatus.DEGRADED, NetworkHealthStatus.UNKNOWN -> DiagnosticSeverity.WARNING
        NetworkHealthStatus.DNS_ISSUE, NetworkHealthStatus.OFFLINE -> DiagnosticSeverity.ERROR
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(170.dp)
                    .clip(RoundedCornerShape(22.dp))
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_hero_doctor_1797177485919),
                    contentDescription = stringResource(R.string.hero_doctor_desc),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Surface(
                    color = Color.Transparent,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        contentAlignment = Alignment.BottomStart
                    ) {
                        Column {
                            Text(
                                text = strings.appTitle,
                                style = MaterialTheme.typography.headlineMedium,
                                color = Color.White
                            )
                            Text(
                                text = strings.appSubtitle,
                                style = MaterialTheme.typography.labelMedium,
                                color = CyanAccent
                            )
                        }
                    }
                }
            }
        }

        item {
            DiagnosticCard(containerColor = SurfaceElevated) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${device.manufacturer} ${device.model}",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = device.androidVersion,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    StatusPill(
                        label = if (issues.isEmpty()) strings.statusHealthy else "${issues.size} ${strings.statusWarning}",
                        severity = if (issues.isEmpty()) DiagnosticSeverity.SUCCESS else DiagnosticSeverity.WARNING
                    )
                }

                Spacer(Modifier.height(12.dp))

                if (isScanning) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                        color = CyanAccent
                    )
                    Spacer(Modifier.height(8.dp))
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryTouchButton(
                        text = if (isScanning) strings.scanning else strings.runFullScan,
                        icon = Icons.Default.PlayArrow,
                        testTag = "run_full_scan_button",
                        enabled = !isScanning,
                        onClick = { vm.runFullDiagnosis() },
                        modifier = Modifier.weight(1f)
                    )
                    PrimaryTouchButton(
                        text = strings.aiDoctor,
                        icon = Icons.Default.Psychology,
                        testTag = "open_ai_doctor_button",
                        containerColor = CyanAccent,
                        onClick = { onNavigate(AppSectionRoute.AI_DOCTOR) }
                    )
                }
            }
        }

        item {
            DiagnosticCard {
                SectionHeader(
                    title = if (lang == AppLanguage.EN) "Live Health Snapshot" else "লাইভ সিস্টেম স্বাস্থ্য",
                    icon = Icons.Default.Devices
                )
                MetricRow(
                    label = strings.cameraDiagnosis,
                    value = if (camera.errorCategory == CameraErrorCategory.NONE) {
                        "${camera.devices.size} OK"
                    } else {
                        camera.errorCodeLabel
                    },
                    valueColor = if (camSeverity == DiagnosticSeverity.SUCCESS) StatusSuccess else StatusError
                )
                MetricRow(
                    label = strings.networkDiagnosis,
                    value = "${network.transportLabel} • ${network.latencyMs?.let { "${it}ms" } ?: network.status.name}",
                    valueColor = if (netSeverity == DiagnosticSeverity.SUCCESS) StatusSuccess else CyanAccent
                )
                MetricRow(
                    label = strings.batteryPerformance,
                    value = "${device.battery.levelPercent?.let { "$it%" } ?: "N/A"} • ${device.battery.chargeSource}"
                )
                MetricRow(
                    label = strings.storageCleaner,
                    value = "${DeviceDiagnosticEngine.formatBytes(device.availableStorageBytes)} free"
                )
                MetricRow(
                    label = strings.cacheCleaner,
                    value = DeviceDiagnosticEngine.formatBytes(cache.totalReclaimableBytes)
                )
            }
        }

        item {
            SectionHeader(
                title = if (lang == AppLanguage.EN) "All Diagnostic & Cleaner Modules" else "সকল ডায়াগনস্টিক ও ক্লিনার টুলস",
                icon = Icons.Default.Build
            )
            val tiles = listOf(
                Triple(strings.cameraDiagnosis, Icons.Default.PhotoCamera, AppSectionRoute.CAMERA),
                Triple(strings.networkDiagnosis, Icons.Default.NetworkCheck, AppSectionRoute.NETWORK),
                Triple(strings.deviceDiagnosis, Icons.Default.Devices, AppSectionRoute.DEVICE),
                Triple(strings.storageCleaner, Icons.Default.DeleteSweep, AppSectionRoute.STORAGE),
                Triple(strings.duplicateFinder, Icons.Default.ContentCopy, AppSectionRoute.DUPLICATES),
                Triple(strings.cacheCleaner, Icons.Default.CleaningServices, AppSectionRoute.CACHE),
                Triple(strings.batteryPerformance, Icons.Default.BatteryChargingFull, AppSectionRoute.BATTERY),
                Triple(strings.quickFixCenter, Icons.Default.Build, AppSectionRoute.QUICK_FIX),
                Triple(strings.diagnosticReports, Icons.Default.Assessment, AppSectionRoute.REPORTS),
                Triple(strings.settings, Icons.Default.Settings, AppSectionRoute.SETTINGS)
            )
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                tiles.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        pair.forEach { (label, icon, route) ->
                            QuickModuleTile(
                                title = label,
                                icon = icon,
                                testTag = "tile_${route.routeKey}",
                                onClick = { onNavigate(route) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (pair.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        item {
            SectionHeader(
                title = strings.liveDiagnosticLog,
                icon = Icons.Default.Assessment
            )
        }

        if (logs.isEmpty()) {
            item {
                DiagnosticCard {
                    Text(
                        text = if (lang == AppLanguage.EN) "Run a scan to see live hardware and network logs." else "লাইভ লগ দেখতে ডায়াগনোসিস স্ক্যান চালু করুন।",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }
            }
        } else {
            items(logs.take(12)) { entry ->
                DiagnosticCard(
                    borderColor = if (entry.isError) StatusError.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outline
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "[${entry.module}]",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (entry.isError) StatusError else CyanAccent
                        )
                        Text(
                            text = entry.timestampLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(entry.message, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun QuickModuleTile(
    title: String,
    icon: ImageVector,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .height(78.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 2.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = ElectricBlue.copy(alpha = 0.16f),
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = CyanAccent,
                    modifier = Modifier.padding(8.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
