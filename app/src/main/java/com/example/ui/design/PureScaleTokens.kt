package com.example.ui.design

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
data class PureScaleSpacing(
    val xxs: Dp = 3.dp,
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 12.dp,
    val lg: Dp = 16.dp,
    val xl: Dp = 20.dp,
    val xxl: Dp = 28.dp,
    val screenHorizontal: Dp = 20.dp,
    val screenVertical: Dp = 16.dp,
    val sectionGap: Dp = 20.dp,
    val maxContentWidth: Dp = 680.dp,
    val minTouchTarget: Dp = 48.dp
)

object PureScaleRadii {
    val xs: Dp = 8.dp
    val sm: Dp = 12.dp
    val md: Dp = 16.dp
    val lg: Dp = 20.dp
    val xl: Dp = 22.dp
    val choiceInner: Dp = 10.dp
    val choiceOuter: Dp = 24.dp
    val sheetTop: Dp = 28.dp

    val Pill = RoundedCornerShape(percent = 50)
    val Card = RoundedCornerShape(20.dp)
    val Banner = RoundedCornerShape(16.dp)
    val Metric = RoundedCornerShape(18.dp)
    val SheetTop = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

    private val SegmentedSingleXl = RoundedCornerShape(xl)
    private val SegmentedFirstXl = RoundedCornerShape(topStart = xl, topEnd = xl, bottomStart = xs, bottomEnd = xs)
    private val SegmentedMiddleXl = RoundedCornerShape(xs)
    private val SegmentedLastXl = RoundedCornerShape(topStart = xs, topEnd = xs, bottomStart = xl, bottomEnd = xl)

    private val SegmentedSingleLg = RoundedCornerShape(lg)
    private val SegmentedFirstLg = RoundedCornerShape(topStart = lg, topEnd = lg, bottomStart = xs, bottomEnd = xs)
    private val SegmentedLastLg = RoundedCornerShape(topStart = xs, topEnd = xs, bottomStart = lg, bottomEnd = lg)

    fun segmentedItemShape(
        index: Int,
        count: Int,
        outer: Dp = xl,
        inner: Dp = xs
    ): RoundedCornerShape {
        val last = (count - 1).coerceAtLeast(0)
        val isFirst = index == 0
        val isLast = index >= last
        if (inner == xs && outer == xl) {
            return when {
                isFirst && isLast -> SegmentedSingleXl
                isFirst -> SegmentedFirstXl
                isLast -> SegmentedLastXl
                else -> SegmentedMiddleXl
            }
        }
        if (inner == xs && outer == lg) {
            return when {
                isFirst && isLast -> SegmentedSingleLg
                isFirst -> SegmentedFirstLg
                isLast -> SegmentedLastLg
                else -> SegmentedMiddleXl
            }
        }
        val top = if (isFirst) outer else inner
        val bottom = if (isLast) outer else inner
        return RoundedCornerShape(
            topStart = top,
            topEnd = top,
            bottomStart = bottom,
            bottomEnd = bottom
        )
    }

    fun horizontalChoiceShape(
        index: Int,
        count: Int,
        selected: Boolean,
        outer: Dp = choiceOuter,
        inner: Dp = choiceInner
    ): RoundedCornerShape {
        if (selected) return Pill
        val last = (count - 1).coerceAtLeast(0)
        val start = if (index == 0) outer else inner
        val end = if (index >= last) outer else inner
        return RoundedCornerShape(
            topStart = start,
            bottomStart = start,
            topEnd = end,
            bottomEnd = end
        )
    }
}

object PureScaleMotion {
    fun <T> fastSpatial(): SpringSpec<T> = spring(
        dampingRatio = 0.78f,
        stiffness = Spring.StiffnessMedium
    )

    fun <T> defaultSpatial(): SpringSpec<T> = spring(
        dampingRatio = 0.84f,
        stiffness = Spring.StiffnessMediumLow
    )

    fun <T> noBouncySpatial(): SpringSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
    )

    fun <T> slowEffects(): SpringSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessLow
    )

    val FastSpatialFloat: SpringSpec<Float> = fastSpatial()
    val DefaultSpatialFloat: SpringSpec<Float> = defaultSpatial()
    val FastSpatialDp: SpringSpec<Dp> = fastSpatial()
    val DefaultSpatialDp: SpringSpec<Dp> = defaultSpatial()
    val NoBouncyDp: SpringSpec<Dp> = noBouncySpatial()
    val SlowEffectsColor: SpringSpec<Color> = slowEffects()
    val FastEffectsColor: SpringSpec<Color> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMedium
    )
    val FastEffectsFloat: SpringSpec<Float> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMedium
    )
    val DefaultEffectsFloat: SpringSpec<Float> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
    )
}

val LocalPureScaleSpacing = staticCompositionLocalOf { PureScaleSpacing() }

object PureScaleDesign {
    val spacing: PureScaleSpacing
        @Composable
        @ReadOnlyComposable
        get() = LocalPureScaleSpacing.current
}
