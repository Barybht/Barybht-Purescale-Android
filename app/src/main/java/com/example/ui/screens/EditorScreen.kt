package com.example.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.SaveFormatPreference
import com.example.dsp.DspParameters
import com.example.dsp.EditorTool
import com.example.dsp.ModelCategory
import com.example.dsp.ModelSpec
import com.example.dsp.NativeEngine
import com.example.dsp.UpscaleMode
import com.example.ui.PureScaleAppState
import com.example.ui.components.ExpressiveChoiceGroup
import com.example.ui.design.DesignGuards
import com.example.ui.design.PureScaleDesign
import com.example.ui.design.PureScaleInfoBanner
import com.example.ui.design.PureScaleMotion
import com.example.ui.design.PureScalePrimaryActionButton
import com.example.ui.design.PureScaleRadii
import com.example.ui.design.PureScaleSectionHeader
import com.example.ui.design.PureScaleStatusPill
import com.example.ui.design.PureScaleSymbol
import com.example.ui.design.PureScaleSymbols
import com.example.ui.theme.MonoFontFamily
import kotlin.math.roundToLong

@Immutable
private data class ComputedOutputMeta(
    val summary: String?
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    state: PureScaleAppState,
    onBack: () -> Unit,
    onAddImages: () -> Unit,
    onRemoveImage: (String) -> Unit,
    onClearAll: () -> Unit,
    onFocusImage: (Int) -> Unit,
    onCategorySelected: (ModelCategory) -> Unit,
    onModelSelected: (ModelSpec) -> Unit,
    onUpscaleModeSelected: (UpscaleMode) -> Unit,
    onScaleSelected: (Int) -> Unit,
    onToggleToolRow: (EditorTool) -> Unit,
    onSetToolEnabled: (EditorTool, Boolean) -> Unit,
    onUpdateParams: ((DspParameters) -> DspParameters) -> Unit,
    onResetTool: (EditorTool) -> Unit,
    onResetAllTools: () -> Unit,
    onSetMagnifier: (Boolean) -> Unit,
    onSplitChange: (Float) -> Unit,
    onOpenDiagnostics: () -> Unit,
    onStartUpscale: () -> Unit,
    onDismissDownloadSheet: () -> Unit,
    onConfirmDownloadPack: (ModelSpec) -> Unit,
    onCancelDownload: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = PureScaleDesign.spacing
    val isBatch = state.inputs.size > 1
    val focused = state.inputs.getOrNull(state.focusedInputIndex) ?: state.inputs.firstOrNull()
    var showModelPicker by remember { mutableStateOf(false) }
    var showToolsPicker by remember { mutableStateOf(false) }

    val outSize = remember(
        isBatch,
        focused?.id,
        focused?.width,
        focused?.height,
        state.selectedScale
    ) {
        if (!isBatch && focused != null && focused.width > 0 && focused.height > 0) {
            NativeEngine.computeOutputDimensions(
                focused.width,
                focused.height,
                state.selectedScale
            )
        } else {
            null
        }
    }

    val estimatedBytes = remember(
        isBatch,
        outSize,
        state.inputs,
        state.selectedScale,
        state.selectedCategory,
        state.settings.saveFormat
    ) {
        if (!isBatch && outSize != null) {
            estimateOutputBytes(
                outSize.width,
                outSize.height,
                state.selectedCategory,
                state.settings.saveFormat
            )
        } else if (isBatch && state.inputs.isNotEmpty()) {
            state.inputs.fold(0L) { acc, item ->
                if (item.width > 0 && item.height > 0) {
                    val dims = NativeEngine.computeOutputDimensions(
                        item.width,
                        item.height,
                        state.selectedScale
                    )
                    acc + estimateOutputBytes(
                        dims.width,
                        dims.height,
                        state.selectedCategory,
                        state.settings.saveFormat
                    )
                } else {
                    acc
                }
            }
        } else {
            0L
        }
    }

    val sizeText = if (estimatedBytes > 0L) formatEstimatedSize(estimatedBytes) else null
    val outputMeta = when {
        outSize != null && sizeText != null -> ComputedOutputMeta(
            summary = stringResource(
                R.string.editor_output_exact_size,
                outSize.width,
                outSize.height,
                outSize.megapixels,
                sizeText
            )
        )
        outSize != null -> ComputedOutputMeta(
            summary = stringResource(R.string.editor_output_exact, outSize.width, outSize.height, outSize.megapixels)
        )
        isBatch && sizeText != null -> ComputedOutputMeta(
            summary = stringResource(
                R.string.editor_batch_scale_size_summary,
                state.inputs.size,
                state.selectedScale,
                sizeText
            )
        )
        isBatch -> ComputedOutputMeta(
            summary = stringResource(
                R.string.editor_batch_scale_summary,
                state.inputs.size,
                state.selectedScale
            )
        )
        else -> ComputedOutputMeta(summary = null)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val isExpandedTablet = maxWidth >= 840.dp
        val previewHeight = (maxHeight * 0.44f).coerceIn(280.dp, 400.dp)

        if (isExpandedTablet) {
            Row(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .weight(0.48f)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                ) {
                    EditorPreviewStage(
                        state = state,
                        focused = focused,
                        onBack = onBack,
                        onOpenDiagnostics = onOpenDiagnostics,
                        onSetMagnifier = onSetMagnifier,
                        onSplitChange = onSplitChange,
                        modifier = Modifier.weight(1f)
                    )
                    if (isBatch) {
                        val canAddMore = state.inputs.size < DesignGuards.MAX_BATCH_INPUTS
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .padding(horizontal = spacing.lg, vertical = spacing.md),
                            verticalArrangement = Arrangement.spacedBy(spacing.sm)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.editor_images_count,
                                        state.inputs.size,
                                        DesignGuards.MAX_BATCH_INPUTS
                                    ),
                                    fontFamily = MonoFontFamily,
                                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                                    TextButton(
                                        onClick = onClearAll,
                                        colors = ButtonDefaults.textButtonColors(
                                            contentColor = MaterialTheme.colorScheme.error
                                        ),
                                        modifier = Modifier.testTag("editor_clear_all")
                                    ) {
                                        Text(
                                            text = stringResource(R.string.action_clear_all),
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                    }
                                    if (canAddMore) {
                                        TextButton(
                                            onClick = onAddImages,
                                            modifier = Modifier.testTag("editor_add_images")
                                        ) {
                                            PureScaleSymbol(
                                                name = PureScaleSymbols.ADD_PHOTO,
                                                contentDescription = null,
                                                size = 18.dp
                                            )
                                            Spacer(Modifier.width(spacing.xs))
                                            Text(
                                                text = stringResource(R.string.action_add),
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                            BatchFilmstripStrip(
                                inputs = state.inputs,
                                focusedIndex = state.focusedInputIndex,
                                onFocusImage = onFocusImage,
                                onRemoveImage = onRemoveImage,
                                onAddImages = onAddImages
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(0.52f)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.background),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    EditorPipelineSheet(
                        state = state,
                        isBatch = isBatch,
                        outputMeta = outputMeta,
                        onCategorySelected = onCategorySelected,
                        onOpenModelPicker = { showModelPicker = true },
                        onOpenToolsPicker = { showToolsPicker = true },
                        onCancelDownload = onCancelDownload,
                        onUpscaleModeSelected = onUpscaleModeSelected,
                        onScaleSelected = onScaleSelected,
                        onStartUpscale = onStartUpscale,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                if (isBatch && !state.isMagnifierOpen) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        BatchQueueHeader(
                            state = state,
                            focused = focused,
                            onBack = onBack,
                            onClearAll = onClearAll,
                            onAddImages = onAddImages,
                            onFocusImage = onFocusImage,
                            onRemoveImage = onRemoveImage,
                            onOpenDiagnostics = onOpenDiagnostics,
                            onOpenCompare = { onSetMagnifier(true) },
                            modifier = Modifier.widthIn(max = spacing.maxContentWidth)
                        )
                    }
                } else {
                    EditorPreviewStage(
                        state = state,
                        focused = focused,
                        onBack = onBack,
                        onOpenDiagnostics = onOpenDiagnostics,
                        onSetMagnifier = onSetMagnifier,
                        onSplitChange = onSplitChange,
                        modifier = Modifier.height(previewHeight)
                    )
                }

                EditorPipelineSheet(
                    state = state,
                    isBatch = isBatch,
                    outputMeta = outputMeta,
                    onCategorySelected = onCategorySelected,
                    onOpenModelPicker = { showModelPicker = true },
                    onOpenToolsPicker = { showToolsPicker = true },
                    onCancelDownload = onCancelDownload,
                    onUpscaleModeSelected = onUpscaleModeSelected,
                    onScaleSelected = onScaleSelected,
                    onStartUpscale = onStartUpscale,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(PureScaleRadii.SheetTop)
                        .background(MaterialTheme.colorScheme.background)
                )
            }
        }

        if (showModelPicker) {
            ModelPickerModalSheet(
                models = state.models,
                selectedCategory = state.selectedCategory,
                selectedModelId = state.selectedModelId,
                availableModelIds = state.availableModelIds,
                downloadingModels = state.downloadingModels,
                isNcnnLinked = state.isNcnnLinked,
                wifiOnlyDownloads = state.settings.wifiOnlyDownloads,
                onCategorySelected = onCategorySelected,
                onModelSelected = { model ->
                    onModelSelected(model)
                    if (!model.bundled && model.id !in state.availableModelIds) {
                        showModelPicker = false
                    }
                },
                onCancelDownload = onCancelDownload,
                onDismiss = { showModelPicker = false }
            )
        }

        if (showToolsPicker && state.upscaleMode != UpscaleMode.NEURAL_AI) {
            ToolsPickerModalSheet(
                params = state.params,
                activeTools = state.activeTools,
                expandedTool = state.expandedTool,
                onToggleToolRow = onToggleToolRow,
                onSetToolEnabled = onSetToolEnabled,
                onUpdateParams = onUpdateParams,
                onResetTool = onResetTool,
                onResetAllTools = onResetAllTools,
                onDismiss = { showToolsPicker = false }
            )
        }

        val pending = state.pendingDownloadModel
        if (pending != null) {
            ModalBottomSheet(
                onDismissRequest = onDismissDownloadSheet,
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.xl, vertical = spacing.sm),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                    ) {
                        Text(
                            text = pending.name,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold
                        )
                        if (pending.networkScale > 0) {
                            PureScaleStatusPill(
                                text = stringResource(R.string.editor_scale_option, pending.networkScale),
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                monospace = true,
                                fontWeight = FontWeight.Bold,
                                horizontalPadding = 8.dp,
                                verticalPadding = 3.dp
                            )
                        }
                    }
                    Spacer(Modifier.height(spacing.xs))
                    Text(
                        text = pending.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(spacing.xs))
                    val licenseLine = stringResource(
                        if (pending.nonCommercial) R.string.editor_model_license_nc else R.string.editor_model_license,
                        pending.license,
                        pending.author
                    )
                    Text(
                        text = licenseLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(spacing.xl))
                    Button(
                        onClick = { onConfirmDownloadPack(pending) },
                        shape = PureScaleRadii.Pill,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                            .testTag("sheet_download_confirm_button")
                    ) {
                        PureScaleSymbol(
                            name = PureScaleSymbols.DOWNLOAD,
                            contentDescription = null,
                            size = 20.dp
                        )
                        Spacer(Modifier.width(spacing.sm))
                        Text(
                            text = stringResource(R.string.editor_download_confirm, pending.sizeMb.toInt()),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (state.settings.wifiOnlyDownloads) {
                        Spacer(Modifier.height(spacing.sm))
                        Text(
                            text = stringResource(R.string.editor_wifi_only_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun EditorPipelineSheet(
    state: PureScaleAppState,
    isBatch: Boolean,
    outputMeta: ComputedOutputMeta,
    onCategorySelected: (ModelCategory) -> Unit,
    onOpenModelPicker: () -> Unit,
    onOpenToolsPicker: () -> Unit,
    onCancelDownload: (String) -> Unit,
    onUpscaleModeSelected: (UpscaleMode) -> Unit,
    onScaleSelected: (Int) -> Unit,
    onStartUpscale: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = PureScaleDesign.spacing
    val hasStorage = DesignGuards.hasMinimumStorage(state.freeStorageMb)
    val allowedScales = state.allowedScales
    val isPureDsp = state.upscaleMode == UpscaleMode.PURE_DSP

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .widthIn(max = spacing.maxContentWidth)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = spacing.screenHorizontal,
                    end = spacing.screenHorizontal,
                    top = spacing.sectionGap,
                    bottom = spacing.md
                ),
            verticalArrangement = Arrangement.spacedBy(spacing.sectionGap)
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
                modifier = Modifier.animateContentSize(animationSpec = PureScaleMotion.noBouncySpatial())
            ) {
                PureScaleSectionHeader(
                    title = stringResource(R.string.editor_section_output_scale),
                    meta = outputMeta.summary,
                    metaMonospace = true,
                    metaColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (allowedScales.size == 1) {
                    val fixedScale = allowedScales.first()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(PureScaleRadii.Banner)
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .padding(horizontal = spacing.lg, vertical = spacing.md)
                            .testTag("scale_fixed_${fixedScale}x"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.sm)
                    ) {
                        PureScaleSymbol(
                            name = PureScaleSymbols.INFO,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            size = 18.dp
                        )
                        Text(
                            text = stringResource(R.string.editor_scale_fixed_note, fixedScale),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    ExpressiveChoiceGroup(
                        options = allowedScales,
                        selected = state.selectedScale,
                        labelOf = { stringResource(R.string.editor_scale_option, it) },
                        testTagOf = { "scale_${it}x" },
                        onSelect = onScaleSelected
                    )
                }
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(spacing.sm)
            ) {
                PureScaleSectionHeader(title = stringResource(R.string.editor_section_engine))
                ExpressiveChoiceGroup(
                    options = UpscaleMode.entries,
                    selected = state.upscaleMode,
                    labelOf = { stringResource(it.labelRes) },
                    iconOf = { mode, isSel ->
                        val tint = if (isSel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer
                        val symbol = when (mode) {
                            UpscaleMode.PURE_DSP -> PureScaleSymbols.TUNE
                            UpscaleMode.NEURAL_AI -> PureScaleSymbols.MEMORY
                            UpscaleMode.HYBRID -> PureScaleSymbols.LAYERS
                        }
                        PureScaleSymbol(name = symbol, contentDescription = null, tint = tint, size = 16.dp)
                    },
                    testTagOf = { "upscale_mode_${it.key}" },
                    onSelect = onUpscaleModeSelected
                )
                Text(
                    text = stringResource(state.upscaleMode.subtitleRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = spacing.xs)
                )
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
                modifier = Modifier.animateContentSize(animationSpec = PureScaleMotion.noBouncySpatial())
            ) {
                val categoryModels = remember(state.models, state.selectedCategory) { state.modelsForCategory }
                PureScaleSectionHeader(
                    title = stringResource(
                        if (isPureDsp) R.string.editor_section_content_profile else R.string.editor_section_content_model
                    ),
                    meta = if (isPureDsp) {
                        stringResource(R.string.editor_meta_lanczos)
                    } else {
                        stringResource(R.string.editor_meta_models_count, categoryModels.size)
                    },
                    metaMonospace = !isPureDsp
                )
                ExpressiveChoiceGroup(
                    options = ModelCategory.entries,
                    selected = state.selectedCategory,
                    labelOf = { stringResource(it.labelRes) },
                    iconOf = { cat, isSel ->
                        val tint = if (isSel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer
                        val symbol = when (cat) {
                            ModelCategory.PHOTO -> PureScaleSymbols.PHOTO
                            ModelCategory.ANIME -> PureScaleSymbols.DRAW
                            ModelCategory.MANGA -> PureScaleSymbols.AUTO_STORIES
                        }
                        PureScaleSymbol(name = symbol, contentDescription = null, tint = tint, size = 18.dp)
                    },
                    testTagOf = { "category_${it.id}" },
                    onSelect = onCategorySelected
                )

                if (isPureDsp) {
                    val profileNote = when (state.selectedCategory) {
                        ModelCategory.PHOTO -> stringResource(R.string.editor_dsp_note_photo)
                        ModelCategory.ANIME -> stringResource(R.string.editor_dsp_note_anime)
                        ModelCategory.MANGA -> stringResource(R.string.editor_dsp_note_manga)
                    }
                    PureScaleInfoBanner(text = profileNote)
                } else {
                    val activeModel = state.selectedModel
                    val activeAvailable = activeModel != null && activeModel.id in state.availableModelIds
                    ActiveModelSelectorCard(
                        model = activeModel,
                        hasWeights = activeAvailable && state.isNcnnLinked,
                        weightsStoredOnly = activeAvailable && !state.isNcnnLinked,
                        downloadProgress = activeModel?.let { state.downloadingModels[it.id] },
                        onCancelDownload = {
                            if (activeModel != null) onCancelDownload(activeModel.id)
                        },
                        onOpenSheet = onOpenModelPicker
                    )
                    if (!state.isNcnnLinked) {
                        PureScaleInfoBanner(text = stringResource(R.string.editor_ncnn_unlinked_note))
                    }
                }
            }

            if (state.upscaleMode != UpscaleMode.NEURAL_AI) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    modifier = Modifier.animateContentSize(animationSpec = PureScaleMotion.noBouncySpatial())
                ) {
                    val adjustmentsMeta = if (state.activeTools.isNotEmpty()) {
                        stringResource(R.string.editor_meta_active_count, state.activeTools.size)
                    } else {
                        stringResource(R.string.editor_meta_optional)
                    }
                    PureScaleSectionHeader(
                        title = stringResource(R.string.editor_section_adjustments),
                        meta = adjustmentsMeta
                    )
                    EditorImageTuningRow(
                        activeTools = state.activeTools,
                        onOpenSheet = onOpenToolsPicker
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .widthIn(max = spacing.maxContentWidth)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .padding(horizontal = spacing.screenHorizontal, vertical = spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.sm)
        ) {
            if (!hasStorage) {
                PureScaleInfoBanner(
                    text = stringResource(
                        R.string.editor_low_storage_banner,
                        state.freeStorageMb,
                        DesignGuards.MIN_FREE_STORAGE_MB
                    ),
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                )
            }

            val ctaLabel = when {
                !hasStorage -> stringResource(R.string.editor_cta_low_storage)
                isBatch -> stringResource(R.string.editor_cta_upscale_batch, state.inputs.size)
                else -> stringResource(R.string.editor_cta_upscale)
            }
            val ctaSubtitle = if (!hasStorage) {
                stringResource(R.string.editor_cta_low_storage_sub, DesignGuards.MIN_FREE_STORAGE_MB)
            } else {
                null
            }

            PureScalePrimaryActionButton(
                label = ctaLabel,
                subtitle = ctaSubtitle,
                enabled = hasStorage && state.inputs.isNotEmpty(),
                onClick = onStartUpscale,
                height = 58.dp,
                testTag = "editor_upscale_button"
            )
        }
    }
}

private fun estimateOutputBytes(
    width: Int,
    height: Int,
    category: ModelCategory,
    format: SaveFormatPreference
): Long {
    val bytesPerPx = when (format) {
        SaveFormatPreference.JPEG -> when (category) {
            ModelCategory.PHOTO -> 0.34f
            ModelCategory.ANIME -> 0.24f
            ModelCategory.MANGA -> 0.18f
        }
        SaveFormatPreference.PNG -> when (category) {
            ModelCategory.PHOTO -> 1.65f
            ModelCategory.ANIME -> 0.78f
            ModelCategory.MANGA -> 0.42f
        }
    }
    val raw = (width.toLong() * height.toLong() * bytesPerPx.toDouble()).roundToLong()
    return raw.coerceAtLeast(12L * 1024L)
}

@Composable
private fun formatEstimatedSize(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return when {
        mb < 1.0 -> stringResource(R.string.editor_est_size_kb, (bytes / 1024.0).roundToLong().coerceAtLeast(1L))
        mb < 100.0 -> stringResource(R.string.editor_est_size_mb, mb)
        else -> stringResource(R.string.editor_est_size_mb_int, mb.roundToLong())
    }
}
