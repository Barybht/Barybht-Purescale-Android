package com.example.ui.components

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.design.DesignGuards
import com.example.ui.design.PureScaleDesign
import com.example.ui.design.PureScaleMotion
import com.example.ui.theme.MonoFontFamily
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private fun buildScallopedCookiePath(path: Path, width: Float, height: Float, lobes: Int, wobble: Float) {
    path.rewind()
    val cx = width / 2f
    val cy = height / 2f
    val baseR = min(cx, cy) * (1f - wobble - 0.02f)
    val amp = min(cx, cy) * wobble
    val steps = 160
    val twoPi = (2.0 * PI).toFloat()
    for (i in 0..steps) {
        val theta = (i.toFloat() / steps.toFloat()) * twoPi
        val r = baseR + amp * cos(lobes * theta)
        val x = cx + r * cos(theta)
        val y = cy + r * sin(theta)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
}

@Composable
fun ScallopedCookieBadge(
    color: Color,
    size: Dp,
    lobes: Int = 12,
    wobble: Float = 0.085f,
    rotateSlowly: Boolean = false,
    onClick: (() -> Unit)? = null,
    testTag: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit = {}
) {
    val angleState = if (rotateSlowly) {
        val transition = rememberInfiniteTransition(label = "cookie_spin")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 12000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "angle"
        )
    } else {
        null
    }

    val interactionSource = if (onClick != null) remember { MutableInteractionSource() } else null
    val pressScaleState = if (interactionSource != null) {
        val pressed by interactionSource.collectIsPressedAsState()
        animateFloatAsState(
            targetValue = if (pressed) 0.94f else 1f,
            animationSpec = PureScaleMotion.FastSpatialFloat,
            label = "cookie_press_scale"
        )
    } else {
        null
    }

    val clickMod = if (onClick != null && interactionSource != null) {
        val cookieShape = remember(lobes, wobble) {
            GenericShape { shapeSize, _ ->
                buildScallopedCookiePath(this, shapeSize.width, shapeSize.height, lobes, wobble)
            }
        }
        Modifier
            .clip(cookieShape)
            .clickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(),
                onClick = onClick
            )
    } else {
        Modifier
    }

    val tagMod = if (testTag != null) Modifier.testTag(testTag) else Modifier

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .graphicsLayer {
                if (pressScaleState != null) {
                    val s = pressScaleState.value
                    scaleX = s
                    scaleY = s
                }
            }
            .then(tagMod)
            .then(clickMod)
    ) {
        Spacer(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer {
                    if (angleState != null) {
                        rotationZ = angleState.value
                    }
                }
                .drawWithCache {
                    val path = Path()
                    buildScallopedCookiePath(path, this.size.width, this.size.height, lobes, wobble)
                    onDrawBehind {
                        drawPath(path = path, color = color)
                    }
                }
        )
        content()
    }
}

@Composable
fun WavyProgressRing(
    progress: Float,
    modifier: Modifier = Modifier,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    strokeWidth: Dp = 7.dp
) {
    val transition = rememberInfiniteTransition(label = "wave_phase")
    val phaseState = transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )
    val animatedProgress = animateFloatAsState(
        targetValue = DesignGuards.clampNormalized(progress),
        animationSpec = PureScaleMotion.DefaultSpatialFloat,
        label = "ring_progress"
    )
    val wavePath = remember { Path() }

    Spacer(
        modifier = modifier.drawWithCache {
            val sw = strokeWidth.toPx()
            val cx = size.width / 2f
            val cy = size.height / 2f
            val r = (min(cx, cy) - sw * 1.15f).coerceAtLeast(sw)
            val center = Offset(cx, cy)
            val arcTopLeft = Offset(cx - r, cy - r)
            val arcSize = Size(r * 2f, r * 2f)
            val trackStroke = Stroke(width = sw, cap = StrokeCap.Round)
            val waveStroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val degToRad = (PI / 180.0).toFloat()
            val stepDeg = 2
            val tableSize = (360 / stepDeg) + 1
            val radTable = FloatArray(tableSize) { i -> (-90f + i * stepDeg) * degToRad }
            val cosTable = FloatArray(tableSize) { i -> cos(radTable[i]) }
            val sinTable = FloatArray(tableSize) { i -> sin(radTable[i]) }

            onDrawBehind {
                if (size.minDimension <= 0f) return@onDrawBehind
                val clamped = animatedProgress.value.coerceIn(0f, 1f)
                val activeSweep = clamped * 360f
                val gapDeg = 9f
                val phase = phaseState.value

                if (activeSweep <= 2f) {
                    drawCircle(
                        color = trackColor,
                        radius = r,
                        center = center,
                        style = trackStroke
                    )
                    return@onDrawBehind
                }

                if (clamped < 0.96f) {
                    val startTrack = -90f + activeSweep + gapDeg
                    val sweepTrack = (360f - activeSweep - gapDeg * 2f).coerceAtLeast(0f)
                    if (sweepTrack > 0.5f) {
                        drawArc(
                            color = trackColor,
                            startAngle = startTrack,
                            sweepAngle = sweepTrack,
                            useCenter = false,
                            topLeft = arcTopLeft,
                            size = arcSize,
                            style = trackStroke
                        )
                    }
                }

                wavePath.rewind()
                val lastFullIndex = (activeSweep / stepDeg).toInt().coerceIn(0, tableSize - 1)
                val sweepScale = (activeSweep / 28f).coerceIn(0.45f, 1f)
                val amp = sw * 0.40f * sweepScale
                val freq = 12f
                val taperSpanDeg = min(16f, activeSweep * 0.42f).coerceAtLeast(1f)
                val closeFactor = ((clamped - 0.96f) / 0.04f).coerceIn(0f, 1f)

                for (i in 0..lastFullIndex) {
                    val sweptDeg = i * stepDeg.toFloat()
                    val remainingDeg = activeSweep - sweptDeg
                    val s = (sweptDeg / taperSpanDeg).coerceIn(0f, 1f)
                    val e = (remainingDeg / taperSpanDeg).coerceIn(0f, 1f)
                    val startEnv = (s * s * (3f - 2f * s)).coerceAtLeast(closeFactor)
                    val endEnv = (e * e * (3f - 2f * e)).coerceAtLeast(closeFactor)
                    val env = startEnv * endEnv

                    val rad = radTable[i]
                    val pr = r + sin(rad * freq - phase) * amp * env
                    val x = cx + pr * cosTable[i]
                    val y = cy + pr * sinTable[i]
                    if (i == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
                }

                val endRad = (-90f + activeSweep) * degToRad
                val endX = cx + r * cos(endRad)
                val endY = cy + r * sin(endRad)
                wavePath.lineTo(endX, endY)

                drawPath(
                    path = wavePath,
                    color = activeColor,
                    style = waveStroke
                )
            }
        }
    )
}

@Composable
fun ExpressiveStrengthSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    valueText: String,
    testTag: String,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeColor = MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.secondaryContainer
    var widthPx by remember { mutableFloatStateOf(1f) }
    var isAdjusting by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(Float.NaN) }
    val thumbWidthDpState = animateDpAsState(
        targetValue = if (isAdjusting) 7.dp else 5.dp,
        animationSpec = PureScaleMotion.NoBouncyDp,
        label = "slider_thumb_w"
    )
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestWidthPx by rememberUpdatedState(widthPx)
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    val normalized = ((value - valueRange.start) / span).let(DesignGuards::clampNormalized)
    // Retain the released drag fraction until upstream state catches up to avoid thumb snap-back.
    LaunchedEffect(isAdjusting, value) {
        if (!isAdjusting && !dragFraction.isNaN()) {
            if (abs(dragFraction - normalized) > 0.005f) {
                delay(120L)
            }
            dragFraction = Float.NaN
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(PureScaleDesign.spacing.xs)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold
            )
            SliderValueBadge(
                dragFraction = { dragFraction },
                fallbackText = valueText
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(PureScaleDesign.spacing.minTouchTarget)
                .semantics(mergeDescendants = true) {
                    contentDescription = "$label, $valueText"
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        current = value.coerceIn(valueRange.start, valueRange.endInclusive),
                        range = valueRange
                    )
                    setProgress { targetValue ->
                        val clamped = targetValue.coerceIn(valueRange.start, valueRange.endInclusive)
                        latestOnValueChange(clamped)
                        true
                    }
                }
                .testTag(testTag)
                .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(valueRange) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        isAdjusting = true
                        var dragging = false
                        var lastEmitMs = 0L
                        val touchSlop = viewConfiguration.touchSlop
                        var currentX = down.position.x
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (change.isConsumed) break
                                if (!change.pressed) {
                                    val f = (currentX / latestWidthPx).coerceIn(0f, 1f)
                                    dragFraction = f
                                    latestOnValueChange(valueRange.start + f * span)
                                    change.consume()
                                    break
                                }
                                val dx = change.position.x - down.position.x
                                val dy = change.position.y - down.position.y
                                if (!dragging) {
                                    if (abs(dy) > touchSlop && abs(dy) > abs(dx)) {
                                        break
                                    }
                                    if (abs(dx) > touchSlop) {
                                        dragging = true
                                    }
                                }
                                if (dragging) {
                                    currentX = change.position.x
                                    change.consume()
                                    val f = (currentX / latestWidthPx).coerceIn(0f, 1f)
                                    dragFraction = f
                                    val now = SystemClock.uptimeMillis()
                                    if (now - lastEmitMs >= 32L) {
                                        lastEmitMs = now
                                        latestOnValueChange(valueRange.start + f * span)
                                    }
                                }
                            }
                        } finally {
                            isAdjusting = false
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .drawWithCache {
                        val trackH = 14.dp.toPx()
                        val trackHalfH = trackH * 0.5f
                        val trackR = CornerRadius(trackHalfH, trackHalfH)
                        val cy = size.height * 0.5f
                        val trackTop = cy - trackHalfH
                        val thumbGap = 5.dp.toPx()
                        val thumbTop = 2.dp.toPx()
                        val thumbH = (size.height - thumbTop * 2f).coerceAtLeast(1f)
                        val totalW = size.width

                        onDrawBehind {
                            val thumbW = thumbWidthDpState.value.toPx()
                            val activeFrac = if (!dragFraction.isNaN()) dragFraction else normalized
                            val thumbX = (activeFrac * totalW).coerceIn(thumbW, (totalW - thumbW).coerceAtLeast(thumbW))

                            val leftW = (thumbX - thumbGap).coerceAtLeast(0f)
                            if (leftW > 2f) {
                                drawRoundRect(
                                    color = activeColor,
                                    topLeft = Offset(0f, trackTop),
                                    size = Size(leftW, trackH),
                                    cornerRadius = trackR
                                )
                            }

                            val rightStart = thumbX + thumbGap
                            val rightW = (totalW - rightStart).coerceAtLeast(0f)
                            if (rightW > 2f) {
                                drawRoundRect(
                                    color = trackColor,
                                    topLeft = Offset(rightStart, trackTop),
                                    size = Size(rightW, trackH),
                                    cornerRadius = trackR
                                )
                            }

                            drawRoundRect(
                                color = activeColor,
                                topLeft = Offset(thumbX - thumbW * 0.5f, thumbTop),
                                size = Size(thumbW, thumbH),
                                cornerRadius = CornerRadius(thumbW * 0.5f, thumbW * 0.5f)
                            )
                        }
                    }
            )
        }
    }
}

@Composable
private fun SliderValueBadge(
    dragFraction: () -> Float,
    fallbackText: String
) {
    val activeFrac = dragFraction()
    val displayText = if (!activeFrac.isNaN()) {
        "${(activeFrac * 100f).roundToInt()}%"
    } else {
        fallbackText
    }
    Text(
        text = displayText,
        fontFamily = MonoFontFamily,
        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
fun <T> ExpressiveChoiceGroup(
    options: List<T>,
    selected: T,
    labelOf: @Composable (T) -> String,
    iconOf: (@Composable (T, Boolean) -> Unit)? = null,
    testTagOf: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(PureScaleDesign.spacing.xs)
    ) {
        options.forEachIndexed { index, option ->
            key(option) {
                val isSelected = option == selected
                val isFirst = index == 0
                val isLast = index == options.lastIndex

                val startRadiusState = animateDpAsState(
                    targetValue = when {
                        isSelected || isFirst -> 24.dp
                        else -> 10.dp
                    },
                    animationSpec = PureScaleMotion.FastSpatialDp,
                    label = "choice_start_r"
                )
                val endRadiusState = animateDpAsState(
                    targetValue = when {
                        isSelected || isLast -> 24.dp
                        else -> 10.dp
                    },
                    animationSpec = PureScaleMotion.FastSpatialDp,
                    label = "choice_end_r"
                )
                val animatedClipShape = remember(startRadiusState, endRadiusState) {
                    val startCorner = object : CornerSize {
                        override fun toPx(shapeSize: Size, density: Density): Float =
                            with(density) { startRadiusState.value.toPx() }
                    }
                    val endCorner = object : CornerSize {
                        override fun toPx(shapeSize: Size, density: Density): Float =
                            with(density) { endRadiusState.value.toPx() }
                    }
                    RoundedCornerShape(
                        topStart = startCorner,
                        bottomStart = startCorner,
                        topEnd = endCorner,
                        bottomEnd = endCorner
                    )
                }

                val bgState = animateColorAsState(
                    targetValue = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
                    animationSpec = PureScaleMotion.FastEffectsColor,
                    label = "choice_bg"
                )
                val fgState = animateColorAsState(
                    targetValue = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
                    animationSpec = PureScaleMotion.FastEffectsColor,
                    label = "choice_fg"
                )

                val interactionSource = remember { MutableInteractionSource() }
                val pressed by interactionSource.collectIsPressedAsState()
                val scaleState = animateFloatAsState(
                    targetValue = if (pressed) 0.96f else 1f,
                    animationSpec = PureScaleMotion.FastSpatialFloat,
                    label = "choice_scale"
                )

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = PureScaleDesign.spacing.minTouchTarget)
                        .graphicsLayer {
                            val s = scaleState.value
                            scaleX = s
                            scaleY = s
                        }
                        .clip(animatedClipShape)
                        .drawBehind {
                            drawRect(color = bgState.value)
                        }
                        .semantics { this.selected = isSelected }
                        .clickable(
                            interactionSource = interactionSource,
                            indication = androidx.compose.material3.ripple(),
                            role = Role.RadioButton,
                            onClick = { onSelect(option) }
                        )
                        .testTag(testTagOf(option))
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = PureScaleDesign.spacing.sm)
                    ) {
                        if (iconOf != null) {
                            iconOf(option, isSelected)
                        }
                        Text(
                            text = labelOf(option),
                            style = MaterialTheme.typography.labelLarge,
                            color = fgState.value,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
