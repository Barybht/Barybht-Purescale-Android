package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import com.example.R
import com.example.dsp.ModelSpec
import com.example.ui.PureScaleAppState
import com.example.ui.components.ExpressiveChoiceGroup
import com.example.ui.design.PureScaleCircleIconButton
import com.example.ui.design.PureScaleDesign
import com.example.ui.design.PureScaleInfoBanner
import com.example.ui.design.PureScaleMotion
import com.example.ui.design.PureScaleRadii
import com.example.ui.design.PureScaleScreenContainer
import com.example.ui.design.PureScaleSegmentedColumn
import com.example.ui.design.PureScaleStatusPill
import com.example.ui.design.PureScaleSymbol
import com.example.ui.design.PureScaleSymbols
import com.example.ui.design.PureScaleToggleRow
import com.example.ui.design.PureScaleTopBar
import com.example.ui.theme.MonoFontFamily
import kotlin.math.roundToInt

private enum class ModelsTab { BUILTIN, MORE }

@Composable
fun ModelsScreen(
    state: PureScaleAppState,
    onBack: () -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onDownloadClick: (ModelSpec) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDeleteModel: (ModelSpec) -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = PureScaleDesign.spacing
    val dspProfiles = remember(state.models) { state.models.filter { it.bundled } }
    val optionalPacks = remember(state.models) { state.models.filter { !it.bundled } }
    var selectedTab by remember { mutableStateOf(ModelsTab.BUILTIN) }

    PureScaleScreenContainer(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.screenHorizontal, vertical = spacing.screenVertical),
            verticalArrangement = Arrangement.spacedBy(spacing.sectionGap)
        ) {
            PureScaleTopBar(
                title = stringResource(R.string.models_title),
                onBack = onBack,
                backTestTag = "models_back_button"
            )

            PureScaleInfoBanner(
                title = stringResource(
                    if (state.isNcnnLinked) R.string.models_banner_title else R.string.models_banner_title_basic
                ),
                text = stringResource(
                    if (state.isNcnnLinked) R.string.models_ncnn_summary else R.string.models_puredsp_summary
                ),
                shape = PureScaleRadii.Card
            )

            PureScaleToggleRow(
                title = stringResource(R.string.models_wifi_only),
                checked = state.settings.wifiOnlyDownloads,
                onCheckedChange = onWifiOnlyChange,
                shape = PureScaleRadii.segmentedItemShape(index = 0, count = 1)
            )

            ExpressiveChoiceGroup(
                options = ModelsTab.entries,
                selected = selectedTab,
                labelOf = { tab ->
                    when (tab) {
                        ModelsTab.BUILTIN -> stringResource(R.string.models_tab_builtin, dspProfiles.size)
                        ModelsTab.MORE -> stringResource(R.string.models_tab_more, optionalPacks.size)
                    }
                },
                testTagOf = { "models_tab_${it.name.lowercase()}" },
                onSelect = { selectedTab = it }
            )

            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = {
                    fadeIn(PureScaleMotion.FastEffectsFloat) togetherWith fadeOut(PureScaleMotion.FastEffectsFloat)
                },
                label = "models_tab_content"
            ) { tab ->
                if (tab == ModelsTab.BUILTIN) {
                    PureScaleSegmentedColumn {
                    dspProfiles.forEachIndexed { idx, model ->
                        key(model.id) {
                            val ready = model.id in state.availableModelIds
                            val formattedSize = remember(model.sizeMb) {
                                when {
                                    model.sizeMb % 1f == 0f -> model.sizeMb.toInt().toString()
                                    (model.sizeMb * 10f) % 1f == 0f -> String.format(Locale.US, "%.1f", model.sizeMb)
                                    else -> String.format(Locale.US, "%.2f", model.sizeMb)
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(PureScaleRadii.segmentedItemShape(index = idx, count = dspProfiles.size))
                                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                    .padding(horizontal = spacing.lg, vertical = spacing.lg),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = model.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.models_bundled_subtitle,
                                            stringResource(model.category.labelRes),
                                            model.description,
                                            formattedSize,
                                            model.license
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.width(spacing.sm))
                                if (ready && state.isNcnnLinked && model.networkScale > 0) {
                                    PureScaleStatusPill(
                                        text = stringResource(R.string.models_bundled_scale, model.networkScale),
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        monospace = true,
                                        fontWeight = FontWeight.Bold,
                                        horizontalPadding = 8.dp,
                                        verticalPadding = 3.dp
                                    )
                                } else {
                                    Text(
                                        text = stringResource(
                                            if (ready) R.string.models_stored else R.string.models_dsp_profile
                                        ),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                PureScaleSegmentedColumn {
                    optionalPacks.forEachIndexed { idx, model ->
                        key(model.id) {
                            val installed = model.id in state.installedWeightIds
                            val dlProgress = state.downloadingModels[model.id]
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(PureScaleRadii.segmentedItemShape(index = idx, count = optionalPacks.size))
                                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                    .padding(horizontal = spacing.lg, vertical = spacing.md)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                                        ) {
                                            Text(
                                                text = model.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            if (model.networkScale > 0) {
                                                PureScaleStatusPill(
                                                    text = stringResource(R.string.models_bundled_scale, model.networkScale),
                                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    monospace = true,
                                                    fontWeight = FontWeight.Bold,
                                                    horizontalPadding = 6.dp,
                                                    verticalPadding = 2.dp
                                                )
                                            }
                                        }
                                        val sub = stringResource(
                                            if (model.nonCommercial) R.string.models_downloadable_sub_nc else R.string.models_downloadable_sub,
                                            stringResource(model.category.labelRes),
                                            model.description,
                                            model.license
                                        )
                                        Text(
                                            text = sub,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Spacer(Modifier.width(spacing.sm))
                                    Text(
                                        text = when {
                                            dlProgress != null -> stringResource(
                                                R.string.model_download_pct,
                                                (dlProgress * 100f).roundToInt()
                                            )
                                            installed -> stringResource(R.string.models_downloaded)
                                            else -> stringResource(R.string.model_size_mb, model.sizeMb.toInt())
                                        },
                                        fontFamily = MonoFontFamily,
                                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.width(spacing.md))
                                    when {
                                        dlProgress != null -> {
                                            Surface(
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.errorContainer,
                                                modifier = Modifier
                                                    .size(spacing.minTouchTarget)
                                                    .clip(CircleShape)
                                                    .clickable(role = Role.Button) { onCancelDownload(model.id) }
                                                    .testTag("cancel_pack_${model.id}")
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    PureScaleSymbol(
                                                        name = PureScaleSymbols.CLOSE,
                                                        contentDescription = stringResource(R.string.models_cancel_download_cd, model.name),
                                                        tint = MaterialTheme.colorScheme.onErrorContainer,
                                                        size = 20.dp
                                                    )
                                                }
                                            }
                                        }
                                        installed -> {
                                            PureScaleCircleIconButton(
                                                symbol = PureScaleSymbols.DELETE,
                                                contentDescription = stringResource(R.string.models_remove_cd, model.name),
                                                onClick = { onDeleteModel(model) },
                                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                                testTag = "delete_pack_${model.id}"
                                            )
                                        }
                                        else -> {
                                            PureScaleCircleIconButton(
                                                symbol = PureScaleSymbols.DOWNLOAD,
                                                contentDescription = stringResource(R.string.models_download_cd, model.name),
                                                onClick = { onDownloadClick(model) },
                                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                                testTag = "download_pack_${model.id}"
                                            )
                                        }
                                    }
                                }
                                AnimatedVisibility(
                                    visible = dlProgress != null,
                                    enter = expandVertically(PureScaleMotion.noBouncySpatial()) + fadeIn(),
                                    exit = shrinkVertically(PureScaleMotion.noBouncySpatial()) + fadeOut()
                                ) {
                                    val animatedDl = animateFloatAsState(
                                        targetValue = (dlProgress ?: 0f).coerceIn(0f, 1f),
                                        animationSpec = PureScaleMotion.FastSpatialFloat,
                                        label = "model_dl_bar"
                                    )
                                    Column {
                                        Spacer(Modifier.height(spacing.sm))
                                        LinearProgressIndicator(
                                            progress = { animatedDl.value },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(4.dp)
                                                .clip(PureScaleRadii.Pill)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }

            Spacer(Modifier.height(spacing.lg))
        }
    }
}
