package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.MobileCareViewModel
import com.example.diagnostics.DeviceDiagnosticEngine
import com.example.diagnostics.FileCategory
import com.example.diagnostics.ScannedSafFile
import com.example.diagnostics.StorageFilter
import com.example.diagnostics.SystemIntents
import com.example.i18n.AppLanguage
import com.example.i18n.AppStrings
import com.example.ui.components.ConfirmDeleteDialog
import com.example.ui.components.DiagnosticCard
import com.example.ui.components.MetricRow
import com.example.ui.components.PrimaryTouchButton
import com.example.ui.components.SecondaryTouchButton
import com.example.ui.components.SectionHeader
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.StatusWarningContainer
import com.example.ui.theme.TextSecondary

@Composable
fun StorageCleanerScreen(vm: MobileCareViewModel) {
    val context = LocalContext.current
    val lang by vm.language.collectAsStateWithLifecycle()
    val strings = AppStrings.get(lang)
    val device by vm.deviceState.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val state by vm.storageState.collectAsStateWithLifecycle()

    var showDeleteDialog by remember { mutableStateOf(false) }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            vm.onSafFolderSelected(context, uri)
        }
    }

    val largeThresholdBytes = settings.largeFileThresholdMb.toLong() * 1024L * 1024L
    val oldCutoffMs = System.currentTimeMillis() - settings.oldFileThresholdDays.toLong() * 24L * 3600L * 1000L

    val filteredFiles = remember(state.files, state.selectedFilter, state.selectedCategory, largeThresholdBytes, oldCutoffMs) {
        state.files.filter { file ->
            val catOk = state.selectedCategory == null || file.category == state.selectedCategory
            val filterOk = when (state.selectedFilter) {
                StorageFilter.ALL -> true
                StorageFilter.LARGE -> file.sizeBytes >= largeThresholdBytes
                StorageFilter.OLD -> file.lastModifiedMs in 1 until oldCutoffMs
                StorageFilter.TEMP -> file.category == FileCategory.TEMP_LOG
            }
            catOk && filterOk
        }
    }

    val categorySizes = remember(state.files) {
        state.files.groupBy { it.category }.mapValues { (_, list) -> list.sumOf { it.sizeBytes } }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = strings.storageCleaner,
                subtitle = if (lang == AppLanguage.EN) {
                    "Authorized SAF Folder Scan, Category Breakdown & Safe Deletion"
                } else {
                    "অনুমোদিত ফোল্ডার স্ক্যান, ক্যাটাগরি বিশ্লেষণ ও নিরাপদ ডিলিট"
                },
                icon = Icons.Default.DeleteSweep
            )
        }

        item {
            DiagnosticCard {
                MetricRow(
                    if (lang == AppLanguage.EN) "Internal Free Storage" else "ফাঁকা স্টোরেজ",
                    "${DeviceDiagnosticEngine.formatBytes(device.availableStorageBytes)} / ${DeviceDiagnosticEngine.formatBytes(device.totalStorageBytes)}"
                )
                MetricRow(
                    if (lang == AppLanguage.EN) "Authorized Folder" else "অনুমোদিত ফোল্ডার",
                    state.folderDisplayName.ifBlank { if (lang == AppLanguage.EN) "None Selected" else "নির্বাচিত নয়" }
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryTouchButton(
                        text = strings.pickFolder,
                        icon = Icons.Default.FolderOpen,
                        testTag = "storage_pick_folder",
                        onClick = { folderPickerLauncher.launch(null) },
                        modifier = Modifier.weight(1f)
                    )
                    SecondaryTouchButton(
                        text = strings.scanSelectedFolder,
                        icon = Icons.Default.Refresh,
                        testTag = "storage_rescan_folder",
                        enabled = state.folderUri != null && !state.isScanning,
                        onClick = { vm.scanAuthorizedFolder() },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (state.isScanning) {
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = CyanAccent)
                    Text(
                        "${state.scannedCount} files • ${state.currentFileLabel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                if (state.lastActionMessage.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(state.lastActionMessage, style = MaterialTheme.typography.bodySmall, color = StatusSuccess)
                }
            }
        }

        if (state.files.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StorageFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = state.selectedFilter == filter,
                            onClick = { vm.setStorageFilter(filter) },
                            label = {
                                Text(
                                    when (filter) {
                                        StorageFilter.ALL -> "All (${state.files.size})"
                                        StorageFilter.LARGE -> "> ${settings.largeFileThresholdMb}MB"
                                        StorageFilter.OLD -> "> ${settings.oldFileThresholdDays}d"
                                        StorageFilter.TEMP -> "Temp/Log"
                                    }
                                )
                            }
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = state.selectedCategory == null,
                        onClick = { vm.setStorageCategory(null) },
                        label = { Text("All Categories") }
                    )
                    FileCategory.entries.forEach { cat ->
                        val bytes = categorySizes[cat] ?: 0L
                        if (bytes > 0L) {
                            FilterChip(
                                selected = state.selectedCategory == cat,
                                onClick = { vm.setStorageCategory(if (state.selectedCategory == cat) null else cat) },
                                label = { Text("${cat.name} (${DeviceDiagnosticEngine.formatBytes(bytes)})") }
                            )
                        }
                    }
                }
            }

            if (state.selectedUris.isNotEmpty()) {
                item {
                    PrimaryTouchButton(
                        text = "${strings.deleteSelected} (${state.selectedUris.size})",
                        icon = Icons.Default.Delete,
                        testTag = "storage_delete_selected",
                        containerColor = StatusError,
                        onClick = { showDeleteDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            items(filteredFiles.take(150), key = { it.uri.toString() }) { file ->
                val checked = file.uri in state.selectedUris
                DiagnosticCard(
                    modifier = Modifier.clickable { vm.toggleStorageFileSelection(file.uri) }
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { vm.toggleStorageFileSelection(file.uri) }
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = file.name,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${file.category.name} • ${DeviceDiagnosticEngine.formatBytes(file.sizeBytes)} • ${file.relativePath}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }

    if (showDeleteDialog) {
        ConfirmDeleteDialog(
            title = strings.confirmDeleteTitle,
            message = strings.confirmDeleteMessage,
            confirmText = strings.confirm,
            cancelText = strings.cancel,
            onConfirm = {
                showDeleteDialog = false
                vm.deleteSelectedStorageFiles()
            },
            onDismiss = { showDeleteDialog = false }
        )
    }
}

@Composable
fun DuplicateFinderScreen(vm: MobileCareViewModel) {
    val context = LocalContext.current
    val lang by vm.language.collectAsStateWithLifecycle()
    val strings = AppStrings.get(lang)
    val storageState by vm.storageState.collectAsStateWithLifecycle()
    val dupState by vm.duplicateState.collectAsStateWithLifecycle()

    var previewFile by remember { mutableStateOf<ScannedSafFile?>(null) }
    var showConfirmDelete by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            vm.onSafFolderSelected(context, uri)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = strings.duplicateFinder,
                subtitle = if (lang == AppLanguage.EN) {
                    "Size + SHA-256 Hash Duplicate Detection with Pause/Resume/Stop"
                } else {
                    "সাইজ ও SHA-256 হ্যাশ দিয়ে ডুপ্লিকেট ফাইল শনাক্তকরণ"
                },
                icon = Icons.Default.ContentCopy
            )
        }

        item {
            DiagnosticCard {
                Text(strings.keepOneCopyNotice, style = MaterialTheme.typography.bodySmall, color = CyanAccent)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (storageState.folderUri == null) {
                        PrimaryTouchButton(
                            text = strings.pickFolder,
                            icon = Icons.Default.FolderOpen,
                            testTag = "dup_pick_folder",
                            onClick = { folderPicker.launch(null) },
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        PrimaryTouchButton(
                            text = if (lang == AppLanguage.EN) "Find Duplicates" else "ডুপ্লিকেট খুঁজুন",
                            icon = Icons.Default.PlayArrow,
                            testTag = "dup_start_scan",
                            enabled = !dupState.isScanning,
                            onClick = { vm.startDuplicateScan() },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                if (dupState.isScanning) {
                    Spacer(Modifier.height(10.dp))
                    val progress = if (dupState.totalCandidateCount > 0) {
                        dupState.processedCount.toFloat() / dupState.totalCandidateCount.toFloat()
                    } else 0f
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = CyanAccent)
                    Text(
                        "${dupState.processedCount}/${dupState.totalCandidateCount} • ${dupState.currentFileLabel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryTouchButton(
                            text = if (dupState.isPaused) strings.resumeScan else strings.pauseScan,
                            icon = if (dupState.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            testTag = "dup_pause_resume",
                            onClick = { vm.toggleDuplicatePause() },
                            modifier = Modifier.weight(1f)
                        )
                        SecondaryTouchButton(
                            text = strings.stopScan,
                            icon = Icons.Default.Stop,
                            testTag = "dup_stop",
                            onClick = { vm.stopDuplicateScan() },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                if (dupState.lastActionMessage.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(dupState.lastActionMessage, style = MaterialTheme.typography.bodySmall, color = StatusSuccess)
                }
            }
        }

        if (dupState.selectedUris.isNotEmpty()) {
            item {
                PrimaryTouchButton(
                    text = "${strings.deleteSelected} (${dupState.selectedUris.size})",
                    icon = Icons.Default.Delete,
                    testTag = "dup_delete_selected",
                    containerColor = StatusError,
                    onClick = { showConfirmDelete = true },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        items(dupState.groups, key = { it.hash }) { group ->
            DiagnosticCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "${group.files.size} copies • ${DeviceDiagnosticEngine.formatBytes(group.sizeBytes)} each",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        "Reclaim ${DeviceDiagnosticEngine.formatBytes(group.reclaimableBytes)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = CyanAccent
                    )
                }
                Spacer(Modifier.height(8.dp))
                group.files.forEach { file ->
                    val checked = file.uri in dupState.selectedUris
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { previewFile = file }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { vm.toggleDuplicateSelection(group, file.uri) }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(file.relativePath, style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

    if (previewFile != null) {
        val f = previewFile!!
        AlertDialog(
            onDismissRequest = { previewFile = null },
            title = { Text(f.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Path: ${f.relativePath}")
                    Text("Size: ${DeviceDiagnosticEngine.formatBytes(f.sizeBytes)}")
                    Text("Type: ${f.mimeType.ifBlank { f.category.name }}")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(f.uri, f.mimeType.ifBlank { "*/*" })
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try {
                        context.startActivity(viewIntent)
                    } catch (_: Exception) {
                    }
                    previewFile = null
                }) {
                    Text("Open Preview")
                }
            },
            dismissButton = {
                TextButton(onClick = { previewFile = null }) {
                    Text(strings.cancel)
                }
            }
        )
    }

    if (showConfirmDelete) {
        ConfirmDeleteDialog(
            title = strings.confirmDeleteTitle,
            message = strings.confirmDeleteMessage,
            confirmText = strings.confirm,
            cancelText = strings.cancel,
            onConfirm = {
                showConfirmDelete = false
                vm.deleteSelectedDuplicates()
            },
            onDismiss = { showConfirmDelete = false }
        )
    }
}

@Composable
fun CacheCleanerScreen(vm: MobileCareViewModel) {
    val context = LocalContext.current
    val lang by vm.language.collectAsStateWithLifecycle()
    val strings = AppStrings.get(lang)
    val summary by vm.cacheSummary.collectAsStateWithLifecycle()
    val msg by vm.cacheActionMessage.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = strings.cacheCleaner,
                subtitle = if (lang == AppLanguage.EN) {
                    "Authorized App Cache & System Storage Shortcuts"
                } else {
                    "অনুমোদিত অ্যাপ ক্যাশ পরিষ্কার ও সিস্টেম শর্টকাট"
                },
                icon = Icons.Default.CleaningServices
            )
        }

        item {
            DiagnosticCard {
                MetricRow("App Internal Cache", DeviceDiagnosticEngine.formatBytes(summary.appInternalCacheBytes))
                MetricRow("App External Cache", DeviceDiagnosticEngine.formatBytes(summary.appExternalCacheBytes))
                MetricRow("Temp Diagnostic Files", DeviceDiagnosticEngine.formatBytes(summary.appTempBytes))
                MetricRow(
                    "Total Reclaimable (This App)",
                    DeviceDiagnosticEngine.formatBytes(summary.totalReclaimableBytes),
                    CyanAccent
                )
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryTouchButton(
                        text = strings.clearAppCache,
                        icon = Icons.Default.CleaningServices,
                        testTag = "cache_clear_own_btn",
                        onClick = { vm.clearOwnAppCache() },
                        modifier = Modifier.fillMaxWidth()
                    )
                    SecondaryTouchButton(
                        text = strings.clearTempFiles,
                        icon = Icons.Default.Delete,
                        testTag = "cache_clear_temp_btn",
                        onClick = { vm.clearOwnTempFiles() },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (msg.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = StatusSuccess)
                }
            }
        }

        item {
            DiagnosticCard(
                borderColor = StatusWarning,
                containerColor = StatusWarningContainer
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Icon(Icons.Default.Warning, contentDescription = null, tint = StatusWarning)
                    Spacer(Modifier.width(8.dp))
                    Text(strings.osCacheLimitationTitle, style = MaterialTheme.typography.titleSmall, color = StatusWarning)
                }
                Spacer(Modifier.height(6.dp))
                Text(strings.osCacheLimitationDesc, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                SecondaryTouchButton(
                    text = strings.openStorageSettings,
                    icon = Icons.Default.Settings,
                    testTag = "cache_open_storage_settings",
                    onClick = { SystemIntents.openStorageSettings(context) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
