package com.example.ui

import android.app.ActivityManager
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.AppSettings
import com.example.data.BackendPreference
import com.example.data.ModelDownloader
import com.example.data.ModelRegistry
import com.example.data.SaveFormatPreference
import com.example.data.SettingsRepository
import com.example.data.ThemePreference
import com.example.dsp.BackendType
import com.example.dsp.DspParameters
import com.example.dsp.EditorTool
import com.example.dsp.ExportFormat
import com.example.dsp.ImageIoHelper
import com.example.dsp.ModelCategory
import com.example.dsp.ModelSpec
import com.example.dsp.NativeEngine
import com.example.dsp.SignalDiagnostics
import com.example.dsp.UpscaleMode
import com.example.ui.design.DesignGuards
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

enum class AppRoute {
    HOME,
    EDITOR,
    PROGRESS,
    RESULT,
    SETTINGS,
    MODELS,
    ABOUT,
    DIAGNOSTICS
}

@Immutable
data class InputImageItem(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val cachedFile: File? = null,
    val width: Int = 0,
    val height: Int = 0,
    val thumbnail: Bitmap? = null,
    val isGrayscale: Boolean = false,
    val gpsExif: Map<String, String> = emptyMap()
)

@Immutable
data class BatchResultItem(
    val sourceId: String,
    val title: String,
    val beforeBitmap: Bitmap?,
    val afterBitmap: Bitmap?,
    val displayAfterBitmap: Bitmap? = null,
    val afterThumbnail: Bitmap? = null,
    val beforeFile: File? = null,
    val afterFile: File? = null,
    val width: Int = 0,
    val height: Int = 0,
    val scale: Int = 1,
    val elapsedMs: Long = 0L,
    val backendType: BackendType = BackendType.PURE_DSP,
    val errorReason: String? = null,
    val saved: Boolean = false,
    val gpsExif: Map<String, String> = emptyMap()
) {
    val hasOutput: Boolean
        get() = afterBitmap != null || afterFile != null
}

@Immutable
data class PureScaleAppState(
    val route: AppRoute = AppRoute.HOME,
    val previousRoute: AppRoute = AppRoute.HOME,
    val isRunningBenchmark: Boolean = false,
    val isNcnnLinked: Boolean = false,
    val engineSummary: String = "",
    val installedWeightIds: Set<String> = emptySet(),
    val availableModelIds: Set<String> = emptySet(),
    val downloadingModels: Map<String, Float> = emptyMap(),
    val settings: AppSettings = AppSettings(),
    val totalRamBytes: Long = 0L,
    val isLowRamDevice: Boolean = false,
    val models: List<ModelSpec> = emptyList(),
    val inputs: List<InputImageItem> = emptyList(),
    val focusedInputIndex: Int = 0,
    val selectedCategory: ModelCategory = ModelCategory.PHOTO,
    val selectedModelId: String = "compact_c3",
    val selectedScale: Int = 4,
    val upscaleMode: UpscaleMode = UpscaleMode.HYBRID,
    val params: DspParameters = DspParameters(upscaleFactor = 4),
    val activeTools: Set<EditorTool> = emptySet(),
    val expandedTool: EditorTool? = null,
    val previewBefore: Bitmap? = null,
    val previewAfter: Bitmap? = null,
    val isMagnifierOpen: Boolean = false,
    val isRenderingPreview: Boolean = false,
    val previewRenderMs: Long = 0L,
    val splitPosition: Float = 0.50f,
    val beforeDiagnostics: SignalDiagnostics? = null,
    val afterDiagnostics: SignalDiagnostics? = null,
    val pendingDownloadModel: ModelSpec? = null,
    val jobCurrentIndex: Int = 0,
    val jobTotalCount: Int = 0,
    val jobTileProgress: Float = 0f,
    val jobCurrentPreview: Bitmap? = null,
    val jobStartedAtMs: Long = 0L,
    val results: List<BatchResultItem> = emptyList(),
    val inspectedResultIndex: Int? = null,
    val inspectedBefore: Bitmap? = null,
    val inspectedAfter: Bitmap? = null,
    val isLoadingInspected: Boolean = false,
    val showLeaveUnsavedSheet: Boolean = false,
    val isSaving: Boolean = false,
    val freeStorageMb: Long = 10_000L
) {
    val selectedModel: ModelSpec?
        get() = models.firstOrNull { it.id == selectedModelId }
            ?: models.firstOrNull { it.category == selectedCategory && it.bundled }

    val modelsForCategory: List<ModelSpec>
        get() = models.filter { it.category == selectedCategory }

    val allowedScales: List<Int>
        get() = com.example.dsp.allowedScalesFor(upscaleMode, selectedModel, isNcnnLinked)

    val hasUnsavedResults: Boolean
        get() = results.any { it.hasOutput && !it.saved }

    val succeededCount: Int
        get() = results.count { it.hasOutput }

    val failedCount: Int
        get() = results.count { it.errorReason != null }
}

sealed interface AppEvent {
    data class Snackbar(val message: String) : AppEvent
    data class LaunchShare(val intent: Intent) : AppEvent
}

class PureScaleViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepo = SettingsRepository(application)
    private val _state = MutableStateFlow(PureScaleAppState())
    val state: StateFlow<PureScaleAppState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<AppEvent>(extraBufferCapacity = 6)
    val events: SharedFlow<AppEvent> = _events.asSharedFlow()

    private var previewJob: Job? = null
    private var batchJob: Job? = null
    private var focusJob: Job? = null
    private var diagnosticsJob: Job? = null
    private var inspectJob: Job? = null
    private val cancelFlag = AtomicBoolean(false)
    private val downloadJobs = ConcurrentHashMap<String, Job>()
    private val downloadCancelFlags = ConcurrentHashMap<String, AtomicBoolean>()
    private val downloadConnections = ConcurrentHashMap<String, AtomicReference<HttpURLConnection?>>()
    private val autoSelectAfterDownload: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val modelsDir: File
        get() = File(getApplication<Application>().filesDir, "models").apply { mkdirs() }

    init {
        val ncnn = NativeEngine.isNcnnLinked
        val summary = NativeEngine.engineSummary
        val (totalRam, isLowRam) = readDeviceMemoryInfo(application)
        _state.update {
            it.copy(
                isNcnnLinked = ncnn,
                engineSummary = summary,
                totalRamBytes = totalRam,
                isLowRamDevice = isLowRam
            )
        }

        viewModelScope.launch {
            settingsRepo.settingsFlow.collect { saved ->
                _state.update { it.copy(settings = saved) }
            }
        }

        viewModelScope.launch {
            val startup = withContext(Dispatchers.IO) {
                ImageIoHelper.clearTempCaches(application)
                ModelDownloader.cleanupOrphanedParts(application)
                val registry = ModelRegistry.loadModels(application)
                val weights = NativeEngine.scanInstalledModels(modelsDir.absolutePath)
                val available = scanAvailableModels(registry, weights)
                val freeMb = readFreeStorageMb()
                StartupSnapshot(registry, weights, available, freeMb)
            }
            val initial = settingsRepo.settingsFlow.first()
            val cat = ModelCategory.fromKey(initial.lastCategoryId)
            val savedMode = UpscaleMode.fromKey(initial.lastUpscaleMode)
            val model = startup.registry.firstOrNull { it.id == initial.lastModelId }
                ?: startup.registry.firstOrNull { it.category == cat && it.bundled }
            val modelId = model?.id ?: "compact_c3"
            val startupScale = resolveScaleFor(
                upscaleMode = savedMode,
                model = model,
                preferredScale = _state.value.selectedScale,
                isNcnnLinked = _state.value.isNcnnLinked
            )
            val preset = NativeEngine.modelPreset(modelId, startupScale, initial.grayscaleLockAuto)
            _state.update {
                it.copy(
                    models = startup.registry,
                    installedWeightIds = startup.weights,
                    availableModelIds = startup.available,
                    freeStorageMb = startup.freeMb,
                    selectedCategory = cat,
                    selectedModelId = modelId,
                    selectedScale = startupScale,
                    upscaleMode = savedMode,
                    params = preset
                )
            }
            if (!initial.benchmarkCompleted) {
                runDeviceBenchmark()
            }
        }
    }

    private data class StartupSnapshot(
        val registry: List<ModelSpec>,
        val weights: Set<String>,
        val available: Set<String>,
        val freeMb: Long
    )

    fun navigateTo(route: AppRoute) {
        _state.update {
            it.copy(
                previousRoute = it.route,
                route = route,
                inspectedResultIndex = if (route != AppRoute.RESULT) null else it.inspectedResultIndex
            )
        }
        if (route == AppRoute.DIAGNOSTICS) {
            refreshAfterDiagnostics()
        }
    }

    fun navigateBack() {
        val s = _state.value
        when (s.route) {
            AppRoute.RESULT -> {
                if (s.inspectedResultIndex != null && s.results.size > 1) {
                    inspectJob?.cancel()
                    _state.update {
                        it.copy(
                            inspectedResultIndex = null,
                            inspectedBefore = null,
                            inspectedAfter = null,
                            isLoadingInspected = false
                        )
                    }
                } else if (s.hasUnsavedResults) {
                    _state.update { it.copy(showLeaveUnsavedSheet = true) }
                } else {
                    inspectJob?.cancel()
                    val app = getApplication<Application>()
                    viewModelScope.launch(Dispatchers.IO) {
                        ImageIoHelper.clearExportCache(app)
                        ImageIoHelper.clearResultCache(app)
                    }
                    _state.update {
                        it.copy(
                            route = AppRoute.EDITOR,
                            results = emptyList(),
                            inspectedResultIndex = null,
                            inspectedBefore = null,
                            inspectedAfter = null,
                            isLoadingInspected = false,
                            jobCurrentPreview = null
                        )
                    }
                }
            }
            AppRoute.MODELS, AppRoute.ABOUT -> _state.update { it.copy(route = AppRoute.SETTINGS) }
            AppRoute.DIAGNOSTICS -> _state.update { it.copy(route = AppRoute.EDITOR) }
            AppRoute.PROGRESS -> cancelJob()
            AppRoute.EDITOR -> {
                if (s.isMagnifierOpen) {
                    _state.update { it.copy(isMagnifierOpen = false) }
                } else {
                    clearSessionMediaState(AppRoute.HOME)
                }
            }
            AppRoute.SETTINGS -> _state.update { it.copy(route = AppRoute.HOME) }
            AppRoute.HOME -> Unit
        }
    }

    fun dismissLeaveSheet() {
        _state.update { it.copy(showLeaveUnsavedSheet = false) }
    }

    fun discardAndLeave() {
        clearSessionMediaState(AppRoute.HOME)
    }

    private fun clearSessionMediaState(targetRoute: AppRoute) {
        NativeEngine.cancelPreview()
        previewJob?.cancel()
        focusJob?.cancel()
        diagnosticsJob?.cancel()
        inspectJob?.cancel()
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            if (targetRoute == AppRoute.HOME) {
                NativeEngine.releaseCaches()
            }
            ImageIoHelper.clearTempCaches(app)
        }
        _state.update {
            it.copy(
                showLeaveUnsavedSheet = false,
                inputs = emptyList(),
                focusedInputIndex = 0,
                previewBefore = null,
                previewAfter = null,
                beforeDiagnostics = null,
                afterDiagnostics = null,
                isRenderingPreview = false,
                previewRenderMs = 0L,
                isMagnifierOpen = false,
                activeTools = emptySet(),
                expandedTool = null,
                jobCurrentPreview = null,
                results = emptyList(),
                inspectedResultIndex = null,
                inspectedBefore = null,
                inspectedAfter = null,
                isLoadingInspected = false,
                route = targetRoute
            )
        }
    }

    override fun onCleared() {
        cancelFlag.set(true)
        NativeEngine.cancel()
        previewJob?.cancel()
        batchJob?.cancel()
        focusJob?.cancel()
        diagnosticsJob?.cancel()
        inspectJob?.cancel()
        autoSelectAfterDownload.clear()
        downloadCancelFlags.values.forEach { it.set(true) }
        downloadCancelFlags.clear()
        val pendingConnections = downloadConnections.values.toList()
        downloadConnections.clear()
        downloadJobs.values.forEach { it.cancel() }
        downloadJobs.clear()
        val app = getApplication<Application>()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            pendingConnections.forEach { connRef ->
                try {
                    connRef.getAndSet(null)?.disconnect()
                } catch (_: Throwable) {
                }
            }
            NativeEngine.releaseCaches()
            ImageIoHelper.clearTempCaches(app)
            ModelDownloader.cleanupOrphanedParts(app)
        }
        super.onCleared()
    }

    fun runDeviceBenchmark() {
        if (_state.value.isRunningBenchmark) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            _state.update { it.copy(isRunningBenchmark = true) }
            val result = withContext(Dispatchers.Default) {
                NativeEngine.runBackendBenchmark(modelsDir.absolutePath, app.assets)
            }
            val selectedBackend = if (result.fasterBackend == "GPU") {
                BackendPreference.GPU
            } else {
                BackendPreference.CPU
            }
            val cpuText = if (result.cpuMs > 0f) {
                app.getString(R.string.settings_time_ms, result.cpuMs.toInt())
            } else {
                app.getString(R.string.settings_time_dash)
            }
            val gpuText = if (result.gpuMs > 0f) {
                app.getString(R.string.settings_time_ms, result.gpuMs.toInt())
            } else {
                app.getString(R.string.settings_unavailable).lowercase()
            }
            val summary = when (result.fasterBackend) {
                "GPU" -> app.getString(R.string.msg_benchmark_gpu, gpuText, cpuText)
                "CPU" -> app.getString(R.string.msg_benchmark_cpu, cpuText, gpuText)
                "GPU_FAILED" -> app.getString(R.string.msg_benchmark_gpu_failed)
                else -> app.getString(R.string.msg_benchmark_cpu_only)
            }
            val updatedEngineSummary = NativeEngine.engineSummary
            settingsRepo.saveBenchmark(
                cpuMs = result.cpuMs,
                gpuMs = result.gpuMs,
                gpuMeanAbsDiff = result.gpuMeanAbsDiff,
                gpuVerified = result.gpuVerified,
                gpuDetail = result.gpuDetail,
                fasterBackend = result.fasterBackend,
                selectedBackend = selectedBackend
            )
            _state.update {
                it.copy(
                    isRunningBenchmark = false,
                    engineSummary = updatedEngineSummary
                )
            }
            _events.tryEmit(AppEvent.Snackbar(summary))
        }
    }

    fun addPickedUris(uris: List<Uri>, replace: Boolean = false) {
        if (uris.isEmpty()) return
        val app = getApplication<Application>()
        val existingCount = if (replace) 0 else _state.value.inputs.size
        val remainingSlots = (DesignGuards.MAX_BATCH_INPUTS - existingCount).coerceAtLeast(0)
        if (remainingSlots == 0) {
            _events.tryEmit(
                AppEvent.Snackbar(app.getString(R.string.msg_batch_limit_reached, DesignGuards.MAX_BATCH_INPUTS))
            )
            return
        }
        viewModelScope.launch {
            val newItems = withContext(Dispatchers.IO) {
                uris.take(remainingSlots).mapNotNull { uri ->
                    val imported = ImageIoHelper.importUriToCache(app, uri, 0) ?: return@mapNotNull null
                    val bmp = ImageIoHelper.decodeFile(imported.file, 960) ?: run {
                        imported.file.delete()
                        return@mapNotNull null
                    }
                    val (diag, thumb) = try {
                        val analyzed = NativeEngine.analyzeBitmap(bmp)
                        val scaled = ImageIoHelper.scaleDownIfNeeded(bmp, 360)
                        analyzed to scaled
                    } catch (t: Throwable) {
                        if (!bmp.isRecycled) bmp.recycle()
                        throw t
                    }
                    InputImageItem(
                        title = imported.displayName,
                        cachedFile = imported.file,
                        width = imported.width,
                        height = imported.height,
                        thumbnail = thumb,
                        isGrayscale = diag.isGrayscale,
                        gpsExif = imported.gpsExif
                    )
                }
            }
            if (newItems.isEmpty()) {
                _events.tryEmit(AppEvent.Snackbar(app.getString(R.string.msg_decode_failed)))
                return@launch
            }
            val hadExisting = !replace && _state.value.inputs.isNotEmpty()
            val combined = if (replace) {
                val keepFiles = newItems.mapNotNullTo(HashSet()) { it.cachedFile }
                withContext(Dispatchers.IO) {
                    ImageIoHelper.pruneOrphanedInputCaches(app, keepFiles)
                }
                newItems.take(DesignGuards.MAX_BATCH_INPUTS)
            } else {
                (_state.value.inputs + newItems).take(DesignGuards.MAX_BATCH_INPUTS)
            }
            if (uris.size > remainingSlots) {
                _events.tryEmit(
                    AppEvent.Snackbar(app.getString(R.string.msg_batch_limit_reached, DesignGuards.MAX_BATCH_INPUTS))
                )
            }
            if (hadExisting) {
                // Keep the focused image and active editor adjustments when appending to a batch.
                _state.update { it.copy(inputs = combined) }
            } else {
                val previewBmp = loadFullItemBitmap(combined.first(), 900)
                setInputsAndOpenEditor(combined, previewBmp)
            }
        }
    }

    fun importModelFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            val modelsSnapshot = _state.value.models
            val outcome = withContext(Dispatchers.IO) {
                val importedNames = uris.mapNotNull { ImageIoHelper.importModelFile(app, it) }
                val scanned = NativeEngine.scanInstalledModels(modelsDir.absolutePath)
                val available = scanAvailableModels(modelsSnapshot, scanned)
                val freeMb = readFreeStorageMb()
                Triple(importedNames, scanned to available, freeMb)
            }
            val importedNames = outcome.first
            val (scanned, available) = outcome.second
            _state.update {
                it.copy(
                    installedWeightIds = scanned,
                    availableModelIds = available,
                    freeStorageMb = outcome.third
                )
            }
            val msg = if (importedNames.isEmpty()) {
                app.getString(R.string.msg_select_valid_weights)
            } else {
                app.getString(R.string.msg_imported_files, importedNames.size)
            }
            _events.tryEmit(AppEvent.Snackbar(msg))
        }
    }

    private fun scanAvailableModels(registry: List<ModelSpec>, installed: Set<String>): Set<String> {
        val dir = modelsDir.absolutePath
        val assets = getApplication<Application>().assets
        val out = mutableSetOf<String>()
        out.addAll(installed)
        for (model in registry) {
            if (NativeEngine.hasModel(model.id, dir, assets)) {
                out.add(model.id)
            }
        }
        return out
    }

    private suspend fun setInputsAndOpenEditor(items: List<InputImageItem>, previewBitmap: Bitmap?) {
        focusJob?.cancel()
        diagnosticsJob?.cancel()
        val preview = previewBitmap?.let { src ->
            if (src.width <= 900 && src.height <= 900) {
                src
            } else {
                withContext(Dispatchers.Default) {
                    ImageIoHelper.scaleDownIfNeeded(src, 900)
                }
            }
        }
        val (diag, freeMb) = withContext(Dispatchers.Default) {
            val analyzed = preview?.let { NativeEngine.analyzeBitmap(it) }
            val free = readFreeStorageMb()
            analyzed to free
        }
        val cat = if (diag?.isGrayscale == true) ModelCategory.MANGA else _state.value.selectedCategory
        val currentState = _state.value
        val currentSelected = currentState.selectedModel
        val keepCurrent = currentSelected != null &&
            currentSelected.category == cat &&
            (currentState.upscaleMode != UpscaleMode.PURE_DSP || currentSelected.bundled) &&
            currentSelected.id in currentState.availableModelIds
        val model = if (keepCurrent) {
            currentSelected
        } else {
            currentState.models.firstOrNull { it.category == cat && it.bundled }
                ?: currentSelected
        }
        val modelId = model?.id ?: currentState.selectedModelId
        val scale = resolveScaleFor(
            upscaleMode = currentState.upscaleMode,
            model = model,
            preferredScale = currentState.selectedScale,
            isNcnnLinked = currentState.isNcnnLinked
        )
        val lock = currentState.settings.grayscaleLockAuto && (diag?.isGrayscale == true)
        val params = NativeEngine.modelPreset(modelId, scale, lock)

        _state.update {
            it.copy(
                inputs = items,
                focusedInputIndex = 0,
                selectedCategory = cat,
                selectedModelId = modelId,
                selectedScale = scale,
                params = params,
                activeTools = emptySet(),
                expandedTool = null,
                previewBefore = preview,
                previewAfter = preview,
                beforeDiagnostics = diag,
                afterDiagnostics = null,
                results = emptyList(),
                inspectedResultIndex = null,
                jobCurrentPreview = null,
                isMagnifierOpen = false,
                freeStorageMb = freeMb,
                route = AppRoute.EDITOR
            )
        }
        renderPreview(debounceMs = 0L)
    }

    fun removeInput(id: String) {
        val removed = _state.value.inputs.firstOrNull { it.id == id }
        val remaining = _state.value.inputs.filterNot { it.id == id }
        if (remaining.isEmpty()) {
            clearSessionMediaState(AppRoute.HOME)
            return
        }
        val fileToDelete = removed?.cachedFile
        if (fileToDelete != null) {
            viewModelScope.launch(Dispatchers.IO) {
                fileToDelete.delete()
            }
        }
        val nextIdx = _state.value.focusedInputIndex.coerceIn(0, remaining.lastIndex)
        _state.update { it.copy(inputs = remaining, focusedInputIndex = nextIdx) }
        focusInput(nextIdx)
    }

    fun clearAllInputs() {
        clearSessionMediaState(AppRoute.HOME)
    }

    fun focusInput(index: Int) {
        val item = _state.value.inputs.getOrNull(index) ?: return
        focusJob?.cancel()
        focusJob = viewModelScope.launch {
            val bmp = loadFullItemBitmap(item, 900) ?: return@launch
            coroutineContext.ensureActive()
            val diag = withContext(Dispatchers.Default) { NativeEngine.analyzeBitmap(bmp) }
            coroutineContext.ensureActive()
            _state.update {
                it.copy(
                    focusedInputIndex = index,
                    previewBefore = bmp,
                    previewAfter = bmp,
                    beforeDiagnostics = diag,
                    afterDiagnostics = null
                )
            }
            renderPreview(debounceMs = 0L)
        }
    }

    fun selectCategory(category: ModelCategory) {
        val model = _state.value.models.firstOrNull { it.category == category && it.bundled }
            ?: _state.value.models.firstOrNull { it.category == category }
        val newModelId = model?.id ?: _state.value.selectedModelId
        val scale = resolveScaleFor(
            upscaleMode = _state.value.upscaleMode,
            model = model,
            preferredScale = _state.value.selectedScale,
            isNcnnLinked = _state.value.isNcnnLinked
        )
        val lock = _state.value.settings.grayscaleLockAuto && (_state.value.beforeDiagnostics?.isGrayscale == true)
        val params = NativeEngine.modelPreset(newModelId, scale, lock)
        _state.update {
            it.copy(
                selectedCategory = category,
                selectedModelId = newModelId,
                selectedScale = scale,
                params = params,
                activeTools = emptySet(),
                expandedTool = null
            )
        }
        viewModelScope.launch { settingsRepo.setLastSelection(category.id, newModelId) }
        renderPreview(debounceMs = 0L)
    }

    fun selectModel(model: ModelSpec) {
        if (model.id in _state.value.downloadingModels) return
        val installed = model.id in _state.value.installedWeightIds
        if (!model.bundled && !installed) {
            _state.update { it.copy(pendingDownloadModel = model) }
            return
        }
        val scale = resolveScaleFor(
            upscaleMode = _state.value.upscaleMode,
            model = model,
            preferredScale = _state.value.selectedScale,
            isNcnnLinked = _state.value.isNcnnLinked
        )
        val lock = _state.value.settings.grayscaleLockAuto && (_state.value.beforeDiagnostics?.isGrayscale == true)
        val params = NativeEngine.modelPreset(model.id, scale, lock)
        _state.update {
            it.copy(
                selectedModelId = model.id,
                selectedScale = scale,
                params = params,
                activeTools = emptySet(),
                expandedTool = null
            )
        }
        viewModelScope.launch { settingsRepo.setLastSelection(model.category.id, model.id) }
        renderPreview(debounceMs = 0L)
    }

    fun dismissDownloadSheet() {
        _state.update { it.copy(pendingDownloadModel = null) }
    }

    fun confirmPackDownloadNotice(model: ModelSpec) {
        autoSelectAfterDownload.add(model.id)
        _state.update { it.copy(pendingDownloadModel = null) }
        downloadModel(model)
    }

    fun downloadModel(model: ModelSpec) {
        val app = getApplication<Application>()
        if (!model.isDownloadable) {
            _events.tryEmit(AppEvent.Snackbar(app.getString(R.string.err_no_download_url, model.name)))
            return
        }
        if (downloadJobs.containsKey(model.id)) return

        val cancel = AtomicBoolean(false)
        val connRef = AtomicReference<HttpURLConnection?>(null)
        downloadCancelFlags[model.id] = cancel
        downloadConnections[model.id] = connRef
        _state.update {
            it.copy(downloadingModels = it.downloadingModels + (model.id to 0.01f))
        }
        var launchedJob: Job? = null
        val job = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    ModelDownloader.downloadModel(
                        context = app,
                        model = model,
                        wifiOnly = _state.value.settings.wifiOnlyDownloads,
                        isCancelled = { cancel.get() },
                        activeConnectionRef = connRef,
                        onProgress = { frac ->
                            if (cancel.get()) return@downloadModel
                            _state.update { s ->
                                if (!cancel.get() && downloadCancelFlags[model.id] === cancel && model.id in s.downloadingModels) {
                                    s.copy(downloadingModels = s.downloadingModels + (model.id to frac.coerceIn(0f, 1f)))
                                } else {
                                    s
                                }
                            }
                        }
                    )
                }
                when (result) {
                    ModelDownloader.Result.Success -> {
                        val modelsSnapshot = _state.value.models
                        val (scanned, available, freeMb) = withContext(Dispatchers.IO) {
                            val w = NativeEngine.scanInstalledModels(modelsDir.absolutePath)
                            Triple(w, scanAvailableModels(modelsSnapshot, w), readFreeStorageMb())
                        }
                        val shouldSelect = autoSelectAfterDownload.remove(model.id)
                        var didSwitchModel = false
                        _state.update {
                            val selectNow = shouldSelect &&
                                it.upscaleMode != UpscaleMode.PURE_DSP &&
                                model.id in available
                            if (selectNow) {
                                didSwitchModel = true
                                val newScale = resolveScaleFor(
                                    upscaleMode = it.upscaleMode,
                                    model = model,
                                    preferredScale = it.selectedScale,
                                    isNcnnLinked = it.isNcnnLinked
                                )
                                val lock = it.settings.grayscaleLockAuto && (it.beforeDiagnostics?.isGrayscale == true)
                                val newParams = NativeEngine.modelPreset(model.id, newScale, lock)
                                it.copy(
                                    installedWeightIds = scanned,
                                    availableModelIds = available,
                                    selectedCategory = model.category,
                                    selectedModelId = model.id,
                                    selectedScale = newScale,
                                    params = newParams,
                                    activeTools = emptySet(),
                                    expandedTool = null,
                                    downloadingModels = if (downloadCancelFlags[model.id] === cancel) {
                                        it.downloadingModels - model.id
                                    } else {
                                        it.downloadingModels
                                    },
                                    freeStorageMb = freeMb
                                )
                            } else {
                                it.copy(
                                    installedWeightIds = scanned,
                                    availableModelIds = available,
                                    downloadingModels = if (downloadCancelFlags[model.id] === cancel) {
                                        it.downloadingModels - model.id
                                    } else {
                                        it.downloadingModels
                                    },
                                    freeStorageMb = freeMb
                                )
                            }
                        }
                        if (didSwitchModel) {
                            settingsRepo.setLastSelection(model.category.id, model.id)
                            renderPreview(debounceMs = 0L)
                        }
                        _events.tryEmit(AppEvent.Snackbar(app.getString(R.string.msg_model_downloaded, model.name)))
                    }
                    ModelDownloader.Result.Cancelled -> {
                        autoSelectAfterDownload.remove(model.id)
                        if (downloadCancelFlags[model.id] === cancel) {
                            _state.update { it.copy(downloadingModels = it.downloadingModels - model.id) }
                        }
                        if (cancel.compareAndSet(false, true)) {
                            _events.tryEmit(AppEvent.Snackbar(app.getString(R.string.msg_download_cancelled)))
                        }
                    }
                    is ModelDownloader.Result.Failed -> {
                        autoSelectAfterDownload.remove(model.id)
                        if (downloadCancelFlags[model.id] === cancel) {
                            _state.update { it.copy(downloadingModels = it.downloadingModels - model.id) }
                        }
                        if (!cancel.get()) {
                            _events.tryEmit(AppEvent.Snackbar(result.message))
                        }
                    }
                }
            } finally {
                val isCurrent = downloadCancelFlags[model.id] === cancel
                if (downloadJobs[model.id] === launchedJob) {
                    downloadJobs.remove(model.id)
                }
                if (isCurrent) {
                    downloadCancelFlags.remove(model.id)
                    downloadConnections.remove(model.id)
                    if (cancel.get()) {
                        _state.update { s ->
                            if (model.id in s.downloadingModels) {
                                s.copy(downloadingModels = s.downloadingModels - model.id)
                            } else {
                                s
                            }
                        }
                    }
                }
            }
        }
        launchedJob = job
        downloadJobs[model.id] = job
    }

    fun cancelDownload(modelId: String) {
        autoSelectAfterDownload.remove(modelId)
        val flag = downloadCancelFlags.remove(modelId)
        val connRef = downloadConnections.remove(modelId)
        val job = downloadJobs.remove(modelId)
        val firstCancel = flag?.compareAndSet(false, true) ?: false
        job?.cancel()
        _state.update { s ->
            if (modelId in s.downloadingModels) {
                s.copy(downloadingModels = s.downloadingModels - modelId)
            } else {
                s
            }
        }
        if (connRef != null) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    connRef.getAndSet(null)?.disconnect()
                } catch (_: Throwable) {
                }
            }
        }
        if (firstCancel) {
            _events.tryEmit(AppEvent.Snackbar(getApplication<Application>().getString(R.string.msg_download_cancelled)))
        }
    }

    fun deleteDownloadedModel(model: ModelSpec) {
        if (model.bundled) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            val modelsSnapshot = _state.value.models
            val deleted = withContext(Dispatchers.IO) {
                ModelDownloader.deleteModel(app, model.id)
            }
            if (deleted) {
                val (scanned, available, freeMb) = withContext(Dispatchers.IO) {
                    val w = NativeEngine.scanInstalledModels(modelsDir.absolutePath)
                    Triple(w, scanAvailableModels(modelsSnapshot, w), readFreeStorageMb())
                }
                var fallbackAppliedCategory: String? = null
                var fallbackAppliedModelId: String? = null
                _state.update { s ->
                    if (s.selectedModelId == model.id) {
                        val fallbackSpec = s.models.firstOrNull { it.category == s.selectedCategory && it.bundled }
                            ?: s.models.firstOrNull { it.id == "compact_c3" }
                        val fallbackModel = fallbackSpec?.id ?: "compact_c3"
                        val lock = s.settings.grayscaleLockAuto && (s.beforeDiagnostics?.isGrayscale == true)
                        val fallbackScale = resolveScaleFor(
                            upscaleMode = s.upscaleMode,
                            model = fallbackSpec,
                            preferredScale = s.selectedScale,
                            isNcnnLinked = s.isNcnnLinked
                        )
                        val fallbackParams = NativeEngine.modelPreset(fallbackModel, fallbackScale, lock)
                        fallbackAppliedCategory = s.selectedCategory.id
                        fallbackAppliedModelId = fallbackModel
                        s.copy(
                            installedWeightIds = scanned,
                            availableModelIds = available,
                            selectedModelId = fallbackModel,
                            selectedScale = fallbackScale,
                            params = fallbackParams,
                            activeTools = emptySet(),
                            expandedTool = null,
                            freeStorageMb = freeMb
                        )
                    } else {
                        s.copy(
                            installedWeightIds = scanned,
                            availableModelIds = available,
                            freeStorageMb = freeMb
                        )
                    }
                }
                val appliedCat = fallbackAppliedCategory
                val appliedModel = fallbackAppliedModelId
                if (appliedCat != null && appliedModel != null) {
                    settingsRepo.setLastSelection(appliedCat, appliedModel)
                    renderPreview(debounceMs = 0L)
                }
                _events.tryEmit(AppEvent.Snackbar(app.getString(R.string.msg_model_removed, model.name)))
            } else {
                _events.tryEmit(AppEvent.Snackbar(app.getString(R.string.msg_model_remove_failed, model.name)))
            }
        }
    }

    fun selectUpscaleMode(mode: UpscaleMode) {
        _state.update { s ->
            val currentModel = s.models.firstOrNull { it.id == s.selectedModelId }
            val nextModel = if (mode == UpscaleMode.PURE_DSP && currentModel?.bundled == false) {
                s.models.firstOrNull { it.category == s.selectedCategory && it.bundled }
                    ?: s.models.firstOrNull { it.id == "compact_c3" }
            } else {
                currentModel
            }
            val nextModelId = nextModel?.id ?: s.selectedModelId
            val nextScale = resolveScaleFor(
                upscaleMode = mode,
                model = nextModel,
                preferredScale = s.selectedScale,
                isNcnnLinked = s.isNcnnLinked
            )
            s.copy(
                upscaleMode = mode,
                selectedModelId = nextModelId,
                selectedScale = nextScale,
                params = s.params.copy(upscaleFactor = nextScale),
                expandedTool = if (mode == UpscaleMode.NEURAL_AI) null else s.expandedTool
            )
        }
        viewModelScope.launch { settingsRepo.setLastUpscaleMode(mode.key) }
        renderPreview(debounceMs = 0L)
    }

    fun selectScale(scale: Int) {
        _state.update { s ->
            val nextScale = resolveScaleFor(
                upscaleMode = s.upscaleMode,
                model = s.selectedModel,
                preferredScale = scale,
                isNcnnLinked = s.isNcnnLinked
            )
            s.copy(
                selectedScale = nextScale,
                params = s.params.copy(upscaleFactor = nextScale)
            )
        }
    }

    private fun resolveScaleFor(
        upscaleMode: UpscaleMode,
        model: ModelSpec?,
        preferredScale: Int,
        isNcnnLinked: Boolean
    ): Int {
        val allowed = com.example.dsp.allowedScalesFor(upscaleMode, model, isNcnnLinked)
        val clamped = DesignGuards.clampScaleFactor(preferredScale)
        return if (clamped in allowed) clamped else allowed.first()
    }

    fun toggleToolRow(tool: EditorTool) {
        var needsRender = false
        _state.update { s ->
            val wasActive = tool in s.activeTools
            val wasExpanded = s.expandedTool == tool
            when {
                !wasActive -> {
                    needsRender = true
                    s.copy(
                        activeTools = s.activeTools + tool,
                        expandedTool = tool,
                        params = NativeEngine.toggleTool(s.params, tool, enable = true)
                    )
                }
                wasExpanded -> s.copy(expandedTool = null)
                else -> s.copy(expandedTool = tool)
            }
        }
        if (needsRender) renderPreview(debounceMs = 0L)
    }

    fun setToolEnabled(tool: EditorTool, enabled: Boolean) {
        _state.update { s ->
            val nextActive = if (enabled) s.activeTools + tool else s.activeTools - tool
            val nextExpanded = when {
                enabled -> tool
                s.expandedTool == tool -> null
                else -> s.expandedTool
            }
            s.copy(
                activeTools = nextActive,
                expandedTool = nextExpanded,
                params = NativeEngine.toggleTool(s.params, tool, enable = enabled)
            )
        }
        renderPreview(debounceMs = 0L)
    }

    fun updateParams(transform: (DspParameters) -> DspParameters) {
        _state.update { it.copy(params = transform(it.params)) }
        renderPreview(debounceMs = DesignGuards.SLIDER_PREVIEW_DEBOUNCE_MS)
    }

    fun resetTool(tool: EditorTool) {
        _state.update { s ->
            if (tool !in s.activeTools) return@update s
            s.copy(params = NativeEngine.toggleTool(s.params, tool, enable = true))
        }
        renderPreview(debounceMs = 0L)
    }

    fun resetAllTools() {
        _state.update { s ->
            if (s.activeTools.isEmpty()) return@update s
            var resetParams = s.params
            s.activeTools.forEach { tool ->
                resetParams = NativeEngine.toggleTool(resetParams, tool, enable = false)
            }
            s.copy(
                activeTools = emptySet(),
                expandedTool = null,
                params = resetParams
            )
        }
        renderPreview(debounceMs = 0L)
    }

    fun setMagnifierOpen(open: Boolean) {
        _state.update { it.copy(isMagnifierOpen = open) }
    }

    fun setSplitPosition(pos: Float) {
        val clamped = DesignGuards.clampSplitPosition(pos)
        _state.update { current ->
            if (abs(current.splitPosition - clamped) < 0.001f) current else current.copy(splitPosition = clamped)
        }
    }

    private fun refreshAfterDiagnostics() {
        val afterBmp = _state.value.previewAfter ?: return
        diagnosticsJob?.cancel()
        diagnosticsJob = viewModelScope.launch {
            val diag = withContext(Dispatchers.Default) {
                if (!afterBmp.isRecycled) NativeEngine.analyzeBitmap(afterBmp) else null
            } ?: return@launch
            coroutineContext.ensureActive()
            _state.update { current ->
                if (current.previewAfter === afterBmp) current.copy(afterDiagnostics = diag) else current
            }
        }
    }

    private fun renderPreview(debounceMs: Long) {
        val s = _state.value
        val base = s.previewBefore ?: return
        if (s.upscaleMode == UpscaleMode.NEURAL_AI) {
            NativeEngine.cancelPreview()
            previewJob?.cancel()
            _state.update {
                it.copy(
                    previewAfter = base,
                    afterDiagnostics = it.beforeDiagnostics,
                    previewRenderMs = 0L,
                    isRenderingPreview = false
                )
            }
            return
        }
        val p = s.params.copy(upscaleFactor = 1)
        val modelId = s.selectedModelId
        NativeEngine.cancelPreview()
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            val busyJob = launch {
                delay(110L)
                _state.update { it.copy(isRenderingPreview = true) }
            }
            try {
                val res = withContext(Dispatchers.Default) {
                    NativeEngine.processBitmap(base, p, modelId, 1280)
                }
                busyJob.cancel()
                coroutineContext.ensureActive()
                val afterDiag = if (_state.value.route == AppRoute.DIAGNOSTICS) {
                    withContext(Dispatchers.Default) { NativeEngine.analyzeBitmap(res.bitmap) }
                } else {
                    null
                }
                coroutineContext.ensureActive()
                _state.update {
                    it.copy(
                        previewAfter = res.bitmap,
                        afterDiagnostics = afterDiag,
                        previewRenderMs = res.renderTimeMs,
                        isRenderingPreview = false
                    )
                }
            } catch (_: Throwable) {
                busyJob.cancel()
                _state.update { it.copy(isRenderingPreview = false) }
            }
        }
    }

    fun startUpscaleJob() {
        val s = _state.value
        if (s.inputs.isEmpty()) return
        val app = getApplication<Application>()
        val isBatch = s.inputs.size > 1
        cancelFlag.set(false)
        batchJob?.cancel()
        inspectJob?.cancel()
        _state.update {
            it.copy(
                route = AppRoute.PROGRESS,
                jobCurrentIndex = 1,
                jobTotalCount = s.inputs.size,
                jobTileProgress = 0f,
                jobCurrentPreview = s.inputs.first().thumbnail,
                jobStartedAtMs = SystemClock.elapsedRealtime(),
                results = emptyList(),
                inspectedResultIndex = null,
                inspectedBefore = null,
                inspectedAfter = null,
                isLoadingInspected = false
            )
        }

        batchJob = viewModelScope.launch {
            withContext(Dispatchers.IO) {
                ImageIoHelper.clearResultCache(app)
            }
            val outList = mutableListOf<BatchResultItem>()
            for ((index, item) in s.inputs.withIndex()) {
                if (cancelFlag.get()) break
                _state.update {
                    it.copy(
                        jobCurrentIndex = index + 1,
                        jobTileProgress = 0f,
                        jobCurrentPreview = item.thumbnail
                    )
                }
                val result = processSingleItem(
                    item = item,
                    params = s.params,
                    modelId = s.selectedModelId,
                    model = s.selectedModel,
                    backendOrdinal = s.settings.backendPreference.ordinal,
                    upscaleMode = s.upscaleMode,
                    spillToDisk = isBatch
                )
                outList.add(result)
                _state.update { it.copy(jobTileProgress = 1f) }
            }
            if (cancelFlag.get()) {
                withContext(Dispatchers.IO) {
                    ImageIoHelper.clearResultCache(app)
                }
                _state.update { it.copy(jobCurrentPreview = null, route = AppRoute.EDITOR) }
                _events.tryEmit(AppEvent.Snackbar(app.getString(R.string.msg_upscale_cancelled)))
            } else {
                _state.update {
                    it.copy(
                        results = outList,
                        jobCurrentPreview = null,
                        inspectedResultIndex = if (outList.size == 1) 0 else null,
                        inspectedBefore = null,
                        inspectedAfter = null,
                        isLoadingInspected = false,
                        splitPosition = 0.50f,
                        route = AppRoute.RESULT
                    )
                }
            }
        }
    }

    fun retryFailed() {
        val s = _state.value
        val current = s.results
        val failedIds = current.filter { it.errorReason != null }.map { it.sourceId }.toSet()
        if (failedIds.isEmpty()) return
        val items = s.inputs.filter { it.id in failedIds }
        if (items.isEmpty()) return
        val app = getApplication<Application>()
        val isBatch = current.size > 1

        cancelFlag.set(false)
        inspectJob?.cancel()
        _state.update {
            it.copy(
                route = AppRoute.PROGRESS,
                jobCurrentIndex = 1,
                jobTotalCount = items.size,
                jobTileProgress = 0f,
                jobStartedAtMs = SystemClock.elapsedRealtime(),
                inspectedResultIndex = null,
                inspectedBefore = null,
                inspectedAfter = null,
                isLoadingInspected = false
            )
        }
        batchJob = viewModelScope.launch {
            val updated = current.toMutableList()
            for ((i, item) in items.withIndex()) {
                if (cancelFlag.get()) break
                _state.update {
                    it.copy(
                        jobCurrentIndex = i + 1,
                        jobTileProgress = 0f,
                        jobCurrentPreview = item.thumbnail
                    )
                }
                val res = processSingleItem(
                    item = item,
                    params = s.params,
                    modelId = s.selectedModelId,
                    model = s.selectedModel,
                    backendOrdinal = s.settings.backendPreference.ordinal,
                    upscaleMode = s.upscaleMode,
                    spillToDisk = isBatch
                )
                val pos = updated.indexOfFirst { it.sourceId == item.id }
                if (pos >= 0) updated[pos] = res
            }
            if (cancelFlag.get()) {
                _state.update { it.copy(jobCurrentPreview = null, route = AppRoute.EDITOR) }
                _events.tryEmit(AppEvent.Snackbar(app.getString(R.string.msg_upscale_cancelled)))
            } else {
                _state.update {
                    it.copy(
                        results = updated,
                        jobCurrentPreview = null,
                        inspectedResultIndex = if (updated.size == 1) 0 else null,
                        route = AppRoute.RESULT
                    )
                }
            }
        }
    }

    fun cancelJob() {
        cancelFlag.set(true)
        NativeEngine.cancel()
        batchJob?.cancel()
        inspectJob?.cancel()
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            if (_state.value.results.isEmpty()) {
                ImageIoHelper.clearResultCache(app)
            }
        }
        _state.update {
            it.copy(
                jobCurrentPreview = null,
                inspectedBefore = null,
                inspectedAfter = null,
                isLoadingInspected = false,
                route = AppRoute.EDITOR
            )
        }
    }

    fun inspectResult(index: Int) {
        val item = _state.value.results.getOrNull(index) ?: return
        if (!item.hasOutput) return
        inspectJob?.cancel()
        if (item.afterBitmap != null) {
            _state.update {
                it.copy(
                    inspectedResultIndex = index,
                    inspectedBefore = null,
                    inspectedAfter = null,
                    isLoadingInspected = false,
                    splitPosition = 0.50f
                )
            }
            return
        }
        val afterFile = item.afterFile ?: return
        val beforeFile = item.beforeFile
        val fallbackBeforeThumb = _state.value.inputs.firstOrNull { it.id == item.sourceId }?.thumbnail
        val app = getApplication<Application>()
        _state.update {
            it.copy(
                inspectedResultIndex = index,
                inspectedBefore = null,
                inspectedAfter = null,
                isLoadingInspected = true,
                splitPosition = 0.50f
            )
        }
        inspectJob = viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val afterBmp = ImageIoHelper.decodeResultFile(afterFile, MAX_DISPLAY_BITMAP_DIM)
                val beforeBmp = if (afterBmp != null && beforeFile != null && beforeFile.exists()) {
                    ImageIoHelper.decodeFile(beforeFile, MAX_DISPLAY_BITMAP_DIM) ?: fallbackBeforeThumb
                } else {
                    fallbackBeforeThumb
                }
                beforeBmp to afterBmp
            }
            coroutineContext.ensureActive()
            val (beforeBmp, afterBmp) = loaded
            if (afterBmp == null) {
                _state.update { current ->
                    if (current.inspectedResultIndex == index) {
                        current.copy(
                            inspectedResultIndex = null,
                            inspectedBefore = null,
                            inspectedAfter = null,
                            isLoadingInspected = false
                        )
                    } else {
                        current
                    }
                }
                _events.tryEmit(AppEvent.Snackbar(app.getString(R.string.msg_decode_failed)))
                return@launch
            }
            _state.update { current ->
                if (current.route == AppRoute.RESULT && current.inspectedResultIndex == index) {
                    current.copy(
                        inspectedBefore = beforeBmp,
                        inspectedAfter = afterBmp,
                        isLoadingInspected = false
                    )
                } else {
                    current
                }
            }
        }
    }

    fun saveAllResults(andLeave: Boolean = false) {
        val s = _state.value
        if (s.isSaving) return
        val unsaved = s.results.filter { it.hasOutput && !it.saved }
        if (unsaved.isEmpty()) return
        val app = getApplication<Application>()

        viewModelScope.launch {
            _state.update { it.copy(isSaving = true, showLeaveUnsavedSheet = false) }
            val format = resolveExportFormat(s.settings.saveFormat)
            val removeLocation = s.settings.removeLocation
            val savedIds = withContext(Dispatchers.IO) {
                unsaved.mapNotNull { item ->
                    val inMemory = item.afterBitmap
                    val decoded = if (inMemory == null) {
                        item.afterFile?.let { ImageIoHelper.decodeResultFile(it) }
                    } else {
                        null
                    }
                    val target = inMemory ?: decoded ?: return@mapNotNull null
                    try {
                        val uri = ImageIoHelper.saveToGallery(
                            context = app,
                            bitmap = target,
                            baseName = "${item.title}_x${item.scale}",
                            format = format,
                            quality = 92,
                            gpsExif = item.gpsExif,
                            removeLocation = removeLocation
                        )
                        if (uri != null) item.sourceId else null
                    } finally {
                        if (decoded != null && !decoded.isRecycled) decoded.recycle()
                    }
                }.toSet()
            }
            _state.update { current ->
                current.copy(
                    isSaving = false,
                    results = current.results.map { r ->
                        if (r.sourceId in savedIds) r.copy(saved = true) else r
                    }
                )
            }
            if (andLeave) {
                clearSessionMediaState(AppRoute.HOME)
            }
            val msg = if (savedIds.isNotEmpty()) {
                app.getString(R.string.msg_saved_gallery)
            } else {
                app.getString(R.string.msg_save_failed)
            }
            _events.tryEmit(AppEvent.Snackbar(msg))
        }
    }

    fun shareCurrentResult() {
        val s = _state.value
        val item = s.inspectedResultIndex?.let { s.results.getOrNull(it) }?.takeIf { it.hasOutput }
            ?: s.results.firstOrNull { it.hasOutput }
            ?: return
        val app = getApplication<Application>()
        viewModelScope.launch {
            val format = resolveExportFormat(s.settings.saveFormat)
            val removeLocation = s.settings.removeLocation
            val intent = withContext(Dispatchers.IO) {
                val inMemory = item.afterBitmap
                val decoded = if (inMemory == null) {
                    item.afterFile?.let { ImageIoHelper.decodeResultFile(it) }
                } else {
                    null
                }
                val target = inMemory ?: decoded ?: return@withContext null
                try {
                    ImageIoHelper.createShareIntent(
                        context = app,
                        bitmap = target,
                        baseName = "${item.title}_x${item.scale}",
                        format = format,
                        quality = 92,
                        gpsExif = item.gpsExif,
                        removeLocation = removeLocation
                    )
                } finally {
                    if (decoded != null && !decoded.isRecycled) decoded.recycle()
                }
            }
            if (intent != null) {
                val chooser = Intent.createChooser(intent, app.getString(R.string.result_share_chooser))
                _events.tryEmit(AppEvent.LaunchShare(chooser))
            } else {
                _events.tryEmit(AppEvent.Snackbar(app.getString(R.string.msg_share_failed)))
            }
        }
    }

    fun setBackend(pref: BackendPreference) {
        val s = _state.value.settings
        if (pref == BackendPreference.GPU && s.benchmarkCompleted && s.fasterBackend == "CPU_ONLY") {
            _events.tryEmit(AppEvent.Snackbar(getApplication<Application>().getString(R.string.msg_gpu_unavailable)))
            return
        }
        viewModelScope.launch { settingsRepo.setBackend(pref) }
    }

    fun setSaveFormat(pref: SaveFormatPreference) { viewModelScope.launch { settingsRepo.setSaveFormat(pref) } }
    fun setRemoveLocation(v: Boolean) { viewModelScope.launch { settingsRepo.setRemoveLocation(v) } }
    fun setGrayscaleLockAuto(v: Boolean) { viewModelScope.launch { settingsRepo.setGrayscaleLockAuto(v) } }
    fun setWifiOnly(v: Boolean) { viewModelScope.launch { settingsRepo.setWifiOnly(v) } }
    fun setKeepScreenOn(v: Boolean) { viewModelScope.launch { settingsRepo.setKeepScreenOn(v) } }
    fun setTheme(pref: ThemePreference) { viewModelScope.launch { settingsRepo.setTheme(pref) } }
    fun setUseWallpaperColor(v: Boolean) { viewModelScope.launch { settingsRepo.setUseWallpaperColor(v) } }
    fun setPureBlackAmoled(v: Boolean) { viewModelScope.launch { settingsRepo.setPureBlackAmoled(v) } }

    fun notifyMessage(msg: String) {
        _events.tryEmit(AppEvent.Snackbar(msg))
    }

    private suspend fun processSingleItem(
        item: InputImageItem,
        params: DspParameters,
        modelId: String,
        model: ModelSpec?,
        backendOrdinal: Int,
        upscaleMode: UpscaleMode,
        spillToDisk: Boolean
    ): BatchResultItem = withContext(Dispatchers.Default) {
        val app = getApplication<Application>()
        var src: Bitmap? = null
        var afterLocal: Bitmap? = null
        var uncommittedResultFile: File? = null
        try {
            val loaded = loadFullItemBitmap(item, 0)
                ?: return@withContext BatchResultItem(
                    sourceId = item.id,
                    title = item.title,
                    beforeBitmap = item.thumbnail,
                    afterBitmap = null,
                    errorReason = app.getString(R.string.err_decode_image)
                )
            src = loaded
            val res = NativeEngine.upscaleWithModel(
                source = loaded,
                params = params,
                modelId = modelId,
                modelsDir = modelsDir.absolutePath,
                assetManager = app.assets,
                prePadding = model?.prePadding ?: 18,
                tileAlignment = model?.tileAlignment ?: 1,
                netScaleHint = model?.networkScale ?: 0,
                backendMode = backendOrdinal,
                upscaleMode = upscaleMode,
                maxOutputDimension = 0,
                maxOutputPixels = 0L,
                onProgress = { frac ->
                    val clamped = DesignGuards.clampNormalized(frac)
                    _state.update { current ->
                        if (clamped < 1f && abs(current.jobTileProgress - clamped) < DesignGuards.PROGRESS_EPSILON) {
                            current
                        } else {
                            current.copy(jobTileProgress = clamped)
                        }
                    }
                }
            )
            afterLocal = res.bitmap
            if (spillToDisk) {
                val cachedResultFile = withContext(Dispatchers.IO) {
                    ImageIoHelper.saveResultToCache(app, res.bitmap)
                }
                if (cachedResultFile == null) {
                    return@withContext BatchResultItem(
                        sourceId = item.id,
                        title = item.title,
                        beforeBitmap = item.thumbnail,
                        afterBitmap = null,
                        errorReason = app.getString(R.string.err_processing_failed),
                        gpsExif = item.gpsExif
                    )
                }
                uncommittedResultFile = cachedResultFile
                val thumb = ImageIoHelper.scaleDownIfNeeded(
                    res.bitmap,
                    BATCH_THUMB_MAX_DIM,
                    recycleSource = false
                )
                if (thumb === res.bitmap) {
                    afterLocal = null
                }
                uncommittedResultFile = null
                BatchResultItem(
                    sourceId = item.id,
                    title = item.title,
                    beforeBitmap = null,
                    afterBitmap = null,
                    afterThumbnail = thumb,
                    beforeFile = item.cachedFile,
                    afterFile = cachedResultFile,
                    width = res.outputWidth,
                    height = res.outputHeight,
                    scale = params.upscaleFactor,
                    elapsedMs = res.renderTimeMs,
                    backendType = res.backendType,
                    gpsExif = item.gpsExif
                )
            } else {
                val beforeBmp = ImageIoHelper.scaleDownIfNeeded(
                    loaded,
                    MAX_DISPLAY_BITMAP_DIM,
                    recycleSource = (loaded !== item.thumbnail)
                )
                val displayAfter = createDisplayBitmapIfOversized(res.bitmap)
                src = null
                afterLocal = null
                BatchResultItem(
                    sourceId = item.id,
                    title = item.title,
                    beforeBitmap = beforeBmp,
                    afterBitmap = res.bitmap,
                    displayAfterBitmap = displayAfter,
                    afterThumbnail = null,
                    beforeFile = item.cachedFile,
                    afterFile = null,
                    width = res.outputWidth,
                    height = res.outputHeight,
                    scale = params.upscaleFactor,
                    elapsedMs = res.renderTimeMs,
                    backendType = res.backendType,
                    gpsExif = item.gpsExif
                )
            }
        } catch (_: OutOfMemoryError) {
            BatchResultItem(
                sourceId = item.id,
                title = item.title,
                beforeBitmap = item.thumbnail,
                afterBitmap = null,
                errorReason = app.getString(R.string.err_oom_scale),
                gpsExif = item.gpsExif
            )
        } catch (e: IllegalStateException) {
            val detail = e.message?.takeIf {
                it.isNotBlank() && it != "Processing cancelled or failed"
            }
            val reasonText = if (upscaleMode != UpscaleMode.PURE_DSP && detail != null) {
                app.getString(R.string.msg_neural_failed, model?.name ?: modelId, detail)
            } else {
                app.getString(R.string.err_processing_failed)
            }
            if (!cancelFlag.get() && detail != null && upscaleMode != UpscaleMode.PURE_DSP) {
                _events.tryEmit(AppEvent.Snackbar(reasonText))
            }
            BatchResultItem(
                sourceId = item.id,
                title = item.title,
                beforeBitmap = item.thumbnail,
                afterBitmap = null,
                errorReason = reasonText,
                gpsExif = item.gpsExif
            )
        } catch (_: Throwable) {
            BatchResultItem(
                sourceId = item.id,
                title = item.title,
                beforeBitmap = item.thumbnail,
                afterBitmap = null,
                errorReason = app.getString(R.string.err_processing_failed),
                gpsExif = item.gpsExif
            )
        } finally {
            val leftover = src
            if (leftover != null && leftover !== item.thumbnail && !leftover.isRecycled) {
                leftover.recycle()
            }
            val leftoverAfter = afterLocal
            if (leftoverAfter != null && !leftoverAfter.isRecycled) {
                leftoverAfter.recycle()
            }
            uncommittedResultFile?.delete()
        }
    }

    private suspend fun loadFullItemBitmap(item: InputImageItem, maxDim: Int): Bitmap? =
        withContext(Dispatchers.IO) {
            when {
                item.cachedFile != null && item.cachedFile.exists() -> ImageIoHelper.decodeFile(item.cachedFile, maxDim)
                else -> item.thumbnail
            }
        }

    private fun resolveExportFormat(pref: SaveFormatPreference): ExportFormat =
        when (pref) {
            SaveFormatPreference.JPEG -> ExportFormat.JPEG
            SaveFormatPreference.PNG -> ExportFormat.PNG
        }

    private fun readDeviceMemoryInfo(app: Application): Pair<Long, Boolean> {
        return try {
            val am = app.getSystemService(ActivityManager::class.java) ?: return 0L to false
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            info.totalMem to am.isLowRamDevice
        } catch (_: Throwable) {
            0L to false
        }
    }

    private fun readFreeStorageMb(): Long {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            stat.availableBytes / (1024L * 1024L)
        } catch (_: Throwable) {
            10_000L
        }
    }

    // Android's hardware Canvas rejects bitmaps over ~100 MB; downscale only the preview copy.
    private fun createDisplayBitmapIfOversized(full: Bitmap): Bitmap? {
        val longest = maxOf(full.width, full.height)
        if (longest <= MAX_DISPLAY_BITMAP_DIM && full.allocationByteCount <= MAX_DISPLAY_BITMAP_BYTES) {
            return null
        }
        return try {
            val scaled = ImageIoHelper.scaleDownIfNeeded(full, MAX_DISPLAY_BITMAP_DIM, recycleSource = false)
            if (scaled !== full) scaled else null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    private companion object {
        const val BATCH_THUMB_MAX_DIM = 420
        const val MAX_DISPLAY_BITMAP_DIM = 4096
        const val MAX_DISPLAY_BITMAP_BYTES = 80 * 1024 * 1024
    }
}
