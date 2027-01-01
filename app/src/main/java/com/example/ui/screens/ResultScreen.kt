package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.PureScaleAppState
import com.example.ui.components.CompareViewer
import com.example.ui.design.PureScaleCircleIconButton
import com.example.ui.design.PureScaleDesign
import com.example.ui.design.PureScaleMotion
import com.example.ui.design.PureScalePrimaryActionButton
import com.example.ui.design.PureScaleRadii
import com.example.ui.design.PureScaleScreenContainer
import com.example.ui.design.PureScaleStatusPill
import com.example.ui.design.PureScaleSymbol
import com.example.ui.design.PureScaleSymbols
import com.example.ui.design.PureScaleTopBar
import com.example.ui.theme.MonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResultScreen(
    state: PureScaleAppState,
    onBack: () -> Unit,
    onInspectResult: (Int) -> Unit,
    onSplitChange: (Float) -> Unit,
    onShare: () -> Unit,
    onSaveAll: () -> Unit,
    onNewImage: () -> Unit,
    onRetryFailed: () -> Unit,
    onDismissLeaveSheet: () -> Unit,
    onSaveAndLeave: () -> Unit,
    onDiscardAndLeave: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = PureScaleDesign.spacing
    val inspectedIdx = state.inspectedResultIndex
    val singleItem = if (inspectedIdx != null) state.results.getOrNull(inspectedIdx) else null

    var chromeVisible by remember { mutableStateOf(true) }
    var currentZoom by remember { mutableFloatStateOf(1f) }
    var resetZoomTrigger by remember { mutableIntStateOf(0) }

    LaunchedEffect(inspectedIdx) {
        currentZoom = 1f
        chromeVisible = true
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        if (singleItem != null && singleItem.hasOutput && inspectedIdx != null) {
            val detailBefore = state.inspectedBefore ?: singleItem.beforeBitmap
            val detailAfter = state.inspectedAfter ?: singleItem.displayAfterBitmap ?: singleItem.afterBitmap
            val validIndices = remember(state.results) {
                state.results.mapIndexedNotNull { idx, item -> if (item.hasOutput) idx else null }
            }
            val posInValid = validIndices.indexOf(inspectedIdx)
            val prevIdx = if (posInValid > 0) validIndices[posInValid - 1] else null
            val nextIdx = if (posInValid in 0 until validIndices.lastIndex) validIndices[posInValid + 1] else null

            if (detailAfter != null) {
                CompareViewer(
                    beforeBitmap = detailBefore,
                    afterBitmap = detailAfter,
                    splitPosition = state.splitPosition,
                    onSplitChange = onSplitChange,
                    cropFill = false,
                    badgesBottomPaddingDp = 100,
                    maxZoom = 6f,
                    showOverlayBadges = chromeVisible,
                    resetZoomTrigger = resetZoomTrigger,
                    canvasBackgroundColor = MaterialTheme.colorScheme.background,
                    onZoomChange = { currentZoom = it },
                    onImageTap = { chromeVisible = !chromeVisible },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = spacing.lg)
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { chromeVisible = !chromeVisible },
                    contentAlignment = Alignment.Center
                ) {
                    if (state.isLoadingInspected) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            // Soft edge scrims keep floating controls and stats pills legible across bright highlights.
            val scrimBase = MaterialTheme.colorScheme.background
            val topScrimBrush = remember(scrimBase) {
                Brush.verticalGradient(colors = listOf(scrimBase.copy(alpha = 0.72f), Color.Transparent))
            }
            val bottomScrimBrush = remember(scrimBase) {
                Brush.verticalGradient(colors = listOf(Color.Transparent, scrimBase.copy(alpha = 0.88f)))
            }
            AnimatedVisibility(
                visible = chromeVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(104.dp)
                        .background(topScrimBrush)
                )
            }
            AnimatedVisibility(
                visible = chromeVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(108.dp)
                        .background(bottomScrimBrush)
                )
            }

            val borderColor = MaterialTheme.colorScheme.outlineVariant
            val floatingBorder = remember(borderColor) {
                BorderStroke(
                    width = 1.dp,
                    color = borderColor.copy(alpha = 0.65f)
                )
            }

            AnimatedVisibility(
                visible = chromeVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.lg, vertical = spacing.md),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(spacing.sm)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PureScaleCircleIconButton(
                            symbol = PureScaleSymbols.ARROW_BACK,
                            autoMirror = true,
                            contentDescription = stringResource(R.string.action_back),
                            onClick = onBack,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = floatingBorder,
                            shadowElevation = 0.dp,
                            testTag = "result_back_button"
                        )
                        if (singleItem.width > 0 && singleItem.height > 0) {
                            Spacer(Modifier.width(spacing.sm))
                            val backendLabel = stringResource(singleItem.backendType.labelRes)
                            val durationText = formatResultDuration(singleItem.elapsedMs)
                            PureScaleStatusPill(
                                text = stringResource(
                                    R.string.result_stats_pill,
                                    singleItem.width,
                                    singleItem.height,
                                    singleItem.scale,
                                    backendLabel,
                                    durationText
                                ),
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                border = floatingBorder,
                                monospace = true,
                                shadowElevation = 0.dp,
                                verticalPadding = spacing.sm,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                    }

                    val showBatchNav = validIndices.size > 1 && posInValid >= 0
                    val showZoomReset = currentZoom >= 1.1f
                    if (showBatchNav || showZoomReset) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (showBatchNav) {
                                Surface(
                                    shape = PureScaleRadii.Pill,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = floatingBorder,
                                    shadowElevation = 0.dp
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        IconButton(
                                            onClick = { if (prevIdx != null) onInspectResult(prevIdx) },
                                            enabled = prevIdx != null,
                                            modifier = Modifier.testTag("result_prev_button")
                                        ) {
                                            PureScaleSymbol(
                                                name = PureScaleSymbols.KEYBOARD_ARROW_LEFT,
                                                contentDescription = stringResource(R.string.result_prev_cd),
                                                size = 22.dp,
                                                autoMirror = true
                                            )
                                        }
                                        Text(
                                            text = stringResource(R.string.result_counter, posInValid + 1, validIndices.size),
                                            fontFamily = MonoFontFamily,
                                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.padding(horizontal = spacing.xs)
                                        )
                                        IconButton(
                                            onClick = { if (nextIdx != null) onInspectResult(nextIdx) },
                                            enabled = nextIdx != null,
                                            modifier = Modifier.testTag("result_next_button")
                                        ) {
                                            PureScaleSymbol(
                                                name = PureScaleSymbols.KEYBOARD_ARROW_RIGHT,
                                                contentDescription = stringResource(R.string.result_next_cd),
                                                size = 22.dp,
                                                autoMirror = true
                                            )
                                        }
                                    }
                                }
                            }
                            if (showZoomReset) {
                                val resetCd = stringResource(R.string.result_zoom_reset_cd)
                                Surface(
                                    shape = PureScaleRadii.Pill,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    border = floatingBorder,
                                    shadowElevation = 0.dp,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clip(PureScaleRadii.Pill)
                                        .clickable(role = Role.Button, onClickLabel = resetCd) {
                                            resetZoomTrigger++
                                        }
                                        .testTag("result_zoom_reset_button")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(
                                            horizontal = spacing.md,
                                            vertical = spacing.sm
                                        ),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                                    ) {
                                        PureScaleSymbol(
                                            name = PureScaleSymbols.FIT_SCREEN,
                                            contentDescription = resetCd,
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            size = 16.dp
                                        )
                                        Text(
                                            text = stringResource(R.string.result_zoom_pill, currentZoom),
                                            fontFamily = MonoFontFamily,
                                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (detailAfter != null) {
                val allSaved = singleItem.saved
                AnimatedVisibility(
                    visible = chromeVisible,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    Surface(
                        shape = PureScaleRadii.Pill,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = floatingBorder,
                        shadowElevation = 0.dp,
                        modifier = Modifier
                            .widthIn(max = spacing.maxContentWidth)
                            .padding(horizontal = spacing.lg, vertical = spacing.md)
                            .fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(spacing.sm),
                            horizontalArrangement = Arrangement.spacedBy(spacing.sm)
                        ) {
                            Button(
                                onClick = onShare,
                                shape = PureScaleRadii.Pill,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                ),
                                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp),
                                modifier = Modifier
                                    .weight(0.45f)
                                    .height(54.dp)
                                    .testTag("result_share_button")
                            ) {
                                PureScaleSymbol(name = PureScaleSymbols.SHARE, contentDescription = null, size = 18.dp)
                                Spacer(Modifier.width(spacing.sm))
                                Text(
                                    text = stringResource(R.string.action_share),
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Button(
                                onClick = if (allSaved) onNewImage else onSaveAll,
                                shape = PureScaleRadii.Pill,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp),
                                modifier = Modifier
                                    .weight(0.55f)
                                    .height(54.dp)
                                    .testTag(if (allSaved) "result_new_image_button" else "result_save_button")
                            ) {
                                PureScaleSymbol(
                                    name = if (allSaved) PureScaleSymbols.ADD_PHOTO else PureScaleSymbols.SAVE,
                                    contentDescription = null,
                                    filled = !allSaved,
                                    size = 18.dp
                                )
                                Spacer(Modifier.width(spacing.sm))
                                Text(
                                    text = stringResource(if (allSaved) R.string.action_new_image else R.string.action_save),
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        } else {
            PureScaleScreenContainer {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = spacing.screenHorizontal, vertical = spacing.screenVertical)
                ) {
                    val title = when {
                        state.results.size == 1 && state.failedCount == 1 ->
                            stringResource(R.string.result_failed_cd)
                        state.failedCount > 0 ->
                            stringResource(R.string.result_done_failed, state.succeededCount, state.failedCount)
                        else ->
                            stringResource(R.string.result_done, state.succeededCount)
                    }
                    PureScaleTopBar(title = title, onBack = onBack)

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(spacing.md)
                    ) {
                        Spacer(Modifier.height(spacing.xs))
                        val cols = 2
                        val resultRows = remember(state.results) { state.results.chunked(cols) }
                        resultRows.forEachIndexed { rowIdx, rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(spacing.md)
                            ) {
                                rowItems.forEachIndexed { colIdx, item ->
                                    val globalIdx = rowIdx * cols + colIdx
                                    key(item.sourceId) {
                                        val gridSource = item.afterThumbnail ?: item.displayAfterBitmap ?: item.afterBitmap
                                        val bmp = remember(gridSource) {
                                            gridSource?.takeIf { !it.isRecycled }?.asImageBitmap()
                                        }
                                        val canInspect = item.hasOutput && bmp != null
                                        val tileInteraction = remember { MutableInteractionSource() }
                                        val tilePressed by tileInteraction.collectIsPressedAsState()
                                        val tileScaleState = animateFloatAsState(
                                            targetValue = if (tilePressed && canInspect) 0.96f else 1f,
                                            animationSpec = PureScaleMotion.FastSpatialFloat,
                                            label = "result_tile_scale"
                                        )
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .aspectRatio(1f)
                                                .graphicsLayer {
                                                    val s = tileScaleState.value
                                                    scaleX = s
                                                    scaleY = s
                                                }
                                                .clip(PureScaleRadii.Card)
                                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                                .clickable(
                                                    interactionSource = tileInteraction,
                                                    indication = ripple(),
                                                    enabled = canInspect,
                                                    role = Role.Button
                                                ) {
                                                    onInspectResult(globalIdx)
                                                }
                                        ) {
                                            if (bmp != null) {
                                                Image(
                                                    bitmap = bmp,
                                                    contentDescription = item.title,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                                if (item.saved) {
                                                    Surface(
                                                        shape = CircleShape,
                                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                        modifier = Modifier
                                                            .align(Alignment.TopEnd)
                                                            .padding(spacing.sm)
                                                    ) {
                                                        PureScaleSymbol(
                                                            name = PureScaleSymbols.CHECK_CIRCLE,
                                                            contentDescription = stringResource(R.string.result_saved_cd),
                                                            tint = MaterialTheme.colorScheme.primary,
                                                            filled = true,
                                                            size = 18.dp,
                                                            modifier = Modifier.padding(4.dp)
                                                        )
                                                    }
                                                }
                                            } else {
                                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                    PureScaleSymbol(
                                                        name = PureScaleSymbols.ERROR,
                                                        contentDescription = stringResource(R.string.result_failed_cd),
                                                        tint = MaterialTheme.colorScheme.error,
                                                        filled = true,
                                                        size = 32.dp
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                repeat(cols - rowItems.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }

                        val firstFailure = remember(state.results) {
                            state.results.firstOrNull { it.errorReason != null }
                        }
                        if (firstFailure != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(PureScaleRadii.Card)
                                    .background(MaterialTheme.colorScheme.errorContainer)
                                    .padding(horizontal = spacing.lg, vertical = spacing.md),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = firstFailure.errorReason ?: stringResource(R.string.result_image_failed),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(spacing.sm))
                                Button(
                                    onClick = onRetryFailed,
                                    shape = PureScaleRadii.Pill,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                    ),
                                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp)
                                ) {
                                    Text(stringResource(R.string.action_retry), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        Spacer(Modifier.height(spacing.md))
                    }

                    val anyUnsaved = state.hasUnsavedResults
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = spacing.sm),
                        horizontalArrangement = Arrangement.spacedBy(spacing.md)
                    ) {
                        if (state.failedCount == 0) {
                            Button(
                                onClick = onShare,
                                shape = PureScaleRadii.Pill,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                ),
                                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp),
                                modifier = Modifier
                                    .weight(0.45f)
                                    .height(56.dp)
                            ) {
                                PureScaleSymbol(name = PureScaleSymbols.SHARE, contentDescription = null, size = 18.dp)
                                Spacer(Modifier.width(spacing.sm))
                                Text(
                                    text = stringResource(R.string.action_share),
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Button(
                            onClick = if (anyUnsaved) onSaveAll else onNewImage,
                            shape = PureScaleRadii.Pill,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp),
                            modifier = Modifier
                                .weight(if (state.failedCount == 0) 0.55f else 1f)
                                .height(56.dp)
                        ) {
                            PureScaleSymbol(
                                name = if (anyUnsaved) PureScaleSymbols.SAVE else PureScaleSymbols.ADD_PHOTO,
                                contentDescription = null,
                                filled = anyUnsaved,
                                size = 18.dp
                            )
                            Spacer(Modifier.width(spacing.sm))
                            Text(
                                text = when {
                                    !anyUnsaved -> stringResource(R.string.action_new_image)
                                    state.failedCount > 0 -> stringResource(R.string.result_save_count, state.succeededCount)
                                    else -> stringResource(R.string.action_save_all)
                                },
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        if (state.showLeaveUnsavedSheet) {
            ModalBottomSheet(
                onDismissRequest = onDismissLeaveSheet,
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.xl, vertical = spacing.md),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(spacing.md)
                ) {
                    val count = remember(state.results) {
                        state.results.count { it.hasOutput && !it.saved }
                    }
                    Text(
                        text = if (count == 1) {
                            stringResource(R.string.result_save_single_prompt)
                        } else {
                            stringResource(R.string.result_save_multi_prompt, count)
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    PureScalePrimaryActionButton(
                        label = stringResource(R.string.action_save),
                        onClick = onSaveAndLeave,
                        height = 56.dp
                    )
                    PureScalePrimaryActionButton(
                        label = stringResource(R.string.action_discard),
                        onClick = onDiscardAndLeave,
                        height = 56.dp,
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Spacer(Modifier.height(spacing.sectionGap))
                }
            }
        }
    }
}

@Composable
private fun formatResultDuration(elapsedMs: Long): String {
    val safeMs = elapsedMs.coerceAtLeast(0L)
    return when {
        safeMs < 1_000L -> stringResource(R.string.result_time_ms, safeMs.toInt())
        safeMs < 60_000L -> stringResource(R.string.result_time_sec, safeMs / 1000f)
        else -> {
            val totalSeconds = safeMs / 1_000L
            stringResource(R.string.result_time_min, (totalSeconds / 60L).toInt(), (totalSeconds % 60L).toInt())
        }
    }
}
