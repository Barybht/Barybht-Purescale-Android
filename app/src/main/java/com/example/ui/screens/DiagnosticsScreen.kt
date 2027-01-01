package com.example.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.dsp.SemanticCoverage
import com.example.ui.PureScaleAppState
import com.example.ui.components.PyramidEnergyCard
import com.example.ui.components.RgbHistogramCard
import com.example.ui.design.PureScaleDesign
import com.example.ui.design.PureScaleInfoBanner
import com.example.ui.design.PureScaleRadii
import com.example.ui.design.PureScaleScreenContainer
import com.example.ui.design.PureScaleStatusPill
import com.example.ui.design.PureScaleSymbol
import com.example.ui.design.PureScaleSymbols
import com.example.ui.design.PureScaleTopBar
import com.example.ui.theme.MonoFontFamily

@Composable
fun DiagnosticsScreen(
    state: PureScaleAppState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = PureScaleDesign.spacing
    val before = state.beforeDiagnostics
    val after = state.afterDiagnostics ?: before

    PureScaleScreenContainer(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.screenHorizontal, vertical = spacing.screenVertical),
            verticalArrangement = Arrangement.spacedBy(spacing.md)
        ) {
            PureScaleTopBar(
                title = stringResource(R.string.diagnostics_title),
                subtitle = state.engineSummary,
                onBack = onBack,
                backTestTag = "diagnostics_back_button",
                trailing = {
                    if (state.previewRenderMs > 0L) {
                        PureScaleStatusPill(
                            text = stringResource(R.string.diagnostics_render_ms, state.previewRenderMs),
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            monospace = true,
                            horizontalPadding = 10.dp,
                            verticalPadding = 5.dp
                        )
                    }
                }
            )

            val hasSeparateAfter = state.afterDiagnostics != null
            if (before != null && after != null) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
                    val noiseOk = after.waveletNoiseSigma < 6.5f
                    val noiseVal = stringResource(R.string.diagnostics_metric_decimal, after.waveletNoiseSigma)
                    val noisePrev = stringResource(R.string.diagnostics_metric_decimal, before.waveletNoiseSigma)
                    DiagnosticMetricCard(
                        title = stringResource(R.string.diagnostics_metric_noise),
                        subtitle = stringResource(R.string.diagnostics_metric_noise_sub),
                        value = noiseVal,
                        beforeValue = noisePrev.takeIf { hasSeparateAfter && it != noiseVal },
                        badge = stringResource(noiseBadgeRes(after.waveletNoiseSigma)),
                        accent = if (noiseOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        badgeContainer = if (noiseOk) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                        badgeContent = if (noiseOk) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                        symbol = PureScaleSymbols.GRAIN,
                        modifier = Modifier.weight(1f)
                    )
                    val blurOk = after.laplacianBlurIndex > 240f
                    val sharpVal = stringResource(R.string.diagnostics_metric_integer, after.laplacianBlurIndex)
                    val sharpPrev = stringResource(R.string.diagnostics_metric_integer, before.laplacianBlurIndex)
                    DiagnosticMetricCard(
                        title = stringResource(R.string.diagnostics_metric_sharpness),
                        subtitle = stringResource(R.string.diagnostics_metric_sharpness_sub),
                        value = sharpVal,
                        beforeValue = sharpPrev.takeIf { hasSeparateAfter && it != sharpVal },
                        badge = stringResource(blurBadgeRes(after.laplacianBlurIndex)),
                        accent = if (blurOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                        badgeContainer = if (blurOk) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.tertiaryContainer,
                        badgeContent = if (blurOk) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onTertiaryContainer,
                        symbol = PureScaleSymbols.BLUR_ON,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
                    val entropyOk = after.shannonEntropyBits >= 6.8f
                    val entropyVal = stringResource(R.string.diagnostics_metric_entropy_val, after.shannonEntropyBits)
                    val entropyBeforeNum = stringResource(R.string.diagnostics_metric_decimal, before.shannonEntropyBits)
                    val entropyAfterNum = stringResource(R.string.diagnostics_metric_decimal, after.shannonEntropyBits)
                    DiagnosticMetricCard(
                        title = stringResource(R.string.diagnostics_metric_entropy),
                        subtitle = stringResource(R.string.diagnostics_metric_entropy_sub),
                        value = entropyVal,
                        beforeValue = entropyBeforeNum.takeIf { hasSeparateAfter && it != entropyAfterNum },
                        badge = stringResource(entropyBadgeRes(after.shannonEntropyBits)),
                        accent = if (entropyOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                        badgeContainer = if (entropyOk) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.tertiaryContainer,
                        badgeContent = if (entropyOk) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onTertiaryContainer,
                        symbol = PureScaleSymbols.EQUALIZER,
                        modifier = Modifier.weight(1f)
                    )
                    val hazeOk = after.veilingIndex < 38f
                    val hazeVal = stringResource(R.string.diagnostics_metric_percent, after.veilingIndex)
                    val hazePrev = stringResource(R.string.diagnostics_metric_percent, before.veilingIndex)
                    DiagnosticMetricCard(
                        title = stringResource(R.string.diagnostics_metric_veiling),
                        subtitle = stringResource(R.string.diagnostics_metric_veiling_sub),
                        value = hazeVal,
                        beforeValue = hazePrev.takeIf { hasSeparateAfter && it != hazeVal },
                        badge = stringResource(hazeBadgeRes(after.veilingIndex)),
                        accent = if (hazeOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                        badgeContainer = if (hazeOk) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.tertiaryContainer,
                        badgeContent = if (hazeOk) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onTertiaryContainer,
                        symbol = PureScaleSymbols.MIST,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(PureScaleRadii.Metric)
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(spacing.lg),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        PureScaleSymbol(
                            name = PureScaleSymbols.WB_INCANDESCENT,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                        Spacer(Modifier.width(spacing.md))
                        Column {
                            Text(
                                text = stringResource(R.string.diagnostics_illuminant_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = stringResource(
                                    R.string.diagnostics_illuminant_rgb,
                                    after.illuminantR,
                                    after.illuminantG,
                                    after.illuminantB
                                ),
                                fontFamily = MonoFontFamily,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.width(spacing.sm))
                    Text(
                        text = stringResource(R.string.diagnostics_illuminant_kelvin, after.illuminantKelvin),
                        fontFamily = MonoFontFamily,
                        style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.tertiary,
                        fontWeight = FontWeight.Bold
                    )
                }

                RgbHistogramCard(
                    diagnostics = after,
                    label = stringResource(
                        if (hasSeparateAfter) R.string.diagnostics_histogram_output else R.string.diagnostics_histogram_input
                    )
                )
                PyramidEnergyCard(energy = after.pyramidEnergy)
                SemanticCoverageRow(coverage = after.semanticCoverage)
            } else {
                PureScaleInfoBanner(
                    text = stringResource(R.string.diagnostics_empty),
                    shape = PureScaleRadii.Card
                )
            }
            Spacer(Modifier.height(spacing.md))
        }
    }
}

@StringRes
private fun noiseBadgeRes(sigma: Float): Int = when {
    sigma < 3.2f -> R.string.badge_clean
    sigma < 6.8f -> R.string.badge_low
    sigma < 11.5f -> R.string.badge_mod
    else -> R.string.badge_high
}

@StringRes
private fun blurBadgeRes(index: Float): Int = when {
    index >= 480f -> R.string.badge_sharp
    index >= 220f -> R.string.badge_mid
    else -> R.string.badge_soft
}

@StringRes
private fun hazeBadgeRes(veiling: Float): Int = when {
    veiling < 24f -> R.string.badge_clear
    veiling < 46f -> R.string.badge_light
    else -> R.string.badge_hazy
}

@StringRes
private fun entropyBadgeRes(bits: Float): Int = when {
    bits >= 6.8f -> R.string.badge_rich
    bits >= 5.2f -> R.string.badge_mid
    else -> R.string.badge_low
}

@Composable
private fun DiagnosticMetricCard(
    title: String,
    subtitle: String,
    value: String,
    beforeValue: String?,
    badge: String,
    accent: Color,
    badgeContainer: Color,
    badgeContent: Color,
    symbol: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(PureScaleRadii.Metric)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(PureScaleDesign.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(PureScaleDesign.spacing.sm)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            PureScaleSymbol(name = symbol, contentDescription = null, tint = accent, size = 18.dp)
            PureScaleStatusPill(
                text = badge,
                containerColor = badgeContainer,
                contentColor = badgeContent,
                monospace = true,
                fontWeight = FontWeight.Bold,
                horizontalPadding = PureScaleDesign.spacing.sm,
                verticalPadding = 2.dp
            )
        }
        Text(
            text = value,
            fontFamily = MonoFontFamily,
            style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        Column {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Text(
                text = if (beforeValue != null) {
                    stringResource(R.string.diagnostics_sub_delta, subtitle, beforeValue)
                } else {
                    subtitle
                },
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SemanticCoverageRow(coverage: SemanticCoverage) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(PureScaleRadii.Metric)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(PureScaleDesign.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(PureScaleDesign.spacing.sm)
    ) {
        Text(
            text = stringResource(R.string.diagnostics_semantic_cues),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PureScaleDesign.spacing.sm)) {
            CueChip(
                label = stringResource(R.string.cue_sky),
                pct = coverage.skyPercent,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f)
            )
            CueChip(
                label = stringResource(R.string.cue_foliage),
                pct = coverage.foliagePercent,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f)
            )
            CueChip(
                label = stringResource(R.string.cue_edges),
                pct = coverage.edgePercent,
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun CueChip(
    label: String,
    pct: Float,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(PureScaleRadii.sm))
            .background(containerColor)
            .padding(horizontal = PureScaleDesign.spacing.md, vertical = PureScaleDesign.spacing.sm)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = contentColor, fontWeight = FontWeight.Bold)
        Text(
            text = stringResource(R.string.cue_pct, pct),
            fontFamily = MonoFontFamily,
            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
            color = contentColor,
            fontWeight = FontWeight.Bold
        )
    }
}
