package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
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
import com.example.dsp.ModelCategory
import com.example.dsp.ModelSpec
import com.example.ui.components.ExpressiveChoiceGroup
import com.example.ui.design.PureScaleDesign
import com.example.ui.design.PureScaleInfoBanner
import com.example.ui.design.PureScaleMotion
import com.example.ui.design.PureScaleRadii
import com.example.ui.design.PureScaleSectionHeader
import com.example.ui.design.PureScaleSegmentedColumn
import com.example.ui.design.PureScaleStatusPill
import com.example.ui.design.PureScaleSymbol
import com.example.ui.design.PureScaleSymbols
import com.example.ui.design.guardTouchTarget
import com.example.ui.theme.MonoFontFamily
import kotlin.math.roundToInt

@Composable
internal fun ActiveModelSelectorCard(
    model: ModelSpec?,
    hasWeights: Boolean,
    weightsStoredOnly: Boolean,
    downloadProgress: Float?,
    onCancelDownload: () -> Unit,
    onOpenSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = PureScaleDesign.spacing
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scaleState = animateFloatAsState(
        targetValue = if (pressed) 0.985f else 1f,
        animationSpec = PureScaleMotion.FastSpatialFloat,
        label = "active_model_scale"
    )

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
                enabled = model != null,
                onClick = onOpenSheet
            )
            .testTag("model_picker_trigger")
            .padding(horizontal = spacing.lg, vertical = spacing.md),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (model == null) {
            Text(
                text = stringResource(R.string.editor_ncnn_unlinked_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            return@Row
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs)
            ) {
                Text(
                    text = model.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (model.networkScale > 0) {
                    PureScaleStatusPill(
                        text = stringResource(R.string.editor_scale_option, model.networkScale),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        monospace = true,
                        fontWeight = FontWeight.Bold,
                        horizontalPadding = 7.dp,
                        verticalPadding = 2.dp
                    )
                }
            }
            val subText = if (weightsStoredOnly) {
                stringResource(R.string.model_sub_stored, model.description)
            } else {
                model.description
            }
            Text(
                text = subText,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.width(spacing.sm))

        if (downloadProgress != null) {
            val cancelInteraction = remember { MutableInteractionSource() }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .guardTouchTarget()
                    .clickable(
                        interactionSource = cancelInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = onCancelDownload
                    )
            ) {
                Surface(
                    shape = PureScaleRadii.Pill,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier
                        .clip(PureScaleRadii.Pill)
                        .indication(cancelInteraction, ripple())
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        CircularProgressIndicator(
                            progress = { downloadProgress },
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.model_download_pct, (downloadProgress * 100f).roundToInt()),
                            fontFamily = MonoFontFamily,
                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        } else {
            val statusLabel = when {
                model.bundled || hasWeights -> when (model.speedBadge.lowercase()) {
                    "slow" -> stringResource(R.string.speed_badge_slow)
                    "medium" -> stringResource(R.string.speed_badge_medium)
                    else -> stringResource(R.string.speed_badge_fast)
                }
                weightsStoredOnly -> stringResource(R.string.editor_model_status_stored)
                else -> stringResource(R.string.model_size_mb, model.sizeMb.toInt())
            }
            val (pillBg, pillFg) = when {
                model.bundled || hasWeights -> when (model.speedBadge.lowercase()) {
                    "slow" -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
                    "medium" -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
                    else -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                }
                else -> MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.primary
            }
            PureScaleStatusPill(
                text = statusLabel,
                containerColor = pillBg,
                contentColor = pillFg,
                fontWeight = FontWeight.Bold,
                horizontalPadding = 10.dp,
                verticalPadding = 4.dp
            )
        }

        Spacer(Modifier.width(spacing.xs))
        PureScaleSymbol(
            name = PureScaleSymbols.KEYBOARD_ARROW_RIGHT,
            contentDescription = stringResource(R.string.editor_model_change),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            size = 20.dp,
            autoMirror = true
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelPickerModalSheet(
    models: List<ModelSpec>,
    selectedCategory: ModelCategory,
    selectedModelId: String,
    availableModelIds: Set<String>,
    downloadingModels: Map<String, Float>,
    isNcnnLinked: Boolean,
    wifiOnlyDownloads: Boolean,
    onCategorySelected: (ModelCategory) -> Unit,
    onModelSelected: (ModelSpec) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val spacing = PureScaleDesign.spacing
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var scaleFilter by remember { mutableIntStateOf(0) } // 0 = All, 2/3/4 = scale
    val scaleOptions = remember { listOf(0, 2, 3, 4) }

    val categoryModels = remember(models, selectedCategory, scaleFilter) {
        val byCat = models.filter { it.category == selectedCategory }
        if (scaleFilter == 0) byCat else byCat.filter { it.networkScale == scaleFilter }
    }

    val groupedByScale = remember(categoryModels) {
        val twoX = categoryModels.filter { it.networkScale == 2 }
        val threeX = categoryModels.filter { it.networkScale == 3 }
        val fourX = categoryModels.filter { it.networkScale == 4 }
        val other = categoryModels.filter { it.networkScale !in listOf(2, 3, 4) }
        buildList {
            if (twoX.isNotEmpty()) add(2 to twoX)
            if (threeX.isNotEmpty()) add(3 to threeX)
            if (fourX.isNotEmpty()) add(4 to fourX)
            if (other.isNotEmpty()) add(0 to other)
        }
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
                Text(
                    text = stringResource(R.string.editor_model_sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                PureScaleStatusPill(
                    text = stringResource(R.string.editor_meta_models_count, categoryModels.size),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    monospace = true,
                    horizontalPadding = 10.dp,
                    verticalPadding = 4.dp
                )
            }

            ExpressiveChoiceGroup(
                options = ModelCategory.entries,
                selected = selectedCategory,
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
                testTagOf = { "sheet_category_${it.id}" },
                onSelect = onCategorySelected
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.sm)
            ) {
                scaleOptions.forEach { option ->
                    key(option) {
                        val isSelected = scaleFilter == option
                        val bgState = animateColorAsState(
                            targetValue = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                            animationSpec = PureScaleMotion.FastEffectsColor,
                            label = "scale_filter_bg"
                        )
                        val fg by animateColorAsState(
                            targetValue = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            animationSpec = PureScaleMotion.FastEffectsColor,
                            label = "scale_filter_fg"
                        )
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = spacing.minTouchTarget)
                                .clip(PureScaleRadii.Pill)
                                .drawBehind { drawRect(bgState.value) }
                                .semantics { this.selected = isSelected }
                                .clickable(role = Role.Tab) { scaleFilter = option }
                                .testTag("sheet_scale_filter_${option}x")
                        ) {
                            Text(
                                text = if (option == 0) {
                                    stringResource(R.string.editor_model_filter_all)
                                } else {
                                    stringResource(R.string.editor_scale_option, option)
                                },
                                fontFamily = if (option > 0) MonoFontFamily else null,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontFeatureSettings = if (option > 0) "tnum" else null
                                ),
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                color = fg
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
                if (groupedByScale.isEmpty()) {
                    PureScaleInfoBanner(
                        text = stringResource(R.string.editor_model_empty_scale, scaleFilter),
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    )
                } else {
                    groupedByScale.forEach { (scaleGroup, groupModels) ->
                        Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                            PureScaleSectionHeader(
                                title = if (scaleGroup > 0) {
                                    stringResource(R.string.editor_model_group_scale, scaleGroup)
                                } else {
                                    stringResource(R.string.editor_model_group_general)
                                },
                                meta = stringResource(R.string.models_count_meta, groupModels.size),
                                metaMonospace = true
                            )
                            PureScaleSegmentedColumn {
                                groupModels.forEachIndexed { index, model ->
                                    key(model.id) {
                                        val available = model.id in availableModelIds
                                        val dlProgress = downloadingModels[model.id]
                                        ModelRadioRow(
                                            model = model,
                                            selected = model.id == selectedModelId,
                                            hasWeights = available && isNcnnLinked,
                                            weightsStoredOnly = available && !isNcnnLinked,
                                            downloadProgress = dlProgress,
                                            unselectedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                            showScaleBadge = scaleGroup <= 0,
                                            shape = PureScaleRadii.segmentedItemShape(
                                                index = index,
                                                count = groupModels.size,
                                                outer = PureScaleRadii.lg
                                            ),
                                            onCancelDownload = { onCancelDownload(model.id) },
                                            onClick = {
                                                onModelSelected(model)
                                                if (model.bundled || available) {
                                                    onDismiss()
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (wifiOnlyDownloads) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(PureScaleRadii.Banner)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = spacing.lg, vertical = spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm)
                ) {
                    PureScaleSymbol(
                        name = PureScaleSymbols.INFO,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        size = 16.dp
                    )
                    Text(
                        text = stringResource(R.string.editor_wifi_only_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
internal fun ModelRadioRow(
    model: ModelSpec,
    selected: Boolean,
    hasWeights: Boolean,
    weightsStoredOnly: Boolean,
    downloadProgress: Float?,
    shape: Shape,
    onCancelDownload: () -> Unit,
    onClick: () -> Unit,
    showScaleBadge: Boolean = true,
    unselectedContainerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow
) {
    val bgState = animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer else unselectedContainerColor,
        animationSpec = PureScaleMotion.FastEffectsColor,
        label = "model_row_bg"
    )
    val ringWidthState = animateDpAsState(
        targetValue = if (selected) 7.dp else 2.dp,
        animationSpec = PureScaleMotion.NoBouncyDp,
        label = "model_radio_ring"
    )
    val ringColorState = animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = PureScaleMotion.FastEffectsColor,
        label = "model_radio_color"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = PureScaleDesign.spacing.minTouchTarget)
            .clip(shape)
            .drawBehind { drawRect(bgState.value) }
            .clickable(onClick = onClick)
            .testTag("model_row_${model.id}")
            .padding(horizontal = PureScaleDesign.spacing.lg, vertical = PureScaleDesign.spacing.md),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(
            modifier = Modifier
                .size(24.dp)
                .drawBehind {
                    val strokeW = ringWidthState.value.toPx()
                    drawCircle(
                        color = ringColorState.value,
                        radius = (size.minDimension - strokeW) * 0.5f,
                        style = Stroke(width = strokeW)
                    )
                }
        )
        Spacer(Modifier.width(PureScaleDesign.spacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(PureScaleDesign.spacing.xs)
            ) {
                Text(
                    text = model.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (showScaleBadge && model.networkScale > 0) {
                    val (scaleBg, scaleFg) = if (selected) {
                        MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    PureScaleStatusPill(
                        text = stringResource(R.string.editor_scale_option, model.networkScale),
                        containerColor = scaleBg,
                        contentColor = scaleFg,
                        monospace = true,
                        fontWeight = FontWeight.Bold,
                        horizontalPadding = 6.dp,
                        verticalPadding = 2.dp
                    )
                }
            }
            val subText = if (weightsStoredOnly) {
                stringResource(R.string.model_sub_stored, model.description)
            } else {
                model.description
            }
            Text(
                text = subText,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
        Spacer(Modifier.width(PureScaleDesign.spacing.sm))
        if (downloadProgress != null) {
            val cancelInteraction = remember { MutableInteractionSource() }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .guardTouchTarget()
                    .clickable(
                        interactionSource = cancelInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = onCancelDownload
                    )
            ) {
                Surface(
                    shape = PureScaleRadii.Pill,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier
                        .clip(PureScaleRadii.Pill)
                        .indication(cancelInteraction, ripple())
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        CircularProgressIndicator(
                            progress = { downloadProgress },
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.model_download_pct, (downloadProgress * 100f).roundToInt()),
                            fontFamily = MonoFontFamily,
                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.width(4.dp))
                        PureScaleSymbol(
                            name = PureScaleSymbols.CLOSE,
                            contentDescription = stringResource(R.string.action_cancel),
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            size = 14.dp
                        )
                    }
                }
            }
        } else if (model.bundled || hasWeights || weightsStoredOnly) {
            val speedLabel = when (model.speedBadge.lowercase()) {
                "slow" -> stringResource(R.string.speed_badge_slow)
                "medium" -> stringResource(R.string.speed_badge_medium)
                else -> stringResource(R.string.speed_badge_fast)
            }
            val (pillBg, pillFg) = when (model.speedBadge.lowercase()) {
                "slow" -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
                "medium" -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
                else -> if (selected) {
                    MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                }
            }
            PureScaleStatusPill(
                text = speedLabel,
                containerColor = pillBg,
                contentColor = pillFg,
                fontWeight = FontWeight.Bold,
                verticalPadding = 4.dp
            )
        } else {
            Surface(
                shape = PureScaleRadii.Pill,
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    PureScaleSymbol(
                        name = PureScaleSymbols.DOWNLOAD,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        size = 14.dp
                    )
                    Spacer(Modifier.width(PureScaleDesign.spacing.xs))
                    Text(
                        text = stringResource(R.string.model_size_mb, model.sizeMb.toInt()),
                        fontFamily = MonoFontFamily,
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
