package com.example.ui.design

import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.Modifier

/**
 * Runtime and layout invariants shared across screens and reusable components.
 */
object DesignGuards {
    const val MIN_TOUCH_TARGET_DP = 48
    const val SEGMENT_ITEM_GAP_DP = 3
    const val MIN_FREE_STORAGE_MB = 64L
    const val MAX_BATCH_INPUTS = 4
    const val DEFAULT_SPLIT_POSITION = 0.50f
    const val MIN_SPLIT_POSITION = 0f
    const val MAX_SPLIT_POSITION = 1f
    const val SLIDER_PREVIEW_DEBOUNCE_MS = 90L
    const val PROGRESS_EPSILON = 0.008f

    fun clampSplitPosition(value: Float): Float =
        if (value.isFinite()) value.coerceIn(MIN_SPLIT_POSITION, MAX_SPLIT_POSITION) else DEFAULT_SPLIT_POSITION

    fun clampNormalized(value: Float): Float =
        if (value.isFinite()) value.coerceIn(0f, 1f) else 0f

    fun clampScaleFactor(scale: Int): Int = scale.coerceIn(1, 4)

    fun hasMinimumStorage(freeMb: Long): Boolean = freeMb >= MIN_FREE_STORAGE_MB
}

/**
 * Ensures custom interactive surfaces preserve at least a 48dp touch target.
 */
fun Modifier.guardTouchTarget(): Modifier = this.minimumInteractiveComponentSize()
