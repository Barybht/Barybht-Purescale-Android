package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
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
import com.example.dsp.UpscaleMode
import com.example.ui.InputImageItem
import com.example.ui.PureScaleAppState
import com.example.ui.components.CompareViewer
import com.example.ui.design.DesignGuards
import com.example.ui.design.PureScaleCircleIconButton
import com.example.ui.design.PureScaleDesign
import com.example.ui.design.PureScaleMotion
import com.example.ui.design.PureScaleRadii
import com.example.ui.design.PureScaleStatusPill
import com.example.ui.design.PureScaleSymbol
import com.example.ui.design.PureScaleSymbols
import com.example.ui.design.PureScaleTopBar
import com.example.ui.design.guardTouchTarget
import com.example.ui.theme.MonoFontFamily

@Composable
internal fun EditorPreviewStage(
    state: PureScaleAppState,
    focused: InputImageItem?,
    onBack: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onSetMagnifier: (Boolean) -> Unit,
    onSplitChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = PureScaleDesign.spacing
    val previewImageBitmap = remember(state.previewAfter) {
        state.previewAfter?.takeIf { !it.isRecycled }?.asImageBitmap()
    }
    val overlayContainer = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds()
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
    ) {
        if (state.isMagnifierOpen) {
            CompareViewer(
                beforeBitmap = state.previewBefore,
                afterBitmap = state.previewAfter,
                splitPosition = state.splitPosition,
                onSplitChange = onSplitChange,
                cropFill = false,
                initialZoom = 1f,
                badgesBottomPaddingDp = 14,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    if (previewImageBitmap != null) {
                        val previewAlphaState = animateFloatAsState(
                            targetValue = if (state.isRenderingPreview) 0.78f else 1f,
                            animationSpec = PureScaleMotion.FastEffectsFloat,
                            label = "preview_render_alpha"
                        )
                        Image(
                            bitmap = previewImageBitmap,
                            contentDescription = focused?.title ?: stringResource(R.string.editor_preview_cd),
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = previewAlphaState.value }
                                .padding(start = spacing.lg, end = spacing.lg, top = spacing.md, bottom = 6.dp)
                        )
                    }
                    val scrimBase = MaterialTheme.colorScheme.background
                    val topScrim = remember(scrimBase) {
                        Brush.verticalGradient(listOf(scrimBase.copy(alpha = 0.56f), Color.Transparent))
                    }
                    val bottomScrim = remember(scrimBase) {
                        Brush.verticalGradient(listOf(Color.Transparent, scrimBase.copy(alpha = 0.42f)))
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(84.dp)
                            .background(topScrim)
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(48.dp)
                            .background(bottomScrim)
                    )
                }

                val showStatus = state.previewRenderMs > 0L ||
                    state.isRenderingPreview ||
                    state.upscaleMode == UpscaleMode.NEURAL_AI
                Box(
                    contentAlignment = Alignment.TopCenter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .padding(bottom = 10.dp)
                ) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showStatus,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        val runtimeTag = when (state.upscaleMode) {
                            UpscaleMode.PURE_DSP -> stringResource(R.string.editor_preview_tag_dsp)
                            UpscaleMode.NEURAL_AI -> stringResource(R.string.editor_preview_neural_note)
                            UpscaleMode.HYBRID -> stringResource(R.string.editor_preview_tag_hybrid)
                        }
                        val statusText = when {
                            state.isRenderingPreview -> stringResource(R.string.editor_preview_rendering)
                            state.upscaleMode == UpscaleMode.NEURAL_AI -> runtimeTag
                            else -> stringResource(R.string.editor_preview_status_timed, state.previewRenderMs, runtimeTag)
                        }
                        AnimatedContent(
                            targetState = statusText,
                            transitionSpec = {
                                fadeIn(PureScaleMotion.FastEffectsFloat) togetherWith fadeOut(PureScaleMotion.FastEffectsFloat)
                            },
                            label = "preview_status_text"
                        ) { text ->
                            PureScaleStatusPill(
                                text = text,
                                containerColor = overlayContainer,
                                monospace = true
                            )
                        }
                    }
                }
            }
        }

        PureScaleCircleIconButton(
            symbol = PureScaleSymbols.ARROW_BACK,
            autoMirror = true,
            contentDescription = stringResource(R.string.action_back),
            onClick = onBack,
            containerColor = overlayContainer,
            shadowElevation = 0.dp,
            testTag = "editor_back_button",
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = spacing.lg, top = spacing.md)
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = spacing.lg, top = spacing.md)
        ) {
            PureScaleCircleIconButton(
                symbol = PureScaleSymbols.MONITORING,
                contentDescription = stringResource(R.string.editor_diagnostics),
                onClick = onOpenDiagnostics,
                containerColor = overlayContainer,
                shadowElevation = 0.dp,
                testTag = "editor_diagnostics_button"
            )
            PureScaleCircleIconButton(
                symbol = if (state.isMagnifierOpen) PureScaleSymbols.CLOSE else PureScaleSymbols.COMPARE,
                contentDescription = stringResource(
                    if (state.isMagnifierOpen) R.string.editor_compare_close else R.string.editor_compare_open
                ),
                onClick = { onSetMagnifier(!state.isMagnifierOpen) },
                containerColor = overlayContainer,
                shadowElevation = 0.dp,
                testTag = "editor_magnifier_button"
            )
        }
    }
}

@Composable
internal fun BatchFilmstripStrip(
    inputs: List<InputImageItem>,
    focusedIndex: Int,
    onFocusImage: (Int) -> Unit,
    onRemoveImage: (String) -> Unit,
    onAddImages: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val spacing = PureScaleDesign.spacing
    val innerThumbShape = remember { RoundedCornerShape(PureScaleRadii.sm) }
    val slotCount = DesignGuards.MAX_BATCH_INPUTS
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (idx in 0 until slotCount) {
            if (idx < inputs.size) {
                val item = inputs[idx]
                key(item.id) {
                val isFocused = idx == focusedIndex
                val thumbBitmap = remember(item.thumbnail) {
                    item.thumbnail?.takeIf { !it.isRecycled }?.asImageBitmap()
                }
                val cradleColorState = animateColorAsState(
                    targetValue = if (isFocused) MaterialTheme.colorScheme.primary else Color.Transparent,
                    animationSpec = PureScaleMotion.FastEffectsColor,
                    label = "thumb_cradle"
                )
                val interactionSource = remember { MutableInteractionSource() }
                val pressed by interactionSource.collectIsPressedAsState()
                val scaleState = animateFloatAsState(
                    targetValue = if (pressed) 0.96f else 1f,
                    animationSpec = PureScaleMotion.FastSpatialFloat,
                    label = "thumb_scale"
                )

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .widthIn(max = 108.dp)
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .graphicsLayer {
                                val s = scaleState.value
                                scaleX = s
                                scaleY = s
                            }
                            .clip(PureScaleRadii.Banner)
                            .drawBehind { drawRect(cradleColorState.value) }
                            .padding(3.dp)
                    ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(innerThumbShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable(
                                interactionSource = interactionSource,
                                indication = ripple(),
                                onClick = { onFocusImage(idx) }
                            )
                            .testTag("batch_thumb_$idx")
                    ) {
                        if (thumbBitmap != null) {
                            Image(
                                bitmap = thumbBitmap,
                                contentDescription = item.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        if (isFocused) {
                            Surface(
                                shape = PureScaleRadii.Pill,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(5.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.editor_batch_focused_pill),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        if (item.width > 0 && item.height > 0) {
                            Surface(
                                shape = PureScaleRadii.Pill,
                                color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.85f),
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(5.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.editor_batch_dims_tag, item.width, item.height),
                                    fontFamily = MonoFontFamily,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        val removeInteraction = remember { MutableInteractionSource() }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .guardTouchTarget()
                                .clickable(
                                    interactionSource = removeInteraction,
                                    indication = null,
                                    role = Role.Button,
                                    onClick = { onRemoveImage(item.id) }
                                )
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.82f),
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .indication(removeInteraction, ripple())
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    PureScaleSymbol(
                                        name = PureScaleSymbols.CLOSE,
                                        contentDescription = stringResource(R.string.editor_remove_image),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        size = 14.dp
                                    )
                                }
                            }
                        }
                        }
                    }
                }
                }
            } else if (idx == inputs.size && onAddImages != null && inputs.size < slotCount) {
                val addAction = onAddImages
                val addInteraction = remember { MutableInteractionSource() }
                val addPressed by addInteraction.collectIsPressedAsState()
                val addScaleState = animateFloatAsState(
                    targetValue = if (addPressed) 0.96f else 1f,
                    animationSpec = PureScaleMotion.FastSpatialFloat,
                    label = "add_tile_scale"
                )
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .widthIn(max = 108.dp)
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .padding(3.dp)
                            .graphicsLayer {
                                val s = addScaleState.value
                                scaleX = s
                                scaleY = s
                            }
                            .clip(innerThumbShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                                shape = innerThumbShape
                            )
                            .clickable(
                                interactionSource = addInteraction,
                                indication = ripple(),
                                role = Role.Button,
                                onClick = addAction
                            )
                            .testTag("batch_add_tile"),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            PureScaleSymbol(
                                name = PureScaleSymbols.ADD_PHOTO,
                                contentDescription = stringResource(R.string.action_add),
                                tint = MaterialTheme.colorScheme.primary,
                                size = 22.dp
                            )
                            Text(
                                text = stringResource(R.string.action_add),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun BatchQueueHeader(
    state: PureScaleAppState,
    focused: InputImageItem?,
    onBack: () -> Unit,
    onClearAll: () -> Unit,
    onAddImages: () -> Unit,
    onFocusImage: (Int) -> Unit,
    onRemoveImage: (String) -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenCompare: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = PureScaleDesign.spacing
    val canAddMore = state.inputs.size < DesignGuards.MAX_BATCH_INPUTS
    val focusedThumb = remember(focused?.thumbnail) {
        focused?.thumbnail?.takeIf { !it.isRecycled }?.asImageBitmap()
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.lg, vertical = spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.md)
    ) {
        PureScaleTopBar(
            title = stringResource(
                R.string.editor_images_count,
                state.inputs.size,
                DesignGuards.MAX_BATCH_INPUTS
            ),
            onBack = onBack,
            backTestTag = "editor_back_button",
            trailing = {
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
        )

        BatchFilmstripStrip(
            inputs = state.inputs,
            focusedIndex = state.focusedInputIndex,
            onFocusImage = onFocusImage,
            onRemoveImage = onRemoveImage,
            onAddImages = onAddImages
        )

        if (focused != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(PureScaleRadii.Card)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = spacing.md, vertical = spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val smallThumbShape = remember { RoundedCornerShape(10.dp) }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(smallThumbShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                ) {
                    if (focusedThumb != null) {
                        Image(
                            bitmap = focusedThumb,
                            contentDescription = focused.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                Spacer(Modifier.width(spacing.md))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = focused.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val hasMixedSizes = remember(state.inputs) {
                        state.inputs.any { it.width != focused.width || it.height != focused.height }
                    }
                    val dimsSub = when {
                        focused.width > 0 && focused.height > 0 && hasMixedSizes ->
                            stringResource(R.string.editor_batch_mixed_meta, focused.width, focused.height)
                        focused.width > 0 && focused.height > 0 ->
                            stringResource(R.string.editor_batch_dims_tag, focused.width, focused.height)
                        else ->
                            stringResource(R.string.editor_batch_focused_label)
                    }
                    Text(
                        text = dimsSub,
                        fontFamily = MonoFontFamily,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(spacing.sm))
                PureScaleCircleIconButton(
                    symbol = PureScaleSymbols.MONITORING,
                    contentDescription = stringResource(R.string.editor_diagnostics),
                    onClick = onOpenDiagnostics,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    testTag = "editor_diagnostics_button"
                )
                Spacer(Modifier.width(spacing.xs))
                PureScaleCircleIconButton(
                    symbol = PureScaleSymbols.COMPARE,
                    contentDescription = stringResource(R.string.editor_compare_open),
                    onClick = onOpenCompare,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    testTag = "editor_magnifier_button"
                )
            }
        }
    }
}
