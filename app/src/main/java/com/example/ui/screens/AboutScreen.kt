package com.example.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.design.PureScaleDesign
import com.example.ui.design.PureScaleRadii
import com.example.ui.design.PureScaleScreenContainer
import com.example.ui.design.PureScaleSectionHeader
import com.example.ui.design.PureScaleSegmentedColumn
import com.example.ui.design.PureScaleTopBar

private data class CreditEntry(@StringRes val titleRes: Int, @StringRes val subtitleRes: Int)

private val EngineCredits = listOf(
    CreditEntry(R.string.about_engine_ncnn_title, R.string.about_engine_ncnn_sub),
    CreditEntry(R.string.about_engine_dsp_title, R.string.about_engine_dsp_sub),
    CreditEntry(R.string.about_engine_diag_title, R.string.about_engine_diag_sub)
)

private val ModelCredits = listOf(
    CreditEntry(R.string.about_model_compact_title, R.string.about_model_compact_sub),
    CreditEntry(R.string.about_model_esrgan_title, R.string.about_model_esrgan_sub),
    CreditEntry(R.string.about_model_cugan_title, R.string.about_model_cugan_sub),
    CreditEntry(R.string.about_model_clear_title, R.string.about_model_clear_sub),
    CreditEntry(R.string.about_model_sharp_title, R.string.about_model_sharp_sub),
    CreditEntry(R.string.about_model_manga_title, R.string.about_model_manga_sub)
)

private val LibraryCredits = listOf(
    CreditEntry(R.string.about_lib_ncnn_title, R.string.about_lib_ncnn_sub),
    CreditEntry(R.string.about_lib_androidx_title, R.string.about_lib_androidx_sub)
)

@Composable
fun AboutScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = PureScaleDesign.spacing
    PureScaleScreenContainer(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.screenHorizontal, vertical = spacing.screenVertical),
            verticalArrangement = Arrangement.spacedBy(spacing.sectionGap)
        ) {
            PureScaleTopBar(
                title = stringResource(R.string.about_title),
                onBack = onBack,
                backTestTag = "about_back_button"
            )

            Row(
                modifier = Modifier.padding(horizontal = spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.md)
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_launcher_background),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize()
                    )
                    Image(
                        painter = painterResource(R.drawable.ic_launcher_foreground),
                        contentDescription = stringResource(R.string.app_name),
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = 1.10f
                                scaleY = 1.10f
                            }
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.brand_wordmark),
                        style = MaterialTheme.typography.displaySmall.copy(
                            fontSize = 30.sp,
                            letterSpacing = (-0.3).sp,
                            fontWeight = FontWeight.ExtraBold
                        ),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = stringResource(R.string.about_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                PureScaleSectionHeader(title = stringResource(R.string.about_section_engine))
                CreditGroup(EngineCredits)
            }

            Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                PureScaleSectionHeader(title = stringResource(R.string.about_section_models))
                CreditGroup(ModelCredits)
            }

            Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                PureScaleSectionHeader(title = stringResource(R.string.about_section_libraries))
                CreditGroup(LibraryCredits)
            }

            Spacer(Modifier.height(spacing.lg))
        }
    }
}

@Composable
private fun CreditGroup(entries: List<CreditEntry>) {
    PureScaleSegmentedColumn {
        entries.forEachIndexed { idx, entry ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(PureScaleRadii.segmentedItemShape(index = idx, count = entries.size))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = PureScaleDesign.spacing.lg, vertical = PureScaleDesign.spacing.md),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = stringResource(entry.titleRes),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(entry.subtitleRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
