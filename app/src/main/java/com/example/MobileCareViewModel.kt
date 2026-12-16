@file:OptIn(
    com.google.firebase.ai.type.PublicPreviewAPI::class,
    kotlinx.coroutines.ExperimentalCoroutinesApi::class
)

package com.example

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AiDoctorRepository
import com.example.ai.GroundingSource
import com.example.ai.WavAudioPlayer
import com.example.data.DiagnosticReport
import com.example.data.FixOutcome
import com.example.data.LocalSettings
import com.example.data.MobileCareRepository
import com.example.data.PagedResult
import com.example.data.PreferencesStore
import com.example.data.QuickFixBatchItem
import com.example.data.QuickFixLog
import com.example.data.UserDiagnosticSummary
import com.example.data.UserPreferences
import com.example.diagnostics.CacheSummary
import com.example.diagnostics.CameraDiagnosticEngine
import com.example.diagnostics.CameraDiagnosticState
import com.example.diagnostics.CameraErrorCategory
import com.example.diagnostics.CameraFixAction
import com.example.diagnostics.CameraLensType
import com.example.diagnostics.DeviceDiagnosticEngine
import com.example.diagnostics.DeviceDiagnosticState
import com.example.diagnostics.DuplicateGroup
import com.example.diagnostics.FileCategory
import com.example.diagnostics.NetworkDiagnosticEngine
import com.example.diagnostics.NetworkDiagnosticState
import com.example.diagnostics.NetworkHealthStatus
import com.example.diagnostics.ScannedSafFile
import com.example.diagnostics.StorageAndDuplicateEngine
import com.example.diagnostics.StorageFilter
import com.example.diagnostics.SystemIntents
import com.example.i18n.AppLanguage
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.LiveSession
import com.google.firebase.ai.type.content
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface CloudState<out T> {
    data object Loading : CloudState<Nothing>
    data class Success<T>(val data: T) : CloudState<T>
    data class Error(val message: String) : CloudState<Nothing>
}

data class PaginatedListState<T>(
    val items: List<T>,
    val hasMore: Boolean,
    val isLoadingMore: Boolean
)

data class DiagnosticLogEntry(
    val timestampLabel: String,
    val module: String,
    val message: String,
    val isError: Boolean = false
)

data class StorageUiState(
    val folderUri: Uri? = null,
    val folderDisplayName: String = "",
    val isScanning: Boolean = false,
    val scannedCount: Int = 0,
    val currentFileLabel: String = "",
    val files: List<ScannedSafFile> = emptyList(),
    val selectedFilter: StorageFilter = StorageFilter.ALL,
    val selectedCategory: FileCategory? = null,
    val selectedUris: Set<Uri> = emptySet(),
    val lastActionMessage: String = ""
)

data class DuplicateUiState(
    val isScanning: Boolean = false,
    val isPaused: Boolean = false,
    val processedCount: Int = 0,
    val totalCandidateCount: Int = 0,
    val currentFileLabel: String = "",
    val groups: List<DuplicateGroup> = emptyList(),
    val selectedUris: Set<Uri> = emptySet(),
    val lastActionMessage: String = ""
)

data class DetectedIssue(
    val issueId: String,
    val module: String,
    val titleBn: String,
    val titleEn: String,
    val causeBn: String,
    val causeEn: String,
    val solutionBn: String,
    val solutionEn: String,
    val errorDetails: String,
    val outcome: FixOutcome = FixOutcome.OPEN,
    val resultDetail: String = ""
)

data class AiMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val sources: List<GroundingSource> = emptyList(),
    val searchEntryPointHtml: String? = null,
    val isDeepThinking: Boolean = false
)

data class AiUiState(
    val messages: List<AiMessage> = emptyList(),
    val isGenerating: Boolean = false,
    val isDeepThinkingEnabled: Boolean = false,
    val isTtsLoading: Boolean = false,
    val isLiveVoiceActive: Boolean = false,
    val isLiveVoiceConnecting: Boolean = false,
    val errorMessage: String? = null
)

class MobileCareViewModel(
    private val appContext: Context,
    private val repository: MobileCareRepository,
    private val preferencesStore: PreferencesStore,
    private val aiRepository: AiDoctorRepository,
    private val wavPlayer: WavAudioPlayer,
    private val currentUserId: String
) : ViewModel() {

    companion object {
        private const val TAG = "MobileCareVM"
        private const val STOP_TIMEOUT_MS = 5000L
    }

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val _settings = MutableStateFlow(LocalSettings())
    val settings: StateFlow<LocalSettings> = _settings.asStateFlow()

    val language: StateFlow<AppLanguage> = _settings
        .map { AppLanguage.fromCode(it.language) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppLanguage.BN)

    val cloudSummary: StateFlow<UserDiagnosticSummary?> = repository.observeSummary(currentUserId)
        .catch { error ->
            val fsError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fsError == null && error is CancellationException) throw error
            Log.w(TAG, "Summary observer error", fsError ?: error)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    private val _reportsUnresolvedOnly = MutableStateFlow(false)
    val reportsUnresolvedOnly: StateFlow<Boolean> = _reportsUnresolvedOnly.asStateFlow()
    private val _extraReports = MutableStateFlow<List<DiagnosticReport>>(emptyList())
    private val _reportsNextCursor = MutableStateFlow<DocumentSnapshot?>(null)
    private val _reportsExtraHasMore = MutableStateFlow<Boolean?>(null)
    private val _isLoadingMoreReports = MutableStateFlow(false)

    private val headReportsState: StateFlow<CloudState<PagedResult<DiagnosticReport>>> =
        _reportsUnresolvedOnly
            .flatMapLatest { unresolvedOnly ->
                repository.observeReportsPage(currentUserId, unresolvedOnly)
                    .map<PagedResult<DiagnosticReport>, CloudState<PagedResult<DiagnosticReport>>> {
                        CloudState.Success(it)
                    }
                    .catch { error ->
                        val fsError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (fsError == null && error is CancellationException) throw error
                        emit(CloudState.Error((fsError ?: error).localizedMessage ?: "Failed to load reports"))
                    }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), CloudState.Loading)

    val cloudReports: StateFlow<CloudState<PaginatedListState<DiagnosticReport>>> = combine(
        headReportsState,
        _extraReports,
        _reportsExtraHasMore,
        _isLoadingMoreReports
    ) { headState, extra, extraHasMore, isLoadingMore ->
        when (headState) {
            is CloudState.Loading -> CloudState.Loading
            is CloudState.Error -> headState
            is CloudState.Success -> {
                val seen = headState.data.items.map { it.id }.toHashSet()
                val merged = headState.data.items + extra.filter { it.id !in seen }
                CloudState.Success(
                    PaginatedListState(
                        items = merged,
                        hasMore = extraHasMore ?: headState.data.hasMore,
                        isLoadingMore = isLoadingMore
                    )
                )
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), CloudState.Loading)

    private val _quickFixModuleFilter = MutableStateFlow<String?>(null)
    val quickFixModuleFilter: StateFlow<String?> = _quickFixModuleFilter.asStateFlow()
    private val _quickFixOutcomeFilter = MutableStateFlow<FixOutcome?>(null)
    val quickFixOutcomeFilter: StateFlow<FixOutcome?> = _quickFixOutcomeFilter.asStateFlow()
    private val _extraQuickFixes = MutableStateFlow<List<QuickFixLog>>(emptyList())
    private val _quickFixesNextCursor = MutableStateFlow<DocumentSnapshot?>(null)
    private val _quickFixesExtraHasMore = MutableStateFlow<Boolean?>(null)
    private val _isLoadingMoreQuickFixes = MutableStateFlow(false)

    private val headQuickFixesState: StateFlow<CloudState<PagedResult<QuickFixLog>>> =
        combine(_quickFixModuleFilter, _quickFixOutcomeFilter) { mod, out -> mod to out }
            .flatMapLatest { (mod, out) ->
                repository.observeQuickFixesPage(currentUserId, mod, out)
                    .map<PagedResult<QuickFixLog>, CloudState<PagedResult<QuickFixLog>>> {
                        CloudState.Success(it)
                    }
                    .catch { error ->
                        val fsError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (fsError == null && error is CancellationException) throw error
                        emit(CloudState.Error((fsError ?: error).localizedMessage ?: "Failed to load quick fixes"))
                    }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), CloudState.Loading)

    val cloudQuickFixes: StateFlow<CloudState<PaginatedListState<QuickFixLog>>> = combine(
        headQuickFixesState,
        _extraQuickFixes,
        _quickFixesExtraHasMore,
        _isLoadingMoreQuickFixes
    ) { headState, extra, extraHasMore, isLoadingMore ->
        when (headState) {
            is CloudState.Loading -> CloudState.Loading
            is CloudState.Error -> headState
            is CloudState.Success -> {
                val seen = headState.data.items.map { it.id }.toHashSet()
                val merged = headState.data.items + extra.filter { it.id !in seen }
                CloudState.Success(
                    PaginatedListState(
                        items = merged,
                        hasMore = extraHasMore ?: headState.data.hasMore,
                        isLoadingMore = isLoadingMore
                    )
                )
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), CloudState.Loading)

    private val _isFullScanRunning = MutableStateFlow(false)
    val isFullScanRunning: StateFlow<Boolean> = _isFullScanRunning.asStateFlow()

    private val _scanProgress = MutableStateFlow(0f)
    val scanProgress: StateFlow<Float> = _scanProgress.asStateFlow()

    private val _logs = MutableStateFlow<List<DiagnosticLogEntry>>(emptyList())
    val logs: StateFlow<List<DiagnosticLogEntry>> = _logs.asStateFlow()

    private val _deviceState = MutableStateFlow(DeviceDiagnosticEngine.collectDeviceState(appContext, false))
    val deviceState: StateFlow<DeviceDiagnosticState> = _deviceState.asStateFlow()

    private val _networkState = MutableStateFlow(NetworkDiagnosticEngine.readActiveNetworkSnapshot(appContext))
    val networkState: StateFlow<NetworkDiagnosticState> = _networkState.asStateFlow()

    private val _cameraState = MutableStateFlow(CameraDiagnosticState())
    val cameraState: StateFlow<CameraDiagnosticState> = _cameraState.asStateFlow()

    // CameraX preview control state
    private val _previewTargetCameraId = MutableStateFlow<String?>(null)
    val previewTargetCameraId: StateFlow<String?> = _previewTargetCameraId.asStateFlow()

    private val _cameraSessionNonce = MutableStateFlow(0)
    val cameraSessionNonce: StateFlow<Int> = _cameraSessionNonce.asStateFlow()

    private val _storageState = MutableStateFlow(StorageUiState())
    val storageState: StateFlow<StorageUiState> = _storageState.asStateFlow()

    private val _duplicateState = MutableStateFlow(DuplicateUiState())
    val duplicateState: StateFlow<DuplicateUiState> = _duplicateState.asStateFlow()

    private val _cacheSummary = MutableStateFlow(StorageAndDuplicateEngine.inspectOwnAppCache(appContext))
    val cacheSummary: StateFlow<CacheSummary> = _cacheSummary.asStateFlow()

    private val _cacheActionMessage = MutableStateFlow("")
    val cacheActionMessage: StateFlow<String> = _cacheActionMessage.asStateFlow()

    private val _detectedIssues = MutableStateFlow<List<DetectedIssue>>(emptyList())
    val detectedIssues: StateFlow<List<DetectedIssue>> = _detectedIssues.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _aiState = MutableStateFlow(AiUiState())
    val aiState: StateFlow<AiUiState> = _aiState.asStateFlow()

    val isTtsPlaying: StateFlow<Boolean> = wavPlayer.isPlaying

    private val duplicatePauseFlow = MutableStateFlow(false)
    private var duplicateScanJob: Job? = null
    private var storageScanJob: Job? = null
    private var liveSession: LiveSession? = null
    private val chatHistory = mutableListOf<Content>()

    init {
        viewModelScope.launch {
            preferencesStore.settingsFlow.collect { local ->
                _settings.value = local
            }
        }
        viewModelScope.launch {
            repository.getPreferencesOnce(currentUserId).onSuccess { remote ->
                if (remote != null) {
                    val merged = LocalSettings(
                        language = remote.language,
                        networkEndpoint = remote.networkEndpoint,
                        largeFileThresholdMb = remote.largeFileThresholdMb,
                        oldFileThresholdDays = remote.oldFileThresholdDays
                    )
                    _settings.value = merged
                    preferencesStore.save(merged)
                }
            }
        }
        refreshCameraDevices()
        refreshDeviceInfo()
        refreshCacheSummary()
    }

    fun clearBanner() {
        _statusBanner.value = null
    }

    private fun appendLog(module: String, message: String, isError: Boolean = false) {
        val entry = DiagnosticLogEntry(
            timestampLabel = timeFormat.format(Date()),
            module = module,
            message = message,
            isError = isError
        )
        _logs.update { (listOf(entry) + it).take(60) }
    }

    // ==================== FULL DIAGNOSIS ====================
    fun runFullDiagnosis() {
        if (_isFullScanRunning.value) return
        viewModelScope.launch {
            _isFullScanRunning.value = true
            _scanProgress.value = 0.1f
            appendLog("System", if (language.value == AppLanguage.EN) "Full diagnostic started" else "পূর্ণাঙ্গ ডায়াগনোসিস শুরু হয়েছে")

            refreshDeviceInfo()
            _scanProgress.value = 0.35f
            appendLog("Device", "${_deviceState.value.manufacturer} ${_deviceState.value.model} (${_deviceState.value.androidVersion})")

            refreshCameraDevices()
            _scanProgress.value = 0.6f
            appendLog(
                "Camera",
                "${_cameraState.value.devices.size} cameras detected",
                _cameraState.value.errorCategory != CameraErrorCategory.NONE
            )

            runNetworkDiagnosis()
            _scanProgress.value = 0.85f

            refreshCacheSummary()
            rebuildDetectedIssues()
            _scanProgress.value = 1f
            _isFullScanRunning.value = false
            appendLog("System", if (language.value == AppLanguage.EN) "Full diagnostic completed" else "পূর্ণাঙ্গ ডায়াগনোসিস সম্পন্ন হয়েছে")
        }
    }

    // ==================== DEVICE & BATTERY ====================
    fun refreshDeviceInfo() {
        val safGranted = _storageState.value.folderUri != null
        _deviceState.value = DeviceDiagnosticEngine.collectDeviceState(appContext, safGranted)
        rebuildDetectedIssues()
    }

    fun checkPermissionsOnly() {
        refreshDeviceInfo()
        val p = _deviceState.value.permissions
        appendLog(
            "Permissions",
            "Camera=${p.cameraGranted}, Mic=${p.microphoneGranted}, Location=${p.locationGranted}, SAF=${p.safFolderAuthorized}"
        )
    }

    fun checkHardwareOnly() {
        refreshDeviceInfo()
        val hw = _deviceState.value.hardware
        appendLog(
            "Hardware",
            "Camera=${hw.hasCamera}, Front=${hw.hasFrontCamera}, Wi-Fi=${hw.hasWifi}, Sensors=${hw.sensorCount}"
        )
    }

    // ==================== NETWORK ====================
    fun refreshNetworkSnapshot() {
        _networkState.value = NetworkDiagnosticEngine.readActiveNetworkSnapshot(appContext)
        appendLog("Network", "Transport: ${_networkState.value.transportLabel}")
        rebuildDetectedIssues()
    }

    fun runNetworkDiagnosis() {
        viewModelScope.launch {
            _networkState.update { it.copy(isTesting = true) }
            val result = NetworkDiagnosticEngine.runFullNetworkDiagnosis(
                appContext,
                _settings.value.networkEndpoint
            )
            _networkState.value = result
            appendLog(
                "Network",
                result.summary(language.value),
                isError = result.status == NetworkHealthStatus.OFFLINE || result.status == NetworkHealthStatus.DNS_ISSUE
            )
            rebuildDetectedIssues()
        }
    }

    fun retryDnsOnly() {
        viewModelScope.launch {
            _networkState.update { it.copy(isTesting = true) }
            val (ok, timeMs, ip) = NetworkDiagnosticEngine.testDnsResolution()
            _networkState.update {
                it.copy(
                    isTesting = false,
                    dnsResolved = ok,
                    dnsTimeMs = timeMs,
                    dnsIpSample = ip,
                    status = if (!ok) NetworkHealthStatus.DNS_ISSUE else it.status
                )
            }
            appendLog("DNS", if (ok) "Resolved dns.google -> $ip (${timeMs}ms)" else "DNS failed: $ip", !ok)
            rebuildDetectedIssues()
        }
    }

    // ==================== CAMERA ====================
    fun refreshCameraDevices() {
        val hasPerm = CameraDiagnosticEngine.hasCameraPermission(appContext)
        val (devices, enumErr) = CameraDiagnosticEngine.enumerateCameras(appContext)
        val effectiveErr = when {
            !hasPerm -> CameraErrorCategory.NOT_ALLOWED_PERMISSION
            enumErr != null -> enumErr
            else -> CameraErrorCategory.NONE
        }
        val (code, bn, en) = CameraDiagnosticEngine.buildErrorMetadata(effectiveErr)
        _cameraState.update {
            it.copy(
                hasPermission = hasPerm,
                devices = devices,
                errorCategory = effectiveErr,
                errorCodeLabel = code,
                explanationBn = bn,
                explanationEn = en,
                suggestedFixes = CameraDiagnosticEngine.suggestedFixesFor(effectiveErr),
                lastCheckMessage = "${devices.size} devices detected"
            )
        }
        rebuildDetectedIssues()
    }

    fun startCameraByLens(lens: CameraLensType) {
        val devices = _cameraState.value.devices
        val target = devices.firstOrNull { it.lensType == lens }
        if (target == null) {
            reportCameraError(CameraErrorCategory.NOT_FOUND, "Requested $lens lens not found")
            return
        }
        startCameraDevice(target.cameraId)
    }

    fun startCameraDevice(cameraId: String) {
        refreshCameraDevices()
        if (!CameraDiagnosticEngine.hasCameraPermission(appContext)) {
            reportCameraError(CameraErrorCategory.NOT_ALLOWED_PERMISSION, "CAMERA permission denied")
            return
        }
        val (ok, probeErr) = CameraDiagnosticEngine.probeCameraAvailability(appContext, cameraId)
        if (!ok) {
            reportCameraError(probeErr, "Camera #$cameraId probe failed")
            return
        }
        val label = _cameraState.value.devices.firstOrNull { it.cameraId == cameraId }?.label ?: "Camera #$cameraId"
        _previewTargetCameraId.value = cameraId
        _cameraSessionNonce.update { it + 1 }
        _cameraState.update {
            it.copy(
                activeCameraId = cameraId,
                activeLensLabel = label,
                isPreviewRunning = true,
                errorCategory = CameraErrorCategory.NONE,
                errorCodeLabel = "",
                explanationBn = "",
                explanationEn = "",
                suggestedFixes = CameraDiagnosticEngine.suggestedFixesFor(CameraErrorCategory.NONE),
                lastCheckMessage = "Active: $label"
            )
        }
        appendLog("Camera", "Started preview on $label")
        rebuildDetectedIssues()
    }

    fun releaseCameraResources() {
        _previewTargetCameraId.value = null
        _cameraSessionNonce.update { it + 1 }
        _cameraState.update {
            it.copy(
                activeCameraId = null,
                isPreviewRunning = false,
                lastCheckMessage = if (language.value == AppLanguage.EN) {
                    "App camera resources released cleanly."
                } else {
                    "অ্যাপের ক্যামেরা রিসোর্স সফলভাবে রিলিজ করা হয়েছে।"
                }
            )
        }
        appendLog("Camera", "Camera preview and tracks released")
    }

    fun restartCameraSession() {
        val currentId = _cameraState.value.activeCameraId
            ?: _cameraState.value.devices.firstOrNull { it.lensType == CameraLensType.REAR }?.cameraId
            ?: _cameraState.value.devices.firstOrNull()?.cameraId
        releaseCameraResources()
        if (currentId != null) {
            startCameraDevice(currentId)
        } else {
            refreshCameraDevices()
        }
    }

    fun reportCameraThrowable(t: Throwable) {
        val category = CameraDiagnosticEngine.mapThrowableToCategory(t)
        reportCameraError(category, t.localizedMessage ?: t.javaClass.simpleName)
    }

    fun reportCameraError(category: CameraErrorCategory, rawMessage: String) {
        val (code, bn, en) = CameraDiagnosticEngine.buildErrorMetadata(category)
        _previewTargetCameraId.value = null
        _cameraState.update {
            it.copy(
                isPreviewRunning = false,
                errorCategory = category,
                errorCodeLabel = code,
                explanationBn = bn,
                explanationEn = en,
                suggestedFixes = CameraDiagnosticEngine.suggestedFixesFor(category),
                lastCheckMessage = rawMessage
            )
        }
        appendLog("Camera", "$code: $rawMessage", isError = true)
        rebuildDetectedIssues()
    }

    // ==================== STORAGE & DUPLICATES & CACHE ====================
    fun onSafFolderSelected(context: Context, uri: Uri) {
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: Exception) {
        }
        _storageState.update {
            it.copy(
                folderUri = uri,
                folderDisplayName = uri.lastPathSegment ?: uri.toString(),
                lastActionMessage = ""
            )
        }
        refreshDeviceInfo()
        scanAuthorizedFolder()
    }

    fun scanAuthorizedFolder() {
        val uri = _storageState.value.folderUri ?: return
        storageScanJob?.cancel()
        storageScanJob = viewModelScope.launch {
            _storageState.update { it.copy(isScanning = true, scannedCount = 0, selectedUris = emptySet()) }
            val files = StorageAndDuplicateEngine.scanSafTree(
                context = appContext,
                treeUri = uri,
                onProgress = { count, fileName ->
                    _storageState.update { it.copy(scannedCount = count, currentFileLabel = fileName) }
                }
            )
            _storageState.update {
                it.copy(
                    isScanning = false,
                    files = files,
                    scannedCount = files.size,
                    lastActionMessage = if (language.value == AppLanguage.EN) {
                        "Scanned ${files.size} files in selected folder."
                    } else {
                        "নির্বাচিত ফোল্ডারে ${files.size}টি ফাইল স্ক্যান করা হয়েছে।"
                    }
                )
            }
            appendLog("Storage", "Scanned ${files.size} SAF files")
        }
    }

    fun setStorageFilter(filter: StorageFilter) {
        _storageState.update { it.copy(selectedFilter = filter) }
    }

    fun setStorageCategory(cat: FileCategory?) {
        _storageState.update { it.copy(selectedCategory = cat) }
    }

    fun toggleStorageFileSelection(uri: Uri) {
        _storageState.update { state ->
            val updated = if (uri in state.selectedUris) state.selectedUris - uri else state.selectedUris + uri
            state.copy(selectedUris = updated)
        }
    }

    fun deleteSelectedStorageFiles() {
        val selected = _storageState.value.files.filter { it.uri in _storageState.value.selectedUris }
        if (selected.isEmpty()) return
        viewModelScope.launch {
            val (deletedCount, bytes) = StorageAndDuplicateEngine.deleteSafFiles(appContext, selected)
            val remaining = _storageState.value.files.filterNot { it.uri in _storageState.value.selectedUris }
            _storageState.update {
                it.copy(
                    files = remaining,
                    selectedUris = emptySet(),
                    lastActionMessage = if (language.value == AppLanguage.EN) {
                        "Deleted $deletedCount files (${DeviceDiagnosticEngine.formatBytes(bytes)} freed)."
                    } else {
                        "${deletedCount}টি ফাইল মুছে ফেলা হয়েছে (${DeviceDiagnosticEngine.formatBytes(bytes)} জায়গা খালি হয়েছে)।"
                    }
                )
            }
            refreshDeviceInfo()
            appendLog("Storage", "Deleted $deletedCount files (${DeviceDiagnosticEngine.formatBytes(bytes)})")
        }
    }

    fun startDuplicateScan() {
        val uri = _storageState.value.folderUri ?: return
        duplicateScanJob?.cancel()
        duplicatePauseFlow.value = false
        duplicateScanJob = viewModelScope.launch {
            _duplicateState.update {
                it.copy(
                    isScanning = true,
                    isPaused = false,
                    processedCount = 0,
                    totalCandidateCount = 0,
                    groups = emptyList(),
                    selectedUris = emptySet(),
                    lastActionMessage = ""
                )
            }
            val files = _storageState.value.files.ifEmpty {
                StorageAndDuplicateEngine.scanSafTree(appContext, uri, duplicatePauseFlow)
            }
            val groups = StorageAndDuplicateEngine.findDuplicates(
                context = appContext,
                files = files,
                isPaused = duplicatePauseFlow,
                onProgress = { idx, total, name ->
                    _duplicateState.update {
                        it.copy(processedCount = idx, totalCandidateCount = total, currentFileLabel = name)
                    }
                }
            )
            // Keep index 0 (oldest original copy) unselected in every group by default!
            val defaultSelections = groups.flatMap { group ->
                group.files.drop(1).map { it.uri }
            }.toSet()

            _duplicateState.update {
                it.copy(
                    isScanning = false,
                    isPaused = false,
                    groups = groups,
                    selectedUris = defaultSelections,
                    lastActionMessage = if (language.value == AppLanguage.EN) {
                        "Found ${groups.size} duplicate groups."
                    } else {
                        "${groups.size}টি ডুপ্লিকেট ফাইল গ্রুপ পাওয়া গেছে।"
                    }
                )
            }
            appendLog("Duplicates", "Found ${groups.size} duplicate groups")
        }
    }

    fun toggleDuplicatePause() {
        val next = !duplicatePauseFlow.value
        duplicatePauseFlow.value = next
        _duplicateState.update { it.copy(isPaused = next) }
    }

    fun stopDuplicateScan() {
        duplicateScanJob?.cancel()
        duplicatePauseFlow.value = false
        _duplicateState.update { it.copy(isScanning = false, isPaused = false) }
    }

    fun toggleDuplicateSelection(group: DuplicateGroup, uri: Uri) {
        _duplicateState.update { state ->
            val current = state.selectedUris
            val currentlySelectedInGroup = group.files.count { it.uri in current }
            val next = if (uri in current) {
                current - uri
            } else {
                // Prevent selecting ALL copies in a group simultaneously so >=1 copy remains safe
                if (currentlySelectedInGroup + 1 >= group.files.size) {
                    _statusBanner.value = if (language.value == AppLanguage.EN) {
                        "At least 1 copy must remain unselected per group."
                    } else {
                        "নিরাপত্তার জন্য প্রতিটি গ্রুপের অন্তত ১টি কপি রাখা আবশ্যক।"
                    }
                    return@update state
                }
                current + uri
            }
            state.copy(selectedUris = next)
        }
    }

    fun deleteSelectedDuplicates() {
        val allGroupFiles = _duplicateState.value.groups.flatMap { it.files }
        val targets = allGroupFiles.filter { it.uri in _duplicateState.value.selectedUris }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            val (deleted, bytes) = StorageAndDuplicateEngine.deleteSafFiles(appContext, targets)
            val remainingGroups = _duplicateState.value.groups.mapNotNull { g ->
                val rem = g.files.filterNot { it.uri in _duplicateState.value.selectedUris }
                if (rem.size >= 2) g.copy(files = rem) else null
            }
            _duplicateState.update {
                it.copy(
                    groups = remainingGroups,
                    selectedUris = emptySet(),
                    lastActionMessage = if (language.value == AppLanguage.EN) {
                        "Removed $deleted duplicates (${DeviceDiagnosticEngine.formatBytes(bytes)} freed)."
                    } else {
                        "${deleted}টি ডুপ্লিকেট ফাইল মুছে ফেলা হয়েছে (${DeviceDiagnosticEngine.formatBytes(bytes)} খালি)।"
                    }
                )
            }
            refreshDeviceInfo()
        }
    }

    fun refreshCacheSummary() {
        _cacheSummary.value = StorageAndDuplicateEngine.inspectOwnAppCache(appContext)
    }

    fun clearOwnAppCache() {
        val freed = StorageAndDuplicateEngine.clearOwnAppCache(appContext)
        refreshCacheSummary()
        _cacheActionMessage.value = if (language.value == AppLanguage.EN) {
            "Cleared this app's cache (${DeviceDiagnosticEngine.formatBytes(freed)} freed)."
        } else {
            "এই অ্যাপের নিজস্ব ক্যাশ পরিষ্কার করা হয়েছে (${DeviceDiagnosticEngine.formatBytes(freed)} খালি)।"
        }
        appendLog("Cache", "Cleared app cache: ${DeviceDiagnosticEngine.formatBytes(freed)}")
    }

    fun clearOwnTempFiles() {
        val freed = StorageAndDuplicateEngine.clearOwnTempOnly(appContext)
        refreshCacheSummary()
        _cacheActionMessage.value = if (language.value == AppLanguage.EN) {
            "Cleared temporary diagnostic files (${DeviceDiagnosticEngine.formatBytes(freed)})."
        } else {
            "অস্থায়ী ডায়াগনস্টিক ফাইল মুছে ফেলা হয়েছে (${DeviceDiagnosticEngine.formatBytes(freed)})।"
        }
    }

    // ==================== QUICK FIX CENTER ====================
    private fun rebuildDetectedIssues() {
        val issues = mutableListOf<DetectedIssue>()
        val cam = _cameraState.value
        if (cam.errorCategory != CameraErrorCategory.NONE) {
            issues.add(
                DetectedIssue(
                    issueId = "cam_${cam.errorCategory.name.lowercase()}",
                    module = "Camera",
                    titleBn = "ক্যামেরা ত্রুটি: ${cam.errorCodeLabel}",
                    titleEn = "Camera Issue: ${cam.errorCodeLabel}",
                    causeBn = cam.explanationBn,
                    causeEn = cam.explanationEn,
                    solutionBn = "রিসোর্স রিলিজ করে সেশন রিস্টার্ট করুন অথবা অ্যাপ অনুমতি/প্রাইভেসি সেটিংস যাচাই করুন।",
                    solutionEn = "Release camera resources and restart session, or verify permission/privacy settings.",
                    errorDetails = cam.lastCheckMessage.ifBlank { cam.errorCodeLabel }
                )
            )
        }

        val net = _networkState.value
        if (net.status == NetworkHealthStatus.OFFLINE || net.status == NetworkHealthStatus.DNS_ISSUE || net.status == NetworkHealthStatus.DEGRADED) {
            issues.add(
                DetectedIssue(
                    issueId = "net_${net.status.name.lowercase()}",
                    module = "Network",
                    titleBn = "নেটওয়ার্ক সমস্যা (${net.status.name})",
                    titleEn = "Network Issue (${net.status.name})",
                    causeBn = net.diagnosisSummaryBn,
                    causeEn = net.diagnosisSummaryEn,
                    solutionBn = "Wi-Fi/নেটওয়ার্ক সেটিংস পরীক্ষা করুন এবং DNS/ইন্টারনেট টেস্ট রিট্রাই করুন।",
                    solutionEn = "Verify Wi-Fi/Private DNS settings and retry connectivity/DNS probes.",
                    errorDetails = net.errorDetail.ifBlank { net.transportLabel }
                )
            )
        }

        val dev = _deviceState.value
        val freeGb = dev.availableStorageBytes / (1024.0 * 1024.0 * 1024.0)
        if (freeGb < 2.0) {
            issues.add(
                DetectedIssue(
                    issueId = "storage_low",
                    module = "Storage",
                    titleBn = "স্টোরেজ কম (< 2 GB বাকি)",
                    titleEn = "Low Free Storage (< 2 GB)",
                    causeBn = "অভ্যন্তরীণ স্টোরেজ প্রায় পূর্ণ (${DeviceDiagnosticEngine.formatBytes(dev.availableStorageBytes)} বাকি)।",
                    causeEn = "Internal storage is nearly full (${DeviceDiagnosticEngine.formatBytes(dev.availableStorageBytes)} left).",
                    solutionBn = "স্টোরেজ ক্লিনার ও ডুপ্লিকেট ফাইল ফাইন্ডার দিয়ে অপ্রয়োজনীয় ফাইল মুছুন।",
                    solutionEn = "Use Storage Cleaner & Duplicate Finder to safely reclaim space.",
                    errorDetails = "${DeviceDiagnosticEngine.formatBytes(dev.availableStorageBytes)} free"
                )
            )
        }

        if (dev.isLowRam) {
            issues.add(
                DetectedIssue(
                    issueId = "memory_low",
                    module = "Performance",
                    titleBn = "কম ফ্রি RAM সতর্কতা",
                    titleEn = "Low Available RAM Warning",
                    causeBn = "Android সিস্টেম মেমোরি চাপে আছে (${DeviceDiagnosticEngine.formatBytes(dev.availableRamBytes)} ফ্রি)।",
                    causeEn = "System memory pressure detected (${DeviceDiagnosticEngine.formatBytes(dev.availableRamBytes)} free).",
                    solutionBn = "ভারী ব্যাকগ্রাউন্ড অ্যাপ বন্ধ করুন (রুট ছাড়া অন্য অ্যাপ জোর করে বন্ধ করা Android-এ সীমাবদ্ধ)।",
                    solutionEn = "Close heavy background apps from Recent Apps or App Settings (OS restricts killing other apps).",
                    errorDetails = "lowMemory=true"
                )
            )
        }

        val batt = dev.battery
        if ((batt.temperatureCelsius ?: 0f) >= 42f || batt.isPowerSaveMode) {
            issues.add(
                DetectedIssue(
                    issueId = "battery_thermal",
                    module = "Battery",
                    titleBn = "ব্যাটারি তাপমাত্রা বা পাওয়ার সতর্কতা",
                    titleEn = "Battery Thermal / Power Notice",
                    causeBn = "তাপমাত্রা: ${batt.temperatureCelsius ?: "-"}°C | Power Saver: ${batt.isPowerSaveMode}",
                    causeEn = "Temp: ${batt.temperatureCelsius ?: "-"}°C | Power Saver: ${batt.isPowerSaveMode}",
                    solutionBn = "চার্জ করার সময় ভারী গেম বা ক্যামেরা ব্যবহার বন্ধ রাখুন এবং ব্যাটারি সেটিংস দেখুন।",
                    solutionEn = "Avoid heavy camera/gaming while charging and inspect Battery Settings.",
                    errorDetails = "Thermal=${batt.thermalStatusLabel}"
                )
            )
        }

        _detectedIssues.value = issues
    }

    fun executeQuickFix(issue: DetectedIssue) {
        viewModelScope.launch {
            val (outcome, detail) = when {
                issue.issueId.startsWith("cam_not_allowed") -> {
                    SystemIntents.openAppDetailsSettings(appContext)
                    FixOutcome.PARTIAL to "Opened App Permission Settings for user grant."
                }
                issue.issueId.startsWith("cam_") -> {
                    releaseCameraResources()
                    restartCameraSession()
                    val resolved = _cameraState.value.errorCategory == CameraErrorCategory.NONE
                    if (resolved) {
                        FixOutcome.SUCCESS to "Camera session restarted and verified."
                    } else {
                        FixOutcome.UNAVAILABLE to "Camera still busy/restricted; requires closing external camera app or OS Settings."
                    }
                }
                issue.issueId.startsWith("net_") -> {
                    runNetworkDiagnosis()
                    val status = _networkState.value.status
                    if (status == NetworkHealthStatus.HEALTHY) {
                        FixOutcome.SUCCESS to "Connectivity & DNS verified healthy."
                    } else {
                        SystemIntents.openWifiSettings(appContext)
                        FixOutcome.PARTIAL to "Probe still failing ($status); opened Wi-Fi Settings."
                    }
                }
                issue.issueId == "storage_low" -> {
                    val freed = StorageAndDuplicateEngine.clearOwnAppCache(appContext)
                    refreshCacheSummary()
                    refreshDeviceInfo()
                    if (freed > 0) {
                        FixOutcome.PARTIAL to "Cleared ${DeviceDiagnosticEngine.formatBytes(freed)} own cache; review SAF folders for more."
                    } else {
                        SystemIntents.openStorageSettings(appContext)
                        FixOutcome.PARTIAL to "Opened System Storage Settings for manual cleanup."
                    }
                }
                issue.issueId == "memory_low" -> {
                    SystemIntents.openAppDetailsSettings(appContext)
                    FixOutcome.UNAVAILABLE to "Android prevents killing third-party app RAM directly; manage apps in System Settings."
                }
                issue.issueId == "battery_thermal" -> {
                    SystemIntents.openBatterySettings(appContext)
                    FixOutcome.PARTIAL to "Opened Android Battery Settings."
                }
                else -> FixOutcome.UNAVAILABLE to "Manual review required."
            }

            _detectedIssues.update { list ->
                list.map {
                    if (it.issueId == issue.issueId) it.copy(outcome = outcome, resultDetail = detail) else it
                }
            }
            repository.upsertQuickFixLog(
                userId = currentUserId,
                issueId = issue.issueId,
                module = issue.module,
                title = issue.titleEn,
                errorDetails = issue.errorDetails,
                outcome = outcome,
                resultDetail = detail
            )
            appendLog("QuickFix", "${issue.module}: ${outcome.name} - $detail", outcome == FixOutcome.UNAVAILABLE)
        }
    }

    // ==================== REPORTS ====================
    fun buildSanitizedReportText(lang: AppLanguage = language.value): String {
        val d = _deviceState.value
        val c = _cameraState.value
        val n = _networkState.value
        val b = d.battery
        return buildString {
            appendLine("=== TANVIR'S MOBILE CARE DIAGNOSTIC REPORT ===")
            appendLine("Generated: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
            appendLine("Language: ${lang.code}")
            appendLine()
            appendLine("[DEVICE]")
            appendLine("Model: ${d.manufacturer} ${d.model} (${d.androidVersion})")
            appendLine("Screen: ${d.screenResolution} (${d.orientationLabel})")
            appendLine("RAM: ${DeviceDiagnosticEngine.formatBytes(d.availableRamBytes)} free / ${DeviceDiagnosticEngine.formatBytes(d.totalRamBytes)}")
            appendLine("Storage: ${DeviceDiagnosticEngine.formatBytes(d.availableStorageBytes)} free / ${DeviceDiagnosticEngine.formatBytes(d.totalStorageBytes)}")
            appendLine("Permissions: Camera=${d.permissions.cameraGranted}, Mic=${d.permissions.microphoneGranted}, Location=${d.permissions.locationGranted}, SAF=${d.permissions.safFolderAuthorized}")
            appendLine()
            appendLine("[CAMERA]")
            appendLine("Detected Lenses: ${c.devices.size} | Active: ${c.activeLensLabel}")
            appendLine("Status: ${if (c.errorCategory == CameraErrorCategory.NONE) "Healthy" else c.errorCodeLabel}")
            if (c.errorCategory != CameraErrorCategory.NONE) {
                appendLine("Explanation: ${c.explanation(lang)}")
            }
            appendLine()
            appendLine("[NETWORK]")
            appendLine("Transport: ${n.transportLabel} | Validated: ${n.isValidated}")
            appendLine("Latency: ${n.latencyMs?.let { "${it}ms" } ?: "N/A"} | Jitter: ${n.jitterMs?.let { "${it}ms" } ?: "N/A"}")
            appendLine("DNS (${n.dnsHostSample}): ${n.dnsResolved ?: "Not Tested"} (${n.dnsIpSample})")
            appendLine("Status: ${n.status.name}")
            appendLine()
            appendLine("[BATTERY]")
            appendLine("Level: ${b.levelPercent?.let { "$it%" } ?: "Unavailable"} (${b.chargeSource})")
            appendLine("Health: ${b.healthLabel} | Temp: ${b.temperatureCelsius?.let { "$it°C" } ?: "Unavailable"} | Thermal: ${b.thermalStatusLabel}")
            appendLine()
            appendLine("[QUICK FIXES & OPEN ISSUES: ${_detectedIssues.value.size}]")
            _detectedIssues.value.forEach {
                appendLine("- [${it.module}] ${it.titleEn} -> ${it.outcome.name}: ${it.resultDetail.ifBlank { it.errorDetails }}")
            }
        }
    }

    fun buildSanitizedReportJson(): String {
        val d = _deviceState.value
        val c = _cameraState.value
        val n = _networkState.value
        val b = d.battery
        return JSONObject().apply {
            put("app", "Tanvir's Mobile Care")
            put("timestamp", System.currentTimeMillis())
            put("device", JSONObject().apply {
                put("manufacturer", d.manufacturer)
                put("model", d.model)
                put("androidVersion", d.androidVersion)
                put("availableStorageBytes", d.availableStorageBytes)
                put("totalStorageBytes", d.totalStorageBytes)
                put("availableRamBytes", d.availableRamBytes)
                put("totalRamBytes", d.totalRamBytes)
            })
            put("camera", JSONObject().apply {
                put("deviceCount", c.devices.size)
                put("errorCategory", c.errorCategory.name)
                put("errorCode", c.errorCodeLabel)
            })
            put("network", JSONObject().apply {
                put("transport", n.transportLabel)
                put("status", n.status.name)
                put("latencyMs", n.latencyMs ?: JSONObject.NULL)
                put("dnsResolved", n.dnsResolved ?: JSONObject.NULL)
            })
            put("battery", JSONObject().apply {
                put("levelPercent", b.levelPercent ?: JSONObject.NULL)
                put("isCharging", b.isCharging)
                put("health", b.healthLabel)
                put("temperatureCelsius", b.temperatureCelsius ?: JSONObject.NULL)
            })
            put("issues", JSONArray(_detectedIssues.value.map {
                JSONObject().apply {
                    put("id", it.issueId)
                    put("module", it.module)
                    put("outcome", it.outcome.name)
                    put("detail", it.errorDetails)
                }
            }))
        }.toString(2)
    }

    fun setQuickFixModuleFilter(module: String?) {
        if (_quickFixModuleFilter.value == module) return
        _extraQuickFixes.value = emptyList()
        _quickFixesNextCursor.value = null
        _quickFixesExtraHasMore.value = null
        _quickFixModuleFilter.value = module
    }

    fun setQuickFixOutcomeFilter(outcome: FixOutcome?) {
        if (_quickFixOutcomeFilter.value == outcome) return
        _extraQuickFixes.value = emptyList()
        _quickFixesNextCursor.value = null
        _quickFixesExtraHasMore.value = null
        _quickFixOutcomeFilter.value = outcome
    }

    fun loadMoreQuickFixes() {
        if (_isLoadingMoreQuickFixes.value) return
        val headSuccess = headQuickFixesState.value as? CloudState.Success ?: return
        val cursor = _quickFixesNextCursor.value ?: headSuccess.data.lastSnapshot ?: return
        val canLoad = _quickFixesExtraHasMore.value ?: headSuccess.data.hasMore
        if (!canLoad) return

        viewModelScope.launch {
            _isLoadingMoreQuickFixes.value = true
            repository.loadMoreQuickFixes(
                userId = currentUserId,
                afterSnapshot = cursor,
                moduleFilter = _quickFixModuleFilter.value,
                outcomeFilter = _quickFixOutcomeFilter.value
            ).onSuccess { nextPage ->
                _extraQuickFixes.update { existing ->
                    val seen = existing.map { it.id }.toHashSet()
                    existing + nextPage.items.filter { it.id !in seen }
                }
                _quickFixesNextCursor.value = nextPage.lastSnapshot ?: cursor
                _quickFixesExtraHasMore.value = nextPage.hasMore
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "Failed to load more history"
            }
            _isLoadingMoreQuickFixes.value = false
        }
    }

    fun setReportsUnresolvedOnly(unresolvedOnly: Boolean) {
        if (_reportsUnresolvedOnly.value == unresolvedOnly) return
        _extraReports.value = emptyList()
        _reportsNextCursor.value = null
        _reportsExtraHasMore.value = null
        _reportsUnresolvedOnly.value = unresolvedOnly
    }

    fun loadMoreReports() {
        if (_isLoadingMoreReports.value) return
        val headSuccess = headReportsState.value as? CloudState.Success ?: return
        val cursor = _reportsNextCursor.value ?: headSuccess.data.lastSnapshot ?: return
        val canLoad = _reportsExtraHasMore.value ?: headSuccess.data.hasMore
        if (!canLoad) return

        viewModelScope.launch {
            _isLoadingMoreReports.value = true
            repository.loadMoreReports(
                userId = currentUserId,
                afterSnapshot = cursor,
                unresolvedOnly = _reportsUnresolvedOnly.value
            ).onSuccess { nextPage ->
                _extraReports.update { existing ->
                    val seen = existing.map { it.id }.toHashSet()
                    existing + nextPage.items.filter { it.id !in seen }
                }
                _reportsNextCursor.value = nextPage.lastSnapshot ?: cursor
                _reportsExtraHasMore.value = nextPage.hasMore
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "Failed to load more reports"
            }
            _isLoadingMoreReports.value = false
        }
    }

    fun saveCurrentReportToCloud() {
        viewModelScope.launch {
            val d = _deviceState.value
            val c = _cameraState.value
            val n = _networkState.value
            val b = d.battery
            val latestAi = _aiState.value.messages.lastOrNull { !it.isUser }?.text
            val batchIssues = _detectedIssues.value.map { issue ->
                QuickFixBatchItem(
                    issueId = issue.issueId,
                    module = issue.module,
                    title = issue.titleEn,
                    errorDetails = issue.errorDetails,
                    outcome = issue.outcome,
                    resultDetail = issue.resultDetail.ifBlank { issue.causeEn }
                )
            }

            val res = repository.saveReportWithBatch(
                userId = currentUserId,
                title = "${d.model} Scan (${SimpleDateFormat("MMM dd HH:mm", Locale.US).format(Date())})",
                deviceSummary = "${d.manufacturer} ${d.model} • ${d.androidVersion} • RAM ${DeviceDiagnosticEngine.formatBytes(d.availableRamBytes)}",
                cameraSummary = if (c.errorCategory == CameraErrorCategory.NONE) "${c.devices.size} cameras OK" else "${c.errorCodeLabel}: ${c.lastCheckMessage}",
                networkSummary = "${n.transportLabel} • ${n.status.name} • ${n.latencyMs?.let { "${it}ms" } ?: "N/A"}",
                storageSummary = "${DeviceDiagnosticEngine.formatBytes(d.availableStorageBytes)} free / ${DeviceDiagnosticEngine.formatBytes(d.totalStorageBytes)}",
                batterySummary = "${b.levelPercent ?: 0}% (${b.chargeSource}) • ${b.temperatureCelsius ?: "-"}°C",
                aiInsights = latestAi,
                unresolvedCount = _detectedIssues.value.count { it.outcome != FixOutcome.SUCCESS },
                quickFixes = batchIssues
            )
            _statusBanner.value = if (res.isSuccess) {
                if (language.value == AppLanguage.EN) "Report & issues saved to cloud." else "রিপোর্ট ও সমস্যাগুলো ক্লাউডে সেভ হয়েছে।"
            } else {
                res.exceptionOrNull()?.localizedMessage ?: "Failed to save report"
            }
        }
    }

    fun deleteCloudReport(reportId: String) {
        viewModelScope.launch {
            repository.deleteReport(currentUserId, reportId)
            _extraReports.update { list -> list.filterNot { it.id == reportId } }
        }
    }

    fun deleteCloudReportsBatch(reportIds: List<String>) {
        if (reportIds.isEmpty()) return
        viewModelScope.launch {
            val res = repository.deleteReportsBatch(currentUserId, reportIds)
            if (res.isSuccess) {
                val idSet = reportIds.toHashSet()
                _extraReports.update { list -> list.filterNot { it.id in idSet } }
            }
        }
    }

    // ==================== SETTINGS ====================
    fun updateLanguage(lang: AppLanguage) {
        val next = _settings.value.copy(language = lang.code)
        saveSettings(next)
    }

    fun saveSettings(next: LocalSettings) {
        _settings.value = next
        viewModelScope.launch {
            preferencesStore.save(next)
            val res = repository.savePreferences(
                userId = currentUserId,
                language = next.language,
                networkEndpoint = next.networkEndpoint,
                largeFileThresholdMb = next.largeFileThresholdMb,
                oldFileThresholdDays = next.oldFileThresholdDays
            )
            _statusBanner.value = if (res.isSuccess) {
                if (next.language == "en") "Settings saved." else "সেটিংস সংরক্ষণ করা হয়েছে।"
            } else {
                if (next.language == "en") "Saved locally (cloud sync pending)." else "লোকালি সেভ হয়েছে (ক্লাউড সিঙ্ক ব্যর্থ)।"
            }
        }
    }

    fun resetSettingsToDefault() {
        saveSettings(LocalSettings())
    }

    // ==================== AI DOCTOR, TTS, LIVE & GROUNDING ====================
    fun toggleDeepThinking(enabled: Boolean) {
        _aiState.update { it.copy(isDeepThinkingEnabled = enabled) }
    }

    fun sendAiMessage(userText: String) {
        val clean = userText.trim()
        if (clean.isBlank() || _aiState.value.isGenerating) return

        val snapshot = buildSanitizedReportText(language.value)
        val augmentedPrompt = "$clean\n\n[Live Device Diagnostic Snapshot]\n$snapshot"
        val userMsgId = "u_${System.currentTimeMillis()}"
        val aiMsgId = "a_${System.currentTimeMillis() + 1}"
        val deep = _aiState.value.isDeepThinkingEnabled

        _aiState.update {
            it.copy(
                messages = it.messages + AiMessage(userMsgId, true, clean) + AiMessage(aiMsgId, false, "", isDeepThinking = deep),
                isGenerating = true,
                errorMessage = null
            )
        }

        viewModelScope.launch {
            try {
                val reply = aiRepository.streamChatTurn(
                    history = chatHistory.toList(),
                    userPrompt = augmentedPrompt,
                    deepThinking = deep,
                    onChunk = { accumulated ->
                        _aiState.update { state ->
                            state.copy(
                                messages = state.messages.map { msg ->
                                    if (msg.id == aiMsgId) msg.copy(text = accumulated) else msg
                                }
                            )
                        }
                    }
                )
                if (reply.isNotBlank()) {
                    chatHistory.add(content("user") { text(clean) })
                    chatHistory.add(content("model") { text(reply) })
                    _aiState.update { it.copy(isGenerating = false) }
                } else {
                    _aiState.update {
                        it.copy(
                            isGenerating = false,
                            errorMessage = "Model returned an empty response."
                        )
                    }
                }
            } catch (e: TimeoutCancellationException) {
                _aiState.update {
                    it.copy(isGenerating = false, errorMessage = "AI request timed out. Please retry.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI chat failed", e)
                _aiState.update {
                    it.copy(isGenerating = false, errorMessage = e.localizedMessage ?: "AI generation failed.")
                }
            }
        }
    }

    fun runWebGroundedTroubleshooting(customTopic: String? = null) {
        if (_aiState.value.isGenerating) return
        val topic = customTopic?.takeIf { it.isNotBlank() } ?: buildString {
            append("Android ")
            append(_deviceState.value.model)
            val cam = _cameraState.value
            if (cam.errorCategory != CameraErrorCategory.NONE) {
                append(" ${cam.errorCodeLabel} camera fix")
            } else if (_networkState.value.status != NetworkHealthStatus.HEALTHY) {
                append(" ${_networkState.value.status.name} DNS wifi troubleshooting")
            } else {
                append(" performance battery camera health optimization tips")
            }
        }
        val langInstr = if (language.value == AppLanguage.EN) "Answer in English." else "বাংলায় উত্তর দিন।"
        val userMsgId = "u_${System.currentTimeMillis()}"
        _aiState.update {
            it.copy(
                messages = it.messages + AiMessage(userMsgId, true, "Search: $topic"),
                isGenerating = true,
                errorMessage = null
            )
        }
        viewModelScope.launch {
            try {
                val res = aiRepository.searchWebFixes("$topic. $langInstr")
                _aiState.update {
                    it.copy(
                        messages = it.messages + AiMessage(
                            id = "a_${System.currentTimeMillis()}",
                            isUser = false,
                            text = res.text,
                            sources = res.sources,
                            searchEntryPointHtml = res.searchEntryPointHtml
                        ),
                        isGenerating = false
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Search grounding failed", e)
                _aiState.update {
                    it.copy(isGenerating = false, errorMessage = e.localizedMessage ?: "Web search failed")
                }
            }
        }
    }

    fun runMapsRepairSearch(cityOrArea: String) {
        if (_aiState.value.isGenerating) return
        val area = cityOrArea.trim().ifBlank { "Dhaka" }
        val query = "Authorized smartphone and Android mobile repair service centers near $area for ${_deviceState.value.manufacturer} ${_deviceState.value.model}"
        val langCode = if (language.value == AppLanguage.EN) "en-US" else "bn-BD"
        _aiState.update {
            it.copy(
                messages = it.messages + AiMessage("u_${System.currentTimeMillis()}", true, "Maps: $area"),
                isGenerating = true,
                errorMessage = null
            )
        }
        viewModelScope.launch {
            try {
                val res = aiRepository.findRepairCentersWithMaps(query, langCode)
                _aiState.update {
                    it.copy(
                        messages = it.messages + AiMessage(
                            id = "a_${System.currentTimeMillis()}",
                            isUser = false,
                            text = res.text,
                            sources = res.sources
                        ),
                        isGenerating = false
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Maps grounding failed", e)
                _aiState.update {
                    it.copy(isGenerating = false, errorMessage = e.localizedMessage ?: "Maps lookup failed")
                }
            }
        }
    }

    fun readTextAloudWithTts(text: String) {
        if (_aiState.value.isTtsLoading) return
        val langCode = if (language.value == AppLanguage.EN) "en-US" else "bn-BD"
        viewModelScope.launch {
            _aiState.update { it.copy(isTtsLoading = true, errorMessage = null) }
            try {
                val wavBytes = aiRepository.synthesizeSpeechWav(text, langCode)
                wavPlayer.playWavBytes(wavBytes) { err ->
                    _aiState.update { it.copy(errorMessage = err) }
                }
                _aiState.update { it.copy(isTtsLoading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "TTS generation failed", e)
                _aiState.update {
                    it.copy(isTtsLoading = false, errorMessage = e.localizedMessage ?: "TTS failed")
                }
            }
        }
    }

    fun stopTtsAudio() {
        wavPlayer.stop()
    }

    fun startLiveVoice() {
        if (_aiState.value.isLiveVoiceActive || _aiState.value.isLiveVoiceConnecting) return
        viewModelScope.launch {
            _aiState.update { it.copy(isLiveVoiceConnecting = true, errorMessage = null) }
            try {
                val session = aiRepository.startLiveVoiceSession(buildSanitizedReportText(language.value))
                liveSession = session
                _aiState.update { it.copy(isLiveVoiceConnecting = false, isLiveVoiceActive = true) }
                appendLog("LiveAI", "Live voice session started")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Live voice failed", e)
                _aiState.update {
                    it.copy(
                        isLiveVoiceConnecting = false,
                        isLiveVoiceActive = false,
                        errorMessage = e.localizedMessage ?: "Live voice failed"
                    )
                }
            }
        }
    }

    fun stopLiveVoice() {
        viewModelScope.launch {
            try {
                liveSession?.stopAudioConversation()
                liveSession?.close()
            } catch (_: Exception) {
            } finally {
                liveSession = null
                _aiState.update { it.copy(isLiveVoiceActive = false, isLiveVoiceConnecting = false) }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        wavPlayer.stop()
        duplicateScanJob?.cancel()
        storageScanJob?.cancel()
        try {
            liveSession?.stopAudioConversation()
        } catch (_: Exception) {
        }
    }
}
