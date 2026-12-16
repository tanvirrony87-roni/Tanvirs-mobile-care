package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.MobileCareViewModel
import com.example.diagnostics.DeviceDiagnosticEngine
import com.example.diagnostics.NetworkHealthStatus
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
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.TextSecondary

@Composable
fun NetworkDiagnosticScreen(vm: MobileCareViewModel) {
    val context = LocalContext.current
    val lang by vm.language.collectAsStateWithLifecycle()
    val strings = AppStrings.get(lang)
    val net by vm.networkState.collectAsStateWithLifecycle()

    val severity = when (net.status) {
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
            SectionHeader(
                title = strings.networkDiagnosis,
                subtitle = if (lang == AppLanguage.EN) {
                    "Connectivity, Latency, Jitter, DNS & Real Transport Status"
                } else {
                    "সংযোগ, ল্যাটেন্সি, জিটার, DNS এবং প্রকৃত নেটওয়ার্ক পরীক্ষা"
                },
                icon = Icons.Default.NetworkCheck
            )
        }

        item {
            DiagnosticCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(net.transportLabel, style = MaterialTheme.typography.titleMedium)
                    StatusPill(label = net.status.name, severity = severity)
                }
                if (net.isTesting) {
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = CyanAccent)
                }
                Spacer(Modifier.height(8.dp))
                if (net.summary(lang).isNotBlank()) {
                    Text(net.summary(lang), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                }
                MetricRow("Wi-Fi", if (net.isWifiConnected) "Connected" else "Inactive")
                MetricRow("Cellular", if (net.isCellularConnected) "Connected" else "Inactive")
                MetricRow("OS Validated", if (net.isValidated) "Yes" else "No")
                MetricRow("HTTP Probe Latency", net.latencyMs?.let { "${it}ms (HTTP ${net.httpStatusCode ?: "-"})" } ?: "Not Tested")
                MetricRow("Connection Stability", net.stabilityScoreLabel)
                MetricRow("Jitter", net.jitterMs?.let { "${it}ms" } ?: "N/A")
                MetricRow("DNS (${net.dnsHostSample})", when (net.dnsResolved) {
                    true -> "Resolved -> ${net.dnsIpSample} (${net.dnsTimeMs}ms)"
                    false -> "Failed (${net.dnsIpSample})"
                    null -> "Not Tested"
                })
                MetricRow(
                    label = if (lang == AppLanguage.EN) "Signal dBm / 5G Carrier" else "সিগন্যাল dBm / 5G তথ্য",
                    value = strings.unavailableOnDevice,
                    valueColor = TextSecondary
                )
            }
        }

        item {
            DiagnosticCard {
                Text(
                    text = if (lang == AppLanguage.EN) "Network Quick Fixes" else "নেটওয়ার্ক কুইক ফিক্স",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryTouchButton(
                        text = strings.netRunAgain,
                        icon = Icons.Default.PlayArrow,
                        testTag = "net_btn_run_again",
                        onClick = { vm.runNetworkDiagnosis() },
                        modifier = Modifier.fillMaxWidth()
                    )
                    SecondaryTouchButton(
                        text = strings.netRetryInternet,
                        icon = Icons.Default.NetworkCheck,
                        testTag = "net_btn_retry_internet",
                        onClick = { vm.runNetworkDiagnosis() },
                        modifier = Modifier.fillMaxWidth()
                    )
                    SecondaryTouchButton(
                        text = strings.netRefreshStatus,
                        icon = Icons.Default.Refresh,
                        testTag = "net_btn_refresh",
                        onClick = { vm.refreshNetworkSnapshot() },
                        modifier = Modifier.fillMaxWidth()
                    )
                    SecondaryTouchButton(
                        text = strings.netRetryDns,
                        icon = Icons.Default.Dns,
                        testTag = "net_btn_retry_dns",
                        onClick = { vm.retryDnsOnly() },
                        modifier = Modifier.fillMaxWidth()
                    )
                    SecondaryTouchButton(
                        text = strings.openWifiSettings,
                        icon = Icons.Default.Wifi,
                        testTag = "net_btn_wifi_settings",
                        onClick = { SystemIntents.openWifiSettings(context) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    SecondaryTouchButton(
                        text = strings.openNetworkSettings,
                        icon = Icons.Default.Settings,
                        testTag = "net_btn_network_settings",
                        onClick = { SystemIntents.openNetworkSettings(context) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        item {
            DiagnosticCard {
                Text(strings.netGuideTitle, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (lang == AppLanguage.EN) {
                        "• If Offline: Check Airplane mode, Wi-Fi toggle, or SIM data.\n• If DNS fails while Wi-Fi is connected: Switch Android Private DNS to Automatic or Cloudflare/Google DNS.\n• If HTTP probe fails on public Wi-Fi: Sign in to the captive portal."
                    } else {
                        "• অফলাইন দেখালে: এয়ারপ্লেন মোড, Wi-Fi বা মোবাইল ডেটা চালু আছে কিনা দেখুন।\n• Wi-Fi যুক্ত কিন্তু DNS ব্যর্থ হলে: Android-এর Private DNS অটোমেটিক বা 'dns.google' সেট করুন।\n• পাবলিক Wi-Fi হলে ব্রাউজারে ক্যাপটিভ পোর্টাল লগইন সম্পন্ন করুন।"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }
    }
}

@Composable
fun DeviceDiagnosticScreen(
    vm: MobileCareViewModel,
    onNavigateToReports: () -> Unit
) {
    val context = LocalContext.current
    val lang by vm.language.collectAsStateWithLifecycle()
    val strings = AppStrings.get(lang)
    val dev by vm.deviceState.collectAsStateWithLifecycle()

    val multiPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        vm.checkPermissionsOnly()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = strings.deviceDiagnosis,
                subtitle = if (lang == AppLanguage.EN) {
                    "Verified Hardware Specs, RAM, Storage & Permissions"
                } else {
                    "প্রকৃত হার্ডওয়্যার তথ্য, RAM, স্টোরেজ ও পারমিশন যাচাই"
                },
                icon = Icons.Default.Devices
            )
        }

        item {
            DiagnosticCard {
                Text(if (lang == AppLanguage.EN) "Device & OS" else "ডিভাইস ও সিস্টেম", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                MetricRow("Manufacturer", dev.manufacturer)
                MetricRow("Model", dev.model)
                MetricRow("Android Version", dev.androidVersion)
                MetricRow("Screen Resolution", dev.screenResolution)
                MetricRow("Orientation", dev.orientationLabel)
                MetricRow("CPU ABIs", dev.abiList)
                MetricRow(
                    "Storage",
                    "${DeviceDiagnosticEngine.formatBytes(dev.availableStorageBytes)} / ${DeviceDiagnosticEngine.formatBytes(dev.totalStorageBytes)}"
                )
                MetricRow(
                    "RAM",
                    "${DeviceDiagnosticEngine.formatBytes(dev.availableRamBytes)} / ${DeviceDiagnosticEngine.formatBytes(dev.totalRamBytes)}"
                )
                MetricRow(
                    "Battery",
                    "${dev.battery.levelPercent?.let { "$it%" } ?: "Unavailable"} (${dev.battery.chargeSource})"
                )
            }
        }

        item {
            DiagnosticCard {
                Text(if (lang == AppLanguage.EN) "Permission Status" else "পারমিশন অবস্থা", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                MetricRow(
                    "Camera",
                    if (dev.permissions.cameraGranted) strings.permissionGranted else strings.permissionDenied,
                    if (dev.permissions.cameraGranted) StatusSuccess else StatusWarning
                )
                MetricRow(
                    "Microphone",
                    if (dev.permissions.microphoneGranted) strings.permissionGranted else strings.permissionDenied,
                    if (dev.permissions.microphoneGranted) StatusSuccess else StatusWarning
                )
                MetricRow(
                    "Location (Coarse)",
                    if (dev.permissions.locationGranted) strings.permissionGranted else strings.permissionDenied,
                    if (dev.permissions.locationGranted) StatusSuccess else TextSecondary
                )
                MetricRow(
                    "SAF Folder Access",
                    if (dev.permissions.safFolderAuthorized) strings.permissionGranted else strings.permissionDenied,
                    if (dev.permissions.safFolderAuthorized) StatusSuccess else TextSecondary
                )
            }
        }

        item {
            DiagnosticCard {
                Text(if (lang == AppLanguage.EN) "Hardware Capabilities" else "হার্ডওয়্যার সক্ষমতা", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                MetricRow("Rear / Any Camera", if (dev.hardware.hasCamera) "Available" else "No")
                MetricRow("Front Camera", if (dev.hardware.hasFrontCamera) "Available" else "No")
                MetricRow("Microphone", if (dev.hardware.hasMicrophone) "Available" else "No")
                MetricRow("Wi-Fi", if (dev.hardware.hasWifi) "Available" else "No")
                MetricRow("Bluetooth", if (dev.hardware.hasBluetooth) "Available" else "No")
                MetricRow("NFC", if (dev.hardware.hasNfc) "Available" else "Unavailable")
                MetricRow("Fingerprint", if (dev.hardware.hasFingerprint) "Available" else "Unavailable")
                MetricRow("Active Sensors", "${dev.hardware.sensorCount} detected")
            }
        }

        item {
            DiagnosticCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryTouchButton(
                        text = strings.devFullDiag,
                        icon = Icons.Default.PlayArrow,
                        testTag = "dev_btn_full_diag",
                        onClick = { vm.runFullDiagnosis() },
                        modifier = Modifier.fillMaxWidth()
                    )
                    SecondaryTouchButton(
                        text = strings.devCheckPerms,
                        icon = Icons.Default.CheckCircle,
                        testTag = "dev_btn_check_perms",
                        onClick = {
                            multiPermLauncher.launch(
                                arrayOf(
                                    Manifest.permission.CAMERA,
                                    Manifest.permission.RECORD_AUDIO,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    SecondaryTouchButton(
                        text = strings.devCheckHardware,
                        icon = Icons.Default.Memory,
                        testTag = "dev_btn_check_hw",
                        onClick = { vm.checkHardwareOnly() },
                        modifier = Modifier.fillMaxWidth()
                    )
                    SecondaryTouchButton(
                        text = strings.devRefreshInfo,
                        icon = Icons.Default.Refresh,
                        testTag = "dev_btn_refresh",
                        onClick = { vm.refreshDeviceInfo() },
                        modifier = Modifier.fillMaxWidth()
                    )
                    SecondaryTouchButton(
                        text = strings.devGenerateReport,
                        icon = Icons.Default.Assessment,
                        testTag = "dev_btn_generate_report",
                        onClick = onNavigateToReports,
                        modifier = Modifier.fillMaxWidth()
                    )
                    SecondaryTouchButton(
                        text = strings.openAppSettings,
                        icon = Icons.Default.Settings,
                        testTag = "dev_btn_app_settings",
                        onClick = { SystemIntents.openAppDetailsSettings(context) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}
