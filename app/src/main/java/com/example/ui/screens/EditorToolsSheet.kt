package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.dsp.DspParameters
import com.example.dsp.EditorTool
import com.example.ui.components.ExpressiveStrengthSlider
import com.example.ui.design.PureScaleDesign
import com.example.ui.design.PureScaleInfoBanner
import com.example.ui.design.PureScaleMotion
import com.example.ui.design.PureScalePrimaryActionButton
import com.example.ui.design.PureScaleRadii
import com.example.ui.design.PureScaleSectionHeader
import com.example.ui.design.PureScaleSegmentedColumn
import com.example.ui.design.PureScaleStatusPill
import com.example.ui.design.PureScaleSymbol
import com.example.ui.design.PureScaleSymbols
import com.example.ui.design.guardTouchTarget
import com.example.ui.theme.MonoFontFamily
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class ToolsFilter {
    ALL,
    CLEANUP,
    TONE,
    ACTIVE
}

private val CleanupTools = listOf(
    EditorTool.DENOISE,
    EditorTool.FIX_JPEG,
    EditorTool.DEHAZE
)

private val ToneTools = listOf(
    EditorTool.COLOR,
    EditorTool.LIGHT,
    EditorTool.DETAIL
)

private val AllOrderedTools = CleanupTools + ToneTools

private fun toolSymbol(tool: EditorTool): String = when (tool) {
    EditorTool.DENOISE -> PureScaleSymbols.GRAIN
    EditorTool.FIX_JPEG -> PureScaleSymbols.GRID_OFF
    EditorTool.DEHAZE -> PureScaleSymbols.MIST
    EditorTool.COLOR -> PureScaleSymbols.PALETTE
    EditorTool.LIGHT -> PureScaleSymbols.LIGHT_MODE
    EditorTool.DETAIL -> PureScaleSymbols.DEBLUR
}

private fun toolDescRes(tool: EditorTool): Int = when (tool) {
    EditorTool.DENOISE -> R.string.tool_desc_denoise
    EditorTool.FIX_JPEG -> R.string.tool_desc_fix_jpeg
    EditorTool.DEHAZE -> R.string.tool_desc_dehaze
    EditorTool.COLOR -> R.string.tool_desc_color
    EditorTool.LIGHT -> R.string.tool_desc_light
    EditorTool.DETAIL -> R.string.tool_desc_detail
}

// Mirrors C++ toggle_tool_params(..., enable = true) defaults so Reset only shows after user edits.
private fun hasCustomToolValues(tool: EditorTool, p: DspParameters): Boolean {
    val eps = 0.008f
    return when (tool) {
        EditorTool.DENOISE -> abs(p.denoiseLuma - 0.35f) > eps || abs(p.denoiseChroma - 0.50f) > eps
        EditorTool.FIX_JPEG -> abs(p.jpegRepair - 0.60f) > eps
        EditorTool.DEHAZE -> abs(p.dehazeStrength - 0.52f) > eps
        EditorTool.COLOR -> abs(p.colorStrength - 0.60f) > eps || abs(p.temperature) > eps || abs(p.tint) > eps
        EditorTool.LIGHT -> abs(p.brighten - 0.50f) > eps || abs(p.shadowLift - 0.28f) > eps
        EditorTool.DETAIL -> abs(p.microTexture - 0.55f) > eps || abs(p.structuralClarity - 0.36f) > eps || abs(p.contourSharpen - 0.42f) > eps
    }
}

@Composable
private fun toolSummary(tool: EditorTool, p: DspParameters): String = when (tool) {
    EditorTool.DENOISE -> stringResource(
        R.string.tool_summary_denoise,
        (p.denoiseLuma * 100).roundToInt(),
        (p.denoiseChroma * 100).roundToInt()
    )
    EditorTool.FIX_JPEG -> stringResource(
        R.string.tool_summary_fix_jpeg,
        (p.jpegRepair * 100).roundToInt()
    )
    EditorTool.DEHAZE -> stringResource(
        R.string.tool_summary_dehaze,
        (p.dehazeStrength * 100).roundToInt()
    )
    EditorTool.COLOR -> stringResource(
        R.string.tool_summary_color,
        (p.colorStrength * 100).roundToInt(),
        ((p.temperature + 1f) * 50f).roundToInt(),
        ((p.tint + 1f) * 50f).roundToInt()
    )
    EditorTool.LIGHT -> stringResource(
        R.string.tool_summary_light,
        (p.brighten * 100).roundToInt(),
        (p.shadowLift * 100).roundToInt()
    )
    EditorTool.DETAIL -> stringResource(
        R.string.tool_summary_detail,
        (p.microTexture * 100).roundToInt(),
        (p.structuralClarity * 100).roundToInt(),
        (p.contourSharpen * 100).roundToInt()
    )
}

@Composable
internal fun EditorImageTuningRow(
    activeTools: Set<EditorTool>,
    onOpenSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = PureScaleDesign.spacing
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scaleState = animateFloatAsState(
        targetValue = if (pressed) 0.985f else 1f,
        animationSpec = PureScaleMotion.FastSpatialFloat,
        label = "tuning_row_scale"
    )
    val activeLabels = AllOrderedTools
        .filter { it in activeTools }
        .map { stringResource(it.labelRes) }
    val subtitle = if (activeLabels.isEmpty()) {
        stringResource(R.string.editor_tools_all_off)
    } else {
        activeLabels.joinToString(" · ")
    }
    val hasActive = activeTools.isNotEmpty()
    val badgeShape = remember { RoundedCornerShape(PureScaleRadii.md) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = spacing.minTouchTarget)
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .clip(PureScaleRadii.Card)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                role = Role.Button,
                onClick = onOpenSheet
            )
            .testTag("editor_tools_picker_trigger")
            .padding(horizontal = spacing.lg, vertical = spacing.md),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(36.dp)
                .clip(badgeShape)
                .background(
                    if (hasActive) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                )
        ) {
            PureScaleSymbol(
                name = PureScaleSymbols.TUNE,
                contentDescription = null,
                tint = if (hasActive) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                filled = hasActive,
                size = 20.dp
            )
        }
        Spacer(Modifier.width(spacing.md))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(R.string.editor_image_tuning_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (hasActive) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(spacing.sm))
        PureScaleSymbol(
            name = PureScaleSymbols.KEYBOARD_ARROW_RIGHT,
            contentDescription = stringResource(R.string.editor_image_tuning_title),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            size = 20.dp,
            autoMirror = true
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ToolsPickerModalSheet(
    params: DspParameters,
    activeTools: Set<EditorTool>,
    expandedTool: EditorTool?,
    onToggleToolRow: (EditorTool) -> Unit,
    onSetToolEnabled: (EditorTool, Boolean) -> Unit,
    onUpdateParams: ((DspParameters) -> DspParameters) -> Unit,
    onResetTool: (EditorTool) -> Unit,
    onResetAllTools: () -> Unit,
    onDismiss: () -> Unit
) {
    val spacing = PureScaleDesign.spacing
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var filter by remember { mutableStateOf(ToolsFilter.ALL) }

    val showCleanup = when (filter) {
        ToolsFilter.ALL, ToolsFilter.CLEANUP -> CleanupTools
        ToolsFilter.TONE -> emptyList()
        ToolsFilter.ACTIVE -> CleanupTools.filter { it in activeTools }
    }
    val showTone = when (filter) {
        ToolsFilter.ALL, ToolsFilter.TONE -> ToneTools
        ToolsFilter.CLEANUP -> emptyList()
        ToolsFilter.ACTIVE -> ToneTools.filter { it in activeTools }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.screenHorizontal)
                .padding(bottom = spacing.xxl),
            verticalArrangement = Arrangement.spacedBy(spacing.md)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm)
                ) {
                    Text(
                        text = stringResource(R.string.editor_tools_sheet_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (activeTools.isNotEmpty()) {
                        PureScaleStatusPill(
                            text = stringResource(R.string.editor_meta_active_count, activeTools.size),
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            monospace = true,
                            fontWeight = FontWeight.Bold,
                            horizontalPadding = 10.dp,
                            verticalPadding = 3.dp
                        )
                    }
                }
                if (activeTools.isNotEmpty()) {
                    TextButton(
                        onClick = onResetAllTools,
                        modifier = Modifier.testTag("tools_reset_all_button")
                    ) {
                        Text(
                            text = stringResource(R.string.editor_tools_reset_all),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs)
            ) {
                ToolsFilter.entries.forEach { option ->
                    key(option) {
                        val isSelected = filter == option
                        val bgState = animateColorAsState(
                            targetValue = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                            animationSpec = PureScaleMotion.FastEffectsColor,
                            label = "tools_filter_bg"
                        )
                        val fg by animateColorAsState(
                            targetValue = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            animationSpec = PureScaleMotion.FastEffectsColor,
                            label = "tools_filter_fg"
                        )
                        val labelRes = when (option) {
                            ToolsFilter.ALL -> R.string.editor_tools_filter_all
                            ToolsFilter.CLEANUP -> R.string.editor_tools_filter_cleanup
                            ToolsFilter.TONE -> R.string.editor_tools_filter_tone
                            ToolsFilter.ACTIVE -> R.string.editor_tools_filter_active
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = spacing.minTouchTarget)
                                .clip(PureScaleRadii.Pill)
                                .drawBehind { drawRect(bgState.value) }
                                .semantics { this.selected = isSelected }
                                .clickable(role = Role.Tab) { filter = option }
                                .testTag("tools_filter_${option.name.lowercase()}")
                        ) {
                            Text(
                                text = stringResource(labelRes),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                color = fg,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .animateContentSize(PureScaleMotion.noBouncySpatial())
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(spacing.lg)
            ) {
                if (showCleanup.isEmpty() && showTone.isEmpty()) {
                    PureScaleInfoBanner(
                        text = stringResource(R.string.editor_tools_empty_active),
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    )
                }
                if (showCleanup.isNotEmpty()) {
                    ToolGroupSection(
                        title = stringResource(R.string.editor_group_cleanup),
                        tools = showCleanup,
                        params = params,
                        activeTools = activeTools,
                        expandedTool = expandedTool,
                        onToggleToolRow = onToggleToolRow,
                        onSetToolEnabled = onSetToolEnabled,
                        onUpdateParams = onUpdateParams,
                        onResetTool = onResetTool
                    )
                }
                if (showTone.isNotEmpty()) {
                    ToolGroupSection(
                        title = stringResource(R.string.editor_group_tone),
                        tools = showTone,
                        params = params,
                        activeTools = activeTools,
                        expandedTool = expandedTool,
                        onToggleToolRow = onToggleToolRow,
                        onSetToolEnabled = onSetToolEnabled,
                        onUpdateParams = onUpdateParams,
                        onResetTool = onResetTool
                    )
                }
            }

            PureScalePrimaryActionButton(
                label = stringResource(R.string.editor_tools_done),
                onClick = onDismiss,
                height = 54.dp,
                testTag = "tools_sheet_done_button"
            )
        }
    }
}

@Composable
private fun ToolGroupSection(
    title: String,
    tools: List<EditorTool>,
    params: DspParameters,
    activeTools: Set<EditorTool>,
    expandedTool: EditorTool?,
    onToggleToolRow: (EditorTool) -> Unit,
    onSetToolEnabled: (EditorTool, Boolean) -> Unit,
    onUpdateParams: ((DspParameters) -> DspParameters) -> Unit,
    onResetTool: (EditorTool) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(PureScaleDesign.spacing.xs)) {
        PureScaleSectionHeader(title = title)
        PureScaleSegmentedColumn {
            tools.forEachIndexed { idx, tool ->
                key(tool) {
                    val active = tool in activeTools
                    val expanded = active && expandedTool == tool
                    ToolAccordionRow(
                        tool = tool,
                        params = params,
                        active = active,
                        expanded = expanded,
                        shape = PureScaleRadii.segmentedItemShape(
                            index = idx,
                            count = tools.size,
                            outer = PureScaleRadii.lg
                        ),
                        onHeaderClick = { onToggleToolRow(tool) },
                        onCheckedChange = { enabled -> onSetToolEnabled(tool, enabled) },
                        onUpdateParams = onUpdateParams,
                        onResetTool = { onResetTool(tool) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolAccordionRow(
    tool: EditorTool,
    params: DspParameters,
    active: Boolean,
    expanded: Boolean,
    shape: Shape,
    onHeaderClick: () -> Unit,
    onCheckedChange: (Boolean) -> Unit,
    onUpdateParams: ((DspParameters) -> DspParameters) -> Unit,
    onResetTool: () -> Unit
) {
    val spacing = PureScaleDesign.spacing
    val label = stringResource(tool.labelRes)
    val badgeShape = remember { RoundedCornerShape(PureScaleRadii.md) }
    val bgColorState = animateColorAsState(
        targetValue = if (active) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        animationSpec = PureScaleMotion.FastEffectsColor,
        label = "tool_card_bg"
    )
    val chevronRotationState = animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = PureScaleMotion.FastSpatialFloat,
        label = "tool_chevron_rot"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .drawBehind { drawRect(bgColorState.value) }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = spacing.minTouchTarget)
                .clickable(onClick = onHeaderClick)
                .testTag("tool_row_${tool.name.lowercase()}")
                .padding(horizontal = spacing.lg, vertical = spacing.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(badgeShape)
                    .background(
                        if (active) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        }
                    )
            ) {
                PureScaleSymbol(
                    name = toolSymbol(tool),
                    contentDescription = null,
                    tint = if (active) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    filled = active,
                    size = 18.dp
                )
            }
            Spacer(Modifier.width(spacing.md))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (active) toolSummary(tool, params) else stringResource(toolDescRes(tool)),
                    fontFamily = if (active) MonoFontFamily else null,
                    style = if (active) {
                        MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
                    } else {
                        MaterialTheme.typography.bodySmall
                    },
                    color = if (active) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (active) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .guardTouchTarget()
                        .clickable(
                            role = Role.Button,
                            onClickLabel = stringResource(
                                if (expanded) R.string.editor_collapse_tool else R.string.editor_expand_tool,
                                label
                            ),
                            onClick = onHeaderClick
                        )
                ) {
                    PureScaleSymbol(
                        name = PureScaleSymbols.EXPAND_MORE,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        size = 20.dp,
                        modifier = Modifier.graphicsLayer { rotationZ = chevronRotationState.value }
                    )
                }
            }
            Spacer(Modifier.width(spacing.xs))
            Switch(
                checked = active,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.testTag("tool_switch_${tool.name.lowercase()}")
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(PureScaleMotion.noBouncySpatial()) + fadeIn(),
            exit = shrinkVertically(PureScaleMotion.noBouncySpatial()) + fadeOut()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = spacing.lg, end = spacing.lg, bottom = spacing.md),
                verticalArrangement = Arrangement.spacedBy(spacing.xs)
            ) {
                EditorToolSliders(
                    tool = tool,
                    params = params,
                    onUpdateParams = onUpdateParams
                )
                if (hasCustomToolValues(tool, params)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = onResetTool,
                            modifier = Modifier.testTag("tool_reset_${tool.name.lowercase()}")
                        ) {
                            Text(
                                text = stringResource(R.string.editor_tools_reset_one, label),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun EditorToolSliders(
    tool: EditorTool,
    params: DspParameters,
    onUpdateParams: ((DspParameters) -> DspParameters) -> Unit
) {
    when (tool) {
        EditorTool.COLOR -> {
            ExpressiveStrengthSlider(
                label = stringResource(R.string.slider_color_strength),
                value = params.colorStrength,
                valueText = "${(params.colorStrength * 100).roundToInt()}%",
                testTag = "slider_color_strength",
                onValueChange = { v -> onUpdateParams { it.copy(colorStrength = v) } }
            )
            ExpressiveStrengthSlider(
                label = stringResource(R.string.slider_temperature),
                value = (params.temperature + 1f) * 0.5f,
                valueText = "${(((params.temperature + 1f) * 50f).roundToInt())}%",
                testTag = "slider_temperature",
                onValueChange = { v -> onUpdateParams { it.copy(temperature = v * 2f - 1f) } }
            )
            ExpressiveStrengthSlider(
                label = stringResource(R.string.slider_tint),
                value = (params.tint + 1f) * 0.5f,
                valueText = "${(((params.tint + 1f) * 50f).roundToInt())}%",
                testTag = "slider_tint",
                onValueChange = { v -> onUpdateParams { it.copy(tint = v * 2f - 1f) } }
            )
        }
        EditorTool.DENOISE -> {
            ExpressiveStrengthSlider(
                label = stringResource(R.string.slider_denoise_luma),
                value = params.denoiseLuma,
                valueText = "${(params.denoiseLuma * 100).roundToInt()}%",
                testTag = "slider_denoise_luma",
                onValueChange = { v -> onUpdateParams { it.copy(denoiseLuma = v) } }
            )
            ExpressiveStrengthSlider(
                label = stringResource(R.string.slider_denoise_chroma),
                value = params.denoiseChroma,
                valueText = "${(params.denoiseChroma * 100).roundToInt()}%",
                testTag = "slider_denoise_chroma",
                onValueChange = { v -> onUpdateParams { it.copy(denoiseChroma = v) } }
            )
        }
        EditorTool.FIX_JPEG -> {
            ExpressiveStrengthSlider(
                label = stringResource(R.string.slider_jpeg_repair),
                value = params.jpegRepair,
                valueText = "${(params.jpegRepair * 100).roundToInt()}%",
                testTag = "slider_jpeg_repair",
                onValueChange = { v -> onUpdateParams { it.copy(jpegRepair = v) } }
            )
        }
        EditorTool.LIGHT -> {
            ExpressiveStrengthSlider(
                label = stringResource(R.string.slider_brighten),
                value = params.brighten,
                valueText = "${(params.brighten * 100).roundToInt()}%",
                testTag = "slider_brighten",
                onValueChange = { v -> onUpdateParams { it.copy(brighten = v) } }
            )
            ExpressiveStrengthSlider(
                label = stringResource(R.string.slider_shadow_lift),
                value = params.shadowLift,
                valueText = "${(params.shadowLift * 100).roundToInt()}%",
                testTag = "slider_shadow_lift",
                onValueChange = { v -> onUpdateParams { it.copy(shadowLift = v) } }
            )
        }
        EditorTool.DEHAZE -> {
            ExpressiveStrengthSlider(
                label = stringResource(R.string.slider_dehaze),
                value = params.dehazeStrength,
                valueText = "${(params.dehazeStrength * 100).roundToInt()}%",
                testTag = "slider_dehaze",
                onValueChange = { v -> onUpdateParams { it.copy(dehazeStrength = v) } }
            )
        }
        EditorTool.DETAIL -> {
            ExpressiveStrengthSlider(
                label = stringResource(R.string.slider_micro_texture),
                value = params.microTexture,
                valueText = "${(params.microTexture * 100).roundToInt()}%",
                testTag = "slider_micro_texture",
                onValueChange = { v -> onUpdateParams { it.copy(microTexture = v) } }
            )
            ExpressiveStrengthSlider(
                label = stringResource(R.string.slider_clarity),
                value = params.structuralClarity,
                valueText = "${(params.structuralClarity * 100).roundToInt()}%",
                testTag = "slider_clarity",
                onValueChange = { v -> onUpdateParams { it.copy(structuralClarity = v) } }
            )
            ExpressiveStrengthSlider(
                label = stringResource(R.string.slider_contour_sharpen),
                value = params.contourSharpen,
                valueText = "${(params.contourSharpen * 100).roundToInt()}%",
                testTag = "slider_sharpen",
                onValueChange = { v -> onUpdateParams { it.copy(contourSharpen = v) } }
            )
        }
    }
}
