package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.example.R
import com.example.ui.design.DesignGuards
import com.example.ui.design.PureScaleDesign
import com.example.ui.design.PureScaleMotion
import com.example.ui.design.PureScaleRadii
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class ViewerGestureMode {
    NONE,
    SPLIT,
    PAN,
    TRANSFORM
}

private const val DOUBLE_TAP_ZOOM = 2.5f
private const val SNAP_RESET_THRESHOLD = 1.04f
private const val SPLIT_HANDLE_DP = 44f
private const val SPLIT_GRAB_SLOP_DP = 36f

private fun clampPan(
    rawPanX: Float,
    rawPanY: Float,
    zoom: Float,
    viewportW: Float,
    viewportH: Float,
    imgW: Float,
    imgH: Float
): Offset {
    if (!zoom.isFinite() || zoom <= 1.001f) return Offset.Zero
    val maxPanX = ((imgW * zoom - viewportW) * 0.5f).coerceAtLeast(0f)
    val maxPanY = ((imgH * zoom - viewportH) * 0.5f).coerceAtLeast(0f)
    val x = if (rawPanX.isFinite()) rawPanX.coerceIn(-maxPanX, maxPanX) else 0f
    val y = if (rawPanY.isFinite()) rawPanY.coerceIn(-maxPanY, maxPanY) else 0f
    return Offset(x, y)
}

@Composable
fun CompareViewer(
    beforeBitmap: Bitmap?,
    afterBitmap: Bitmap?,
    splitPosition: Float,
    onSplitChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    showHandle: Boolean = true,
    cropFill: Boolean = false,
    badgesBottomPaddingDp: Int = 16,
    initialZoom: Float = 1f,
    maxZoom: Float = 6f,
    showOverlayBadges: Boolean = true,
    resetZoomTrigger: Int = 0,
    canvasBackgroundColor: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
    onZoomChange: ((Float) -> Unit)? = null,
    onImageTap: (() -> Unit)? = null
) {
    val safeMaxZoom = maxZoom.coerceAtLeast(2f)
    val safeInitialZoom = initialZoom.coerceIn(1f, safeMaxZoom)

    var viewportW by remember { mutableFloatStateOf(1f) }
    var viewportH by remember { mutableFloatStateOf(1f) }

    // Synchronous transform state avoids coroutine latency during 120Hz pinch and pan gestures.
    var zoom by remember(afterBitmap, safeInitialZoom) { mutableFloatStateOf(safeInitialZoom) }
    var panX by remember(afterBitmap, safeInitialZoom) { mutableFloatStateOf(0f) }
    var panY by remember(afterBitmap, safeInitialZoom) { mutableFloatStateOf(0f) }
    var lastReportedTenths by remember(afterBitmap, safeInitialZoom) {
        mutableIntStateOf((safeInitialZoom * 10f).roundToInt())
    }

    var holdOriginal by remember { mutableStateOf(false) }
    var isGestureActive by remember { mutableStateOf(false) }
    var localSplit by remember { mutableFloatStateOf(DesignGuards.clampSplitPosition(splitPosition)) }
    val animJobRef = remember { arrayOfNulls<Job>(1) }
    val scope = rememberCoroutineScope()

    val latestOnSplitChange by rememberUpdatedState(onSplitChange)
    val latestOnZoomChange by rememberUpdatedState(onZoomChange)
    val latestOnImageTap by rememberUpdatedState(onImageTap)
    val latestViewportW by rememberUpdatedState(viewportW)
    val latestViewportH by rememberUpdatedState(viewportH)

    fun reportZoom(z: Float) {
        val tenths = (z * 10f).roundToInt()
        if (tenths != lastReportedTenths) {
            lastReportedTenths = tenths
            latestOnZoomChange?.invoke(tenths / 10f)
        }
    }

    fun animateTransformTo(targetZoom: Float, targetPanX: Float, targetPanY: Float) {
        animJobRef[0]?.cancel()
        val startZoom = zoom
        val startPanX = panX
        val startPanY = panY
        val clampedZoom = targetZoom.coerceIn(1f, safeMaxZoom)
        animJobRef[0] = scope.launch {
            animate(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = PureScaleMotion.DefaultSpatialFloat
            ) { progress, _ ->
                val z = lerp(startZoom, clampedZoom, progress)
                zoom = z
                panX = lerp(startPanX, targetPanX, progress)
                panY = lerp(startPanY, targetPanY, progress)
                reportZoom(z)
            }
            zoom = clampedZoom
            panX = targetPanX
            panY = targetPanY
            reportZoom(clampedZoom)
        }
    }

    LaunchedEffect(splitPosition) {
        if (!isGestureActive) {
            localSplit = DesignGuards.clampSplitPosition(splitPosition)
        }
    }

    LaunchedEffect(afterBitmap, safeInitialZoom) {
        animJobRef[0]?.cancel()
        latestOnZoomChange?.invoke((safeInitialZoom * 10f).roundToInt() / 10f)
    }

    LaunchedEffect(resetZoomTrigger) {
        if (resetZoomTrigger > 0 && (zoom > 1.01f || panX != 0f || panY != 0f)) {
            animateTransformTo(1f, 0f, 0f)
        }
    }

    val beforeImg = remember(beforeBitmap) {
        beforeBitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }
    val afterImg = remember(afterBitmap) {
        afterBitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }
    val latestCanSplit by rememberUpdatedState(beforeImg != null)

    val drawBounds = remember(viewportW, viewportH, beforeImg, afterImg, cropFill) {
        val ref = afterImg ?: beforeImg
        if (ref == null || viewportW <= 1f || viewportH <= 1f) {
            FloatArray(4)
        } else {
            val iw = ref.width.toFloat().coerceAtLeast(1f)
            val ih = ref.height.toFloat().coerceAtLeast(1f)
            val s = if (cropFill) max(viewportW / iw, viewportH / ih) else min(viewportW / iw, viewportH / ih)
            val dw = iw * s
            val dh = ih * s
            val ox = (viewportW - dw) * 0.5f
            val oy = (viewportH - dh) * 0.5f
            floatArrayOf(ox, oy, dw, dh)
        }
    }
    val latestDrawBounds by rememberUpdatedState(drawBounds)
    LaunchedEffect(drawBounds, viewportW, viewportH) {
        val clamped = clampPan(panX, panY, zoom, viewportW, viewportH, drawBounds[2], drawBounds[3])
        if (clamped.x != panX || clamped.y != panY) {
            panX = clamped.x
            panY = clamped.y
        }
    }
    val density = LocalDensity.current
    val splitGrabSlopPx = with(density) { SPLIT_GRAB_SLOP_DP.dp.toPx() }
    val handleSizePx = with(density) { SPLIT_HANDLE_DP.dp.toPx() }
    val handleIconColor = MaterialTheme.colorScheme.primary
    val handlePathLeft = remember { Path() }
    val handlePathRight = remember { Path() }

    val compareCd = stringResource(R.string.compare_viewer_cd)
    val splitPct = (DesignGuards.clampSplitPosition(splitPosition) * 100f).roundToInt()
    val compareStateDesc = stringResource(R.string.compare_viewer_state_pct, splitPct)

    val borderColor = MaterialTheme.colorScheme.outlineVariant
    val floatingBorder = remember(borderColor) {
        BorderStroke(
            width = 1.dp,
            color = borderColor.copy(alpha = 0.72f)
        )
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .background(canvasBackgroundColor)
            .semantics {
                contentDescription = compareCd
                stateDescription = compareStateDesc
            }
            .onSizeChanged {
                viewportW = it.width.toFloat().coerceAtLeast(1f)
                viewportH = it.height.toFloat().coerceAtLeast(1f)
            }
            .pointerInput(safeMaxZoom) {
                detectTapGestures(
                    onTap = {
                        if (!isGestureActive) {
                            latestOnImageTap?.invoke()
                        }
                    },
                    onDoubleTap = { tapOffset ->
                        val bounds = latestDrawBounds
                        val vw = latestViewportW
                        val vh = latestViewportH
                        val cx = vw * 0.5f
                        val cy = vh * 0.5f
                        if (zoom > 1.25f) {
                            animateTransformTo(1f, 0f, 0f)
                        } else {
                            val z0 = zoom.coerceAtLeast(1f)
                            val z1 = DOUBLE_TAP_ZOOM.coerceAtMost(safeMaxZoom)
                            // Keep the tapped image pixel anchored under the finger during zoom-in.
                            val unscaledX = cx + (tapOffset.x - cx - panX) / z0
                            val unscaledY = cy + (tapOffset.y - cy - panY) / z0
                            val rawPanX = tapOffset.x - cx - (unscaledX - cx) * z1
                            val rawPanY = tapOffset.y - cy - (unscaledY - cy) * z1
                            val clamped = clampPan(rawPanX, rawPanY, z1, vw, vh, bounds[2], bounds[3])
                            animateTransformTo(z1, clamped.x, clamped.y)
                        }
                    },
                    onLongPress = {
                        if (!isGestureActive && latestCanSplit) {
                            holdOriginal = true
                        }
                    },
                    onPress = {
                        tryAwaitRelease()
                        holdOriginal = false
                    }
                )
            }
            .pointerInput(safeMaxZoom, splitGrabSlopPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val touchSlop = viewConfiguration.touchSlop
                    var mode = ViewerGestureMode.NONE
                    var cumulativeDelta = Offset.Zero

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val changes = event.changes
                            var pressedCount = 0
                            var primaryPressed: androidx.compose.ui.input.pointer.PointerInputChange? = null
                            for (i in changes.indices) {
                                val c = changes[i]
                                if (c.pressed) {
                                    if (pressedCount == 0) primaryPressed = c
                                    pressedCount++
                                }
                            }
                            if (pressedCount == 0) break

                            val bounds = latestDrawBounds
                            val vw = latestViewportW
                            val vh = latestViewportH
                            val cx = vw * 0.5f
                            val cy = vh * 0.5f
                            val imgLeft = bounds[0]
                            val imgW = if (bounds[2] > 1f) bounds[2] else vw
                            val imgH = if (bounds[3] > 1f) bounds[3] else vh

                            if (pressedCount >= 2) {
                                if (mode != ViewerGestureMode.TRANSFORM) {
                                    animJobRef[0]?.cancel()
                                    if (mode == ViewerGestureMode.SPLIT) {
                                        latestOnSplitChange(localSplit)
                                    }
                                    mode = ViewerGestureMode.TRANSFORM
                                    isGestureActive = true
                                    holdOriginal = false
                                }

                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val centroid = event.calculateCentroid(useCurrent = true)
                                val z0 = zoom.coerceAtLeast(1f)
                                val z1 = (z0 * zoomChange).coerceIn(1f, safeMaxZoom)

                                if (centroid.x.isFinite() && centroid.y.isFinite()) {
                                    val unscaledX = cx + (centroid.x - cx - panX) / z0
                                    val unscaledY = cy + (centroid.y - cy - panY) / z0
                                    val rawPanX = centroid.x - cx - (unscaledX - cx) * z1 + panChange.x
                                    val rawPanY = centroid.y - cy - (unscaledY - cy) * z1 + panChange.y
                                    val clamped = clampPan(rawPanX, rawPanY, z1, vw, vh, imgW, imgH)
                                    zoom = z1
                                    panX = clamped.x
                                    panY = clamped.y
                                    reportZoom(z1)
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                                continue
                            }

                            val change = primaryPressed ?: break
                            val delta = change.position - change.previousPosition

                            if (mode == ViewerGestureMode.NONE) {
                                cumulativeDelta += delta
                                if (cumulativeDelta.getDistance() > touchSlop) {
                                    val unscaledSplitX = imgLeft + imgW * localSplit
                                    val handleScreenX = cx + (unscaledSplitX - cx) * zoom + panX
                                    val nearSplit = latestCanSplit && abs(down.position.x - handleScreenX) <= splitGrabSlopPx
                                    mode = if (latestCanSplit && (nearSplit || zoom <= 1.02f)) {
                                        ViewerGestureMode.SPLIT
                                    } else if (zoom > 1.02f) {
                                        ViewerGestureMode.PAN
                                    } else {
                                        ViewerGestureMode.NONE
                                    }
                                    if (mode != ViewerGestureMode.NONE) {
                                        animJobRef[0]?.cancel()
                                        isGestureActive = true
                                        holdOriginal = false
                                    }
                                }
                            }

                            when (mode) {
                                ViewerGestureMode.SPLIT -> {
                                    val unscaledX = cx + (change.position.x - cx - panX) / zoom.coerceAtLeast(1f)
                                    localSplit = DesignGuards.clampSplitPosition((unscaledX - imgLeft) / imgW)
                                    change.consume()
                                }
                                ViewerGestureMode.PAN -> {
                                    val clamped = clampPan(panX + delta.x, panY + delta.y, zoom, vw, vh, imgW, imgH)
                                    panX = clamped.x
                                    panY = clamped.y
                                    change.consume()
                                }
                                ViewerGestureMode.TRANSFORM -> {
                                    // Transitioning from 2 fingers down to 1 continues smoothly as pan.
                                    val clamped = clampPan(panX + delta.x, panY + delta.y, zoom, vw, vh, imgW, imgH)
                                    panX = clamped.x
                                    panY = clamped.y
                                    change.consume()
                                }
                                ViewerGestureMode.NONE -> Unit
                            }
                        }
                    } finally {
                        if (mode == ViewerGestureMode.SPLIT) {
                            latestOnSplitChange(localSplit)
                        }
                        if (mode == ViewerGestureMode.TRANSFORM && zoom < SNAP_RESET_THRESHOLD) {
                            animateTransformTo(1f, 0f, 0f)
                        }
                        isGestureActive = false
                    }
                }
            }
            .testTag("compare_viewer")
    ) {
        if (afterImg != null) {
            val canSplit = beforeImg != null
            val imgLeft = drawBounds[0]
            val imgTop = drawBounds[1]
            val imgW = drawBounds[2]
            val imgH = drawBounds[3]

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = panX
                        translationY = panY
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val effectiveSplit = if (holdOriginal && canSplit) 1f else localSplit
                    val splitLineX = if (imgW > 1f) imgLeft + imgW * effectiveSplit else viewportW * effectiveSplit
                    val dstOffset = IntOffset(imgLeft.roundToInt(), imgTop.roundToInt())
                    val dstSize = IntSize(imgW.roundToInt().coerceAtLeast(1), imgH.roundToInt().coerceAtLeast(1))

                    drawImage(
                        image = afterImg,
                        dstOffset = dstOffset,
                        dstSize = dstSize,
                        filterQuality = FilterQuality.High
                    )

                    if (beforeImg != null) {
                        clipRect(left = 0f, top = 0f, right = splitLineX, bottom = size.height) {
                            drawImage(
                                image = beforeImg,
                                dstOffset = dstOffset,
                                dstSize = dstSize,
                                filterQuality = FilterQuality.Medium
                            )
                        }
                    }
                }
            }

            // Keep split line and handle mounted and fade via layer alpha so holding to compare never flickers.
            if (canSplit && imgW > 1f) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = if (holdOriginal) 0f else 1f }
                ) {
                    val cx = viewportW * 0.5f
                    val cy = viewportH * 0.5f
                    val clipLeft = (cx + (imgLeft - cx) * zoom + panX).coerceAtLeast(0f)
                    val clipRight = (cx + ((imgLeft + imgW) - cx) * zoom + panX).coerceAtMost(size.width)
                    val clipTop = if (cropFill) 0f else (cy + (imgTop - cy) * zoom + panY).coerceAtLeast(0f)
                    val clipBottom = if (cropFill) size.height else (cy + ((imgTop + imgH) - cy) * zoom + panY).coerceAtMost(size.height)
                    val screenSplitX = cx + ((imgLeft + imgW * localSplit) - cx) * zoom + panX

                    if (clipRight > clipLeft && clipBottom > clipTop) {
                        clipRect(left = clipLeft, top = clipTop, right = clipRight, bottom = clipBottom) {
                            drawLine(
                                color = Color.Black.copy(alpha = 0.25f),
                                start = Offset(screenSplitX, clipTop),
                                end = Offset(screenSplitX, clipBottom),
                                strokeWidth = 4.dp.toPx()
                            )
                            drawLine(
                                color = Color.White,
                                start = Offset(screenSplitX, clipTop),
                                end = Offset(screenSplitX, clipBottom),
                                strokeWidth = 2.dp.toPx()
                            )
                        }
                    }
                }

                if (showHandle) {
                    // Reserve centered edge bands within Android's 200dp limit so edge handle drags don't trigger Back.
                    Spacer(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .width(48.dp)
                            .height(160.dp)
                            .systemGestureExclusion()
                    )
                    Spacer(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(48.dp)
                            .height(160.dp)
                            .systemGestureExclusion()
                    )

                    // Clip horizontally to the rendered image bounds so 0% and 100% show half the <> pill.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = if (holdOriginal) 0f else 1f }
                            .drawWithContent {
                                val cx = viewportW * 0.5f
                                val clipLeft = (cx + (imgLeft - cx) * zoom + panX).coerceAtLeast(0f)
                                val clipRight = (cx + ((imgLeft + imgW) - cx) * zoom + panX).coerceAtMost(size.width)
                                clipRect(left = clipLeft, top = 0f, right = clipRight, bottom = size.height) {
                                    this@drawWithContent.drawContent()
                                }
                            }
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = floatingBorder,
                            shadowElevation = 0.dp,
                            modifier = Modifier
                                .graphicsLayer {
                                    val cx = viewportW * 0.5f
                                    val cy = viewportH * 0.5f
                                    val splitLineX = imgLeft + imgW * localSplit
                                    val handleCenterX = cx + (splitLineX - cx) * zoom + panX
                                    val clipTop = (cy + (imgTop - cy) * zoom + panY).coerceAtLeast(0f)
                                    val clipBottom = (cy + ((imgTop + imgH) - cy) * zoom + panY).coerceAtMost(viewportH)
                                    val radius = handleSizePx * 0.5f
                                    val rawCenterY = cy
                                    val clampedCenterY = if (clipBottom - clipTop > handleSizePx) {
                                        rawCenterY.coerceIn(clipTop + radius, clipBottom - radius)
                                    } else {
                                        ((clipTop + clipBottom) * 0.5f).coerceIn(radius, (viewportH - radius).coerceAtLeast(radius))
                                    }
                                    translationX = handleCenterX - radius
                                    translationY = clampedCenterY - radius
                                }
                                .size(SPLIT_HANDLE_DP.dp)
                        ) {
                            Spacer(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .drawWithCache {
                                        val cy = size.height * 0.5f
                                        val cx = size.width * 0.5f
                                        val gap = 4.dp.toPx()
                                        val arm = 5.dp.toPx()
                                        val stroke = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                                        handlePathLeft.rewind()
                                        handlePathLeft.moveTo(cx - gap, cy - arm)
                                        handlePathLeft.lineTo(cx - gap - arm, cy)
                                        handlePathLeft.lineTo(cx - gap, cy + arm)

                                        handlePathRight.rewind()
                                        handlePathRight.moveTo(cx + gap, cy - arm)
                                        handlePathRight.lineTo(cx + gap + arm, cy)
                                        handlePathRight.lineTo(cx + gap, cy + arm)

                                        onDrawBehind {
                                            drawPath(handlePathLeft, color = handleIconColor, style = stroke)
                                            drawPath(handlePathRight, color = handleIconColor, style = stroke)
                                        }
                                    }
                            )
                        }
                    }
                }
            }

            if (canSplit) {
                AnimatedVisibility(
                    visible = showOverlayBadges,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = PureScaleDesign.spacing.lg, bottom = badgesBottomPaddingDp.dp)
                ) {
                    Surface(
                        shape = PureScaleRadii.Pill,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = floatingBorder,
                        shadowElevation = 0.dp,
                        modifier = Modifier.graphicsLayer {
                            alpha = if (holdOriginal || localSplit > 0.04f) 1f else 0.45f
                        }
                    ) {
                        Text(
                            text = stringResource(if (holdOriginal) R.string.compare_original else R.string.compare_before),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = PureScaleDesign.spacing.md, vertical = PureScaleDesign.spacing.xs + 2.dp)
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = showOverlayBadges && !holdOriginal,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = PureScaleDesign.spacing.lg, bottom = badgesBottomPaddingDp.dp)
            ) {
                Surface(
                    shape = PureScaleRadii.Pill,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = floatingBorder,
                    shadowElevation = 0.dp,
                    modifier = Modifier.graphicsLayer {
                        alpha = if (!canSplit || localSplit < 0.96f) 1f else 0.45f
                    }
                ) {
                    Text(
                        text = stringResource(R.string.compare_after),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = PureScaleDesign.spacing.md, vertical = PureScaleDesign.spacing.xs + 2.dp)
                    )
                }
            }
        } else {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(32.dp)
            )
        }
    }
}
