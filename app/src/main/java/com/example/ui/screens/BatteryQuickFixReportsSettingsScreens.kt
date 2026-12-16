package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.CloudState
import com.example.MobileCareViewModel
import com.example.data.FixOutcome
import com.example.data.LocalSettings
import com.example.diagnostics.DeviceDiagnosticEngine
import com.example.diagnostics.SystemIntents
import com.example.firebase.signOut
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
fun BatteryPerformanceScreen(vm: MobileCareViewModel) {
    val context = LocalContext.current
    val lang by vm.language.collectAsStateWithLifecycle()
    val strings = AppStrings.get(lang)
    val dev by vm.deviceState.collectAsStateWithLifecycle()
    val batt = dev.battery

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = strings.batteryPerformance,
                subtitle = if (lang == AppLanguage.EN) {
                    "Battery Telemetry, Temperature, RAM & Power Tips"
                } else {
                    "ব্যাটারি চার্জ, তাপমাত্রা, RAM ও পারফরম্যান্স বিশ্লেষণ"
                },
                icon = Icons.Default.BatteryChargingFull
            )
        }

        item {
            DiagnosticCard {
                MetricRow("Battery Level", batt.levelPercent?.let { "$it%" } ?: strings.unavailableOnDevice)
                MetricRow("Charging State", if (batt.isCharging) "Charging (${batt.chargeSource})" else batt.chargeSource)
                MetricRow("Battery Health", batt.healthLabel)
                MetricRow(
                    "Temperature",
                    batt.temperatureCelsius?.let { String.format("%.1f °C", it) } ?: strings.unavailableOnDevice,
                    if ((batt.temperatureCelsius ?: 0f) >= 42f) StatusError else MaterialTheme.colorScheme.onSurface
                )
                MetricRow("Voltage", batt.voltageMv?.let { "$it mV" } ?: strings.unavailableOnDevice)
                MetricRow("Power Saver Mode", if (batt.isPowerSaveMode) "Active" else "Off")
                MetricRow("Thermal Status", batt.thermalStatusLabel)
                MetricRow(
                    "Available RAM",
                    "${DeviceDiagnosticEngine.formatBytes(dev.availableRamBytes)} / ${DeviceDiagnosticEngine.formatBytes(dev.totalRamBytes)}"
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryTouchButton(
                        text = strings.refresh,
                        icon = Icons.Default.Refresh,
                        testTag = "battery_refresh_btn",
                        onClick = { vm.refreshDeviceInfo() },
                        modifier = Modifier.weight(1f)
                    )
                    SecondaryTouchButton(
                        text = strings.openBatterySettings,
                        icon = Icons.Default.Settings,
                        testTag = "battery_open_settings",
                        onClick = { SystemIntents.openBatterySettings(context) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        item {
            DiagnosticCard {
                Text(
                    if (lang == AppLanguage.EN) "Honest Optimization Advice" else "কার্যকর ব্যাটারি ও স্পিড পরামর্শ",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (lang == AppLanguage.EN) {
                        "• Android prevents third-party apps from force-killing other apps or changing system CPU governors without root.\n• Use Android Battery Settings to restrict high-drain background apps.\n• Keep at least 15% internal storage free for smooth flash performance."
                    } else {
                        "• Android নিরাপত্তার কারণে কোনো অ্যাপ রুট ছাড়া অন্য অ্যাপের ব্যাকগ্রাউন্ড প্রসেস জোর করে বন্ধ করতে পারে না।\n• অতিরিক্ত ব্যাটারি খরচকারী অ্যাপ সীমিত করতে সিস্টেম ব্যাটারি সেটিংস ব্যবহার করুন।\n• দ্রুত পারফরম্যান্সের জন্য কমপক্ষে ১৫% স্টোরেজ খালি রাখুন।"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }
    }
}

@Composable
fun QuickFixCenterScreen(vm: MobileCareViewModel) {
    val lang by vm.language.collectAsStateWithLifecycle()
    val strings = AppStrings.get(lang)
    val issues by vm.detectedIssues.collectAsStateWithLifecycle()
    val cloudLogs by vm.cloudQuickFixes.collectAsStateWithLifecycle()
    val selectedModule by vm.quickFixModuleFilter.collectAsStateWithLifecycle()
    val selectedOutcome by vm.quickFixOutcomeFilter.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = strings.quickFixCenter,
                subtitle = if (lang == AppLanguage.EN) {
                    "Verified Recovery Workflows (No Fake Repairs)"
                } else {
                    "প্রকৃত সমস্যার যাচাইকৃত রিকভারি ও সমাধান"
                },
                icon = Icons.Default.Build
            )
        }

        if (issues.isEmpty()) {
            item {
                DiagnosticCard {
                    StatusPill(strings.statusHealthy, DiagnosticSeverity.SUCCESS)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (lang == AppLanguage.EN) "No active diagnostic errors detected." else "এই মুহূর্তে কোনো সক্রিয় ত্রুটি পাওয়া যায়নি।",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    SecondaryTouchButton(
                        text = strings.runFullScan,
                        icon = Icons.Default.Refresh,
                        testTag = "quickfix_rescan",
                        onClick = { vm.runFullDiagnosis() },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        } else {
            items(issues, key = { it.issueId }) { issue ->
                val sev = when (issue.outcome) {
                    FixOutcome.SUCCESS -> DiagnosticSeverity.SUCCESS
                    FixOutcome.PARTIAL -> DiagnosticSeverity.WARNING
                    FixOutcome.UNAVAILABLE -> DiagnosticSeverity.ERROR
                    FixOutcome.OPEN -> DiagnosticSeverity.INFO
                }
                DiagnosticCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("[${issue.module}]", style = MaterialTheme.typography.labelMedium, color = CyanAccent)
                        StatusPill(issue.outcome.name, sev)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(if (lang == AppLanguage.EN) issue.titleEn else issue.titleBn, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(if (lang == AppLanguage.EN) issue.causeEn else issue.causeBn, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = (if (lang == AppLanguage.EN) "Solution: " else "সমাধান: ") +
                            if (lang == AppLanguage.EN) issue.solutionEn else issue.solutionBn,
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (issue.resultDetail.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(issue.resultDetail, style = MaterialTheme.typography.labelMedium, color = CyanAccent)
                    }
                    Spacer(Modifier.height(10.dp))
                    PrimaryTouchButton(
                        text = if (issue.outcome == FixOutcome.OPEN) strings.attemptFix else strings.retry,
                        icon = Icons.Default.Build,
                        testTag = "fix_attempt_${issue.issueId}",
                        onClick = { vm.executeQuickFix(issue) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        item {
            Text(
                if (lang == AppLanguage.EN) "Saved Quick Fix History" else "পূর্ববর্তী রিকভারি ইতিহাস",
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedOutcome == null,
                    onClick = { vm.setQuickFixOutcomeFilter(null) },
                    label = { Text(strings.filterAll) },
                    modifier = Modifier.testTag("quickfix_filter_outcome_all")
                )
                FixOutcome.entries.forEach { outcome ->
                    FilterChip(
                        selected = selectedOutcome == outcome,
                        onClick = { vm.setQuickFixOutcomeFilter(outcome) },
                        label = { Text(outcome.name) },
                        modifier = Modifier.testTag("quickfix_filter_outcome_${outcome.name.lowercase()}")
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val modules = listOf<String?>(null, "Camera", "Network", "Storage", "Battery")
                modules.forEach { mod ->
                    FilterChip(
                        selected = selectedModule == mod,
                        onClick = { vm.setQuickFixModuleFilter(mod) },
                        label = { Text(mod ?: strings.filterAll) },
                        modifier = Modifier.testTag("quickfix_filter_mod_${mod?.lowercase() ?: "all"}")
                    )
                }
            }
        }

        when (val state = cloudLogs) {
            is CloudState.Loading -> item { CircularProgressIndicator() }
            is CloudState.Error -> item { Text(state.message, color = StatusError) }
            is CloudState.Success -> {
                val page = state.data
                if (page.items.isEmpty()) {
                    item {
                        Text(
                            if (lang == AppLanguage.EN) "No quick fix logs match this filter." else "এই ফিল্টারে কোনো রিকভারি লগ পাওয়া যায়নি।",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                } else {
                    items(page.items, key = { it.id }) { log ->
                        DiagnosticCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("${log.module}: ${log.title}", style = MaterialTheme.typography.titleSmall)
                                StatusPill(
                                    log.outcomeEnum().name,
                                    when (log.outcomeEnum()) {
                                        FixOutcome.SUCCESS -> DiagnosticSeverity.SUCCESS
                                        FixOutcome.PARTIAL -> DiagnosticSeverity.WARNING
                                        else -> DiagnosticSeverity.ERROR
                                    }
                                )
                            }
                            if (log.resultDetail.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(log.resultDetail, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            }
                        }
                    }
                }
                if (page.hasMore) {
                    item {
                        SecondaryTouchButton(
                            text = if (page.isLoadingMore) strings.scanning else strings.loadMore,
                            icon = Icons.Default.Refresh,
                            testTag = "quickfix_load_more_btn",
                            enabled = !page.isLoadingMore,
                            onClick = { vm.loadMoreQuickFixes() },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DiagnosticReportsScreen(vm: MobileCareViewModel) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val lang by vm.language.collectAsStateWithLifecycle()
    val strings = AppStrings.get(lang)
    val reportsState by vm.cloudReports.collectAsStateWithLifecycle()
    val cloudSummary by vm.cloudSummary.collectAsStateWithLifecycle()
    val unresolvedOnly by vm.reportsUnresolvedOnly.collectAsStateWithLifecycle()
    val aiState by vm.aiState.collectAsStateWithLifecycle()
    val isTtsPlaying by vm.isTtsPlaying.collectAsStateWithLifecycle()

    val reportText = vm.buildSanitizedReportText(lang)

    val exportTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(vm.buildSanitizedReportText(lang).toByteArray())
            }
        }
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(vm.buildSanitizedReportJson().toByteArray())
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = strings.diagnosticReports,
                subtitle = if (lang == AppLanguage.EN) {
                    "Sanitized TXT/JSON Export, Cloud Sync & Gemini TTS"
                } else {
                    "সুরক্ষিত TXT/JSON এক্সপোর্ট, ক্লাউড সেভ ও অডিও রিডিং"
                },
                icon = Icons.Default.Assessment
            )
        }

        item {
            DiagnosticCard {
                Text(reportText, style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryTouchButton(
                            text = strings.saveReportCloud,
                            icon = Icons.Default.CloudUpload,
                            testTag = "report_save_cloud",
                            onClick = { vm.saveCurrentReportToCloud() },
                            modifier = Modifier.weight(1f)
                        )
                        PrimaryTouchButton(
                            text = if (isTtsPlaying) strings.aiStopAudio else strings.aiReadAloud,
                            icon = if (isTtsPlaying) Icons.Default.Stop else Icons.Default.VolumeUp,
                            testTag = "report_tts_btn",
                            enabled = !aiState.isTtsLoading,
                            containerColor = CyanAccent,
                            onClick = {
                                if (isTtsPlaying) vm.stopTtsAudio() else vm.readTextAloudWithTts(reportText)
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryTouchButton(
                            text = strings.exportTxt,
                            icon = Icons.Default.Download,
                            testTag = "report_export_txt",
                            onClick = { exportTxtLauncher.launch("mobile_care_report.txt") },
                            modifier = Modifier.weight(1f)
                        )
                        SecondaryTouchButton(
                            text = strings.exportJson,
                            icon = Icons.Default.Download,
                            testTag = "report_export_json",
                            onClick = { exportJsonLauncher.launch("mobile_care_report.json") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryTouchButton(
                            text = strings.copyReport,
                            icon = Icons.Default.ContentCopy,
                            testTag = "report_copy_btn",
                            onClick = { clipboard.setText(AnnotatedString(reportText)) },
                            modifier = Modifier.weight(1f)
                        )
                        SecondaryTouchButton(
                            text = strings.shareReport,
                            icon = Icons.Default.Share,
                            testTag = "report_share_btn",
                            onClick = {
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    putExtra(Intent.EXTRA_TEXT, reportText)
                                    type = "text/plain"
                                }
                                context.startActivity(Intent.createChooser(sendIntent, strings.shareReport))
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (lang == AppLanguage.EN) "Saved Cloud Reports" else "সংরক্ষিত ক্লাউড রিপোর্টসমূহ",
                    style = MaterialTheme.typography.titleMedium
                )
                val totalSaved = cloudSummary?.totalReports
                if (totalSaved != null) {
                    StatusPill(
                        if (lang == AppLanguage.EN) "Total: $totalSaved" else "মোট: $totalSaved",
                        DiagnosticSeverity.INFO
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !unresolvedOnly,
                    onClick = { vm.setReportsUnresolvedOnly(false) },
                    label = { Text(strings.filterAll) },
                    modifier = Modifier.testTag("reports_filter_all")
                )
                FilterChip(
                    selected = unresolvedOnly,
                    onClick = { vm.setReportsUnresolvedOnly(true) },
                    label = { Text(strings.filterUnresolvedOnly) },
                    modifier = Modifier.testTag("reports_filter_unresolved")
                )
            }
        }

        when (val state = reportsState) {
            is CloudState.Loading -> item { CircularProgressIndicator() }
            is CloudState.Error -> item { Text(state.message, color = StatusError) }
            is CloudState.Success -> {
                val page = state.data
                if (page.items.isEmpty()) {
                    item {
                        Text(
                            if (lang == AppLanguage.EN) "No saved cloud reports match this filter." else "এই ফিল্টারে কোনো ক্লাউড রিপোর্ট নেই।",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                } else {
                    items(page.items, key = { it.id }) { rep ->
                        DiagnosticCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(rep.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                IconButton(
                                    onClick = { vm.deleteCloudReport(rep.id) },
                                    modifier = Modifier.testTag("report_delete_${rep.id}")
                                ) {
                                    androidx.compose.material3.Icon(Icons.Default.Delete, contentDescription = "Delete report", tint = StatusError)
                                }
                            }
                            Text(rep.deviceSummary, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            Text(rep.cameraSummary, style = MaterialTheme.typography.bodySmall)
                            Text(rep.networkSummary, style = MaterialTheme.typography.bodySmall)
                            Text(rep.storageSummary, style = MaterialTheme.typography.bodySmall)
                            if (!rep.aiInsights.isNullOrBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text("AI: ${rep.aiInsights}", style = MaterialTheme.typography.bodySmall, color = CyanAccent)
                            }
                        }
                    }
                }
                if (page.hasMore) {
                    item {
                        SecondaryTouchButton(
                            text = if (page.isLoadingMore) strings.scanning else strings.loadMore,
                            icon = Icons.Default.Refresh,
                            testTag = "reports_load_more_btn",
                            enabled = !page.isLoadingMore,
                            onClick = { vm.loadMoreReports() },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(vm: MobileCareViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val settings by vm.settings.collectAsStateWithLifecycle()
    val lang = AppLanguage.fromCode(settings.language)
    val strings = AppStrings.get(lang)

    var endpointInput by remember(settings.networkEndpoint) { mutableStateOf(settings.networkEndpoint) }
    var largeMbInput by remember(settings.largeFileThresholdMb) { mutableStateOf(settings.largeFileThresholdMb.toString()) }
    var oldDaysInput by remember(settings.oldFileThresholdDays) { mutableStateOf(settings.oldFileThresholdDays.toString()) }

    LaunchedEffect(settings) {
        endpointInput = settings.networkEndpoint
        largeMbInput = settings.largeFileThresholdMb.toString()
        oldDaysInput = settings.oldFileThresholdDays.toString()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = strings.settings,
                subtitle = if (lang == AppLanguage.EN) {
                    "Language, Diagnostic Thresholds & Account"
                } else {
                    "ভাষা, স্ক্যান সীমা ও ক্লাউড অ্যাকাউন্ট সেটিংস"
                },
                icon = Icons.Default.Settings
            )
        }

        item {
            DiagnosticCard {
                Text(strings.languageLabel, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppLanguage.entries.forEach { option ->
                        FilterChip(
                            selected = lang == option,
                            onClick = { vm.updateLanguage(option) },
                            label = { Text(option.label) }
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = endpointInput,
                    onValueChange = { endpointInput = it },
                    label = { Text(strings.probeUrlLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = largeMbInput,
                    onValueChange = { largeMbInput = it.filter { ch -> ch.isDigit() } },
                    label = { Text(strings.largeFileMbLabel) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = oldDaysInput,
                    onValueChange = { oldDaysInput = it.filter { ch -> ch.isDigit() } },
                    label = { Text(strings.oldFileDaysLabel) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryTouchButton(
                        text = strings.saveSettings,
                        icon = Icons.Default.Save,
                        testTag = "settings_save_btn",
                        onClick = {
                            vm.saveSettings(
                                LocalSettings(
                                    language = lang.code,
                                    networkEndpoint = endpointInput.trim(),
                                    largeFileThresholdMb = largeMbInput.toIntOrNull() ?: 25,
                                    oldFileThresholdDays = oldDaysInput.toIntOrNull() ?: 90
                                )
                            )
                        },
                        modifier = Modifier.weight(1f)
                    )
                    SecondaryTouchButton(
                        text = strings.resetDefaults,
                        icon = Icons.Default.Restore,
                        testTag = "settings_reset_btn",
                        onClick = { vm.resetSettingsToDefault() },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        item {
            DiagnosticCard {
                SecondaryTouchButton(
                    text = strings.signOut,
                    icon = Icons.Default.Logout,
                    testTag = "settings_sign_out_btn",
                    onClick = { signOut(credentialManager, scope) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
