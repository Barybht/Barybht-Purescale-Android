package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.dsp.PyramidEnergy
import com.example.dsp.SignalDiagnostics
import com.example.ui.design.DesignGuards
import com.example.ui.design.PureScaleDesign
import com.example.ui.design.PureScaleMotion
import com.example.ui.design.PureScaleRadii
import com.example.ui.theme.HistogramBlue
import com.example.ui.theme.HistogramGreen
import com.example.ui.theme.HistogramRed
import kotlin.math.roundToInt

@Composable
fun RgbHistogramCard(
    diagnostics: SignalDiagnostics,
    label: String,
    modifier: Modifier = Modifier
) {
    val plotBg = MaterialTheme.colorScheme.surfaceContainerLowest
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    val lumaColor = MaterialTheme.colorScheme.onSurface

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(PureScaleRadii.Banner)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(PureScaleDesign.spacing.lg)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(horizontalArrangement = Arrangement.spacedBy(PureScaleDesign.spacing.sm)) {
                HistogramLegendDot(stringResource(R.string.chart_histogram_r), HistogramRed)
                HistogramLegendDot(stringResource(R.string.chart_histogram_g), HistogramGreen)
                HistogramLegendDot(stringResource(R.string.chart_histogram_b), HistogramBlue)
                HistogramLegendDot(stringResource(R.string.chart_histogram_y), lumaColor)
            }
        }
        Spacer(Modifier.height(PureScaleDesign.spacing.md))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(124.dp)
                .clip(RoundedCornerShape(PureScaleRadii.sm))
                .background(plotBg)
                .padding(PureScaleDesign.spacing.sm)
        ) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(108.dp)
                    .drawWithCache {
                        val rStrokePath = Path()
                        val rFillPath = Path()
                        val gStrokePath = Path()
                        val gFillPath = Path()
                        val bStrokePath = Path()
                        val bFillPath = Path()
                        val lStrokePath = Path()
                        val lFillPath = Path()

                        buildChannelPaths(diagnostics.histogramR, size.width, size.height, rStrokePath, rFillPath)
                        buildChannelPaths(diagnostics.histogramG, size.width, size.height, gStrokePath, gFillPath)
                        buildChannelPaths(diagnostics.histogramB, size.width, size.height, bStrokePath, bFillPath)
                        buildChannelPaths(diagnostics.histogramL, size.width, size.height, lStrokePath, lFillPath)

                        val brushR = Brush.verticalGradient(listOf(HistogramRed.copy(alpha = 0.16f), Color.Transparent))
                        val brushG = Brush.verticalGradient(listOf(HistogramGreen.copy(alpha = 0.16f), Color.Transparent))
                        val brushB = Brush.verticalGradient(listOf(HistogramBlue.copy(alpha = 0.16f), Color.Transparent))
                        val brushL = Brush.verticalGradient(listOf(lumaColor.copy(alpha = 0.08f), Color.Transparent))

                        val rgbStrokeColorR = HistogramRed.copy(alpha = 0.88f)
                        val rgbStrokeColorG = HistogramGreen.copy(alpha = 0.88f)
                        val rgbStrokeColorB = HistogramBlue.copy(alpha = 0.88f)
                        val lumaStrokeColor = lumaColor.copy(alpha = 0.88f)
                        val rgbStroke = Stroke(width = 1.6f)
                        val lumaStroke = Stroke(width = 2.2f)

                        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                        val dashedGridColor = gridColor.copy(alpha = 0.55f)

                        onDrawBehind {
                            for (i in 1..3) {
                                val x = size.width * (i / 4f)
                                drawLine(
                                    color = dashedGridColor,
                                    start = Offset(x, 0f),
                                    end = Offset(x, size.height),
                                    strokeWidth = 1f
                                )
                            }
                            for (i in 1..3) {
                                val y = size.height * (i / 4f)
                                drawLine(
                                    color = dashedGridColor,
                                    start = Offset(0f, y),
                                    end = Offset(size.width, y),
                                    strokeWidth = 1f,
                                    pathEffect = dashEffect
                                )
                            }

                            if (diagnostics.histogramR.size >= 2) {
                                drawPath(rFillPath, brush = brushR)
                                drawPath(rStrokePath, color = rgbStrokeColorR, style = rgbStroke)
                            }
                            if (diagnostics.histogramG.size >= 2) {
                                drawPath(gFillPath, brush = brushG)
                                drawPath(gStrokePath, color = rgbStrokeColorG, style = rgbStroke)
                            }
                            if (diagnostics.histogramB.size >= 2) {
                                drawPath(bFillPath, brush = brushB)
                                drawPath(bStrokePath, color = rgbStrokeColorB, style = rgbStroke)
                            }
                            if (diagnostics.histogramL.size >= 2) {
                                drawPath(lFillPath, brush = brushL)
                                drawPath(lStrokePath, color = lumaStrokeColor, style = lumaStroke)
                            }
                        }
                    }
            )
        }
        Spacer(Modifier.height(PureScaleDesign.spacing.sm))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.chart_shadow_crush, diagnostics.shadowCrushPercent),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = stringResource(R.string.chart_mean_luma, diagnostics.meanLuma),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = stringResource(R.string.chart_highlight_clip, diagnostics.highlightClipPercent),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = if (diagnostics.highlightClipPercent > 4f) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
    }
}

private fun buildChannelPaths(
    bins: List<Float>,
    width: Float,
    height: Float,
    strokePath: Path,
    fillPath: Path
) {
    if (bins.size < 2) return
    val stepX = width / (bins.size - 1).toFloat()
    strokePath.rewind()
    fillPath.rewind()

    fillPath.moveTo(0f, height)
    bins.forEachIndexed { idx, value ->
        val x = idx * stepX
        val y = height * (1f - DesignGuards.clampNormalized(value))
        if (idx == 0) {
            strokePath.moveTo(x, y)
            fillPath.lineTo(x, y)
        } else {
            strokePath.lineTo(x, y)
            fillPath.lineTo(x, y)
        }
    }
    fillPath.lineTo(width, height)
    fillPath.close()
}

@Composable
private fun HistogramLegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun PyramidEnergyCard(
    energy: PyramidEnergy,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(PureScaleRadii.Banner)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(PureScaleDesign.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(PureScaleDesign.spacing.md)
    ) {
        Text(
            text = stringResource(R.string.chart_pyramid_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        OctaveBar(stringResource(R.string.chart_octave_l0), energy.l0Noise, MaterialTheme.colorScheme.primary)
        OctaveBar(stringResource(R.string.chart_octave_l1), energy.l1MicroTexture, MaterialTheme.colorScheme.secondary)
        OctaveBar(stringResource(R.string.chart_octave_l2), energy.l2Structure, MaterialTheme.colorScheme.tertiary)
        OctaveBar(stringResource(R.string.chart_octave_g3), energy.g3Base, MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun OctaveBar(label: String, fraction: Float, accent: Color) {
    val clamped = DesignGuards.clampNormalized(fraction)
    val animatedFraction = animateFloatAsState(
        targetValue = clamped.coerceAtLeast(0.03f),
        animationSpec = PureScaleMotion.DefaultSpatialFloat,
        label = "octave_bar_fill"
    )
    Column(verticalArrangement = Arrangement.spacedBy(PureScaleDesign.spacing.xs)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = stringResource(R.string.model_download_pct, (clamped * 100f).roundToInt()),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = accent
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(PureScaleRadii.Pill)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
        ) {
            // Animate scaleX in the draw layer to avoid per-frame relayout.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        scaleX = animatedFraction.value
                    }
                    .clip(PureScaleRadii.Pill)
                    .background(accent)
            )
        }
    }
}
