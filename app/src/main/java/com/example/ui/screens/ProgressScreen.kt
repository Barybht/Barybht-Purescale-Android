package com.example.ui.screens

import android.os.SystemClock
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.dsp.UpscaleMode
import com.example.ui.PureScaleAppState
import com.example.ui.components.WavyProgressRing
import com.example.ui.design.PureScaleDesign
import com.example.ui.design.PureScaleMotion
import com.example.ui.design.PureScalePrimaryActionButton
import com.example.ui.design.PureScaleRadii
import com.example.ui.design.PureScaleScreenContainer
import com.example.ui.design.PureScaleStatusPill
import com.example.ui.theme.MonoFontFamily
import kotlinx.coroutines.delay

@Composable
fun ProgressScreen(
    state: PureScaleAppState,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val total = state.jobTotalCount.coerceAtLeast(1)
    val completed = (state.jobCurrentIndex - 1).coerceAtLeast(0).toFloat()
    val progress = (completed + state.jobTileProgress.coerceIn(0f, 1f)) / total.toFloat()
    val preview = state.jobCurrentPreview
    val previewBitmap = remember(preview) {
        preview?.takeIf { !it.isRecycled }?.asImageBitmap()
    }
    val previewRingBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)

    PureScaleScreenContainer(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = PureScaleDesign.spacing.xl, vertical = PureScaleDesign.spacing.xxl),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.weight(1f))

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(260.dp)
            ) {
                WavyProgressRing(
                    progress = progress.coerceIn(0.02f, 1f),
                    strokeWidth = 8.dp,
                    modifier = Modifier.fillMaxSize()
                )
                Crossfade(
                    targetState = previewBitmap,
                    animationSpec = PureScaleMotion.DefaultEffectsFloat,
                    label = "progress_preview_fade"
                ) { bmp ->
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = stringResource(R.string.progress_preview_cd),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(204.dp)
                                .clip(CircleShape)
                                .border(1.dp, previewRingBorderColor, CircleShape)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(204.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .border(1.dp, previewRingBorderColor, CircleShape)
                        )
                    }
                }
            }

            Spacer(Modifier.height(PureScaleDesign.spacing.xxl))

            val statusLabel = stringResource(
                if (state.upscaleMode == UpscaleMode.PURE_DSP || !state.isNcnnLinked) {
                    R.string.progress_status_dsp
                } else {
                    R.string.progress_status_tiles
                }
            )
            PureScaleStatusPill(
                text = statusLabel,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                fontWeight = FontWeight.SemiBold,
                horizontalPadding = 14.dp,
                verticalPadding = 6.dp
            )

            if (total > 1) {
                Spacer(Modifier.height(PureScaleDesign.spacing.md))
                Text(
                    text = stringResource(R.string.progress_counter, state.jobCurrentIndex, total),
                    style = MaterialTheme.typography.displaySmall.copy(
                        fontSize = 30.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(Modifier.height(PureScaleDesign.spacing.sm))
                Row(
                    modifier = Modifier
                        .widthIn(max = 176.dp)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(PureScaleDesign.spacing.xs),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val activeIndex = (state.jobCurrentIndex - 1).coerceIn(0, total - 1)
                    for (idx in 0 until total) {
                        val isCurrent = idx == activeIndex
                        val isDone = idx < activeIndex
                        val segWeight by animateFloatAsState(
                            targetValue = if (isCurrent) 1.6f else 1f,
                            animationSpec = PureScaleMotion.FastSpatialFloat,
                            label = "batch_seg_weight"
                        )
                        val dotColorState = animateColorAsState(
                            targetValue = when {
                                isCurrent -> MaterialTheme.colorScheme.primary
                                isDone -> MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
                                else -> MaterialTheme.colorScheme.surfaceContainerHighest
                            },
                            animationSpec = PureScaleMotion.FastEffectsColor,
                            label = "batch_dot_color"
                        )
                        Box(
                            modifier = Modifier
                                .weight(segWeight)
                                .height(6.dp)
                                .clip(PureScaleRadii.Pill)
                                .drawBehind { drawRect(dotColorState.value) }
                        )
                    }
                }
            }

            Spacer(Modifier.height(PureScaleDesign.spacing.md))

            // Isolated leaf composable so 100ms elapsed timer ticks do not recompose the progress ring or image.
            ElapsedTimerStatus(
                startedAtMs = state.jobStartedAtMs,
                progressFraction = progress
            )

            Spacer(Modifier.weight(1f))

            PureScalePrimaryActionButton(
                label = stringResource(R.string.action_cancel),
                onClick = onCancel,
                height = 56.dp,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                testTag = "progress_cancel_button"
            )
        }
    }
}

@Composable
private fun ElapsedTimerStatus(
    startedAtMs: Long,
    progressFraction: Float
) {
    var elapsedMs by remember(startedAtMs) {
        mutableLongStateOf(
            if (startedAtMs > 0L) {
                (SystemClock.elapsedRealtime() - startedAtMs).coerceAtLeast(0L)
            } else {
                0L
            }
        )
    }

    LaunchedEffect(startedAtMs) {
        if (startedAtMs <= 0L) return@LaunchedEffect
        while (true) {
            elapsedMs = (SystemClock.elapsedRealtime() - startedAtMs).coerceAtLeast(0L)
            delay(100L)
        }
    }

    val elapsedSeconds = elapsedMs / 1000f
    val elapsedText = if (elapsedSeconds < 60f) {
        stringResource(R.string.progress_elapsed_seconds, elapsedSeconds)
    } else {
        val totalSeconds = (elapsedMs / 1000L).toInt()
        stringResource(R.string.progress_elapsed_minutes, totalSeconds / 60, totalSeconds % 60)
    }
    val pct = (progressFraction * 100f).toInt().coerceIn(0, 100)
    val statusText = if (pct > 0) {
        stringResource(R.string.progress_elapsed_with_pct, elapsedText, pct)
    } else {
        elapsedText
    }

    Text(
        text = statusText,
        fontFamily = MonoFontFamily,
        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
