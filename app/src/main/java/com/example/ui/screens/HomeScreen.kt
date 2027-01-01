package com.example.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.dsp.ModelCategory
import com.example.dsp.ModelSpec
import com.example.ui.components.ScallopedCookieBadge
import com.example.ui.design.DesignGuards
import com.example.ui.design.PureScaleCircleIconButton
import com.example.ui.design.PureScaleDesign
import com.example.ui.design.PureScaleRadii
import com.example.ui.design.PureScaleScreenContainer
import com.example.ui.design.PureScaleSymbol
import com.example.ui.design.PureScaleSymbols
import com.example.ui.theme.MonoFontFamily

@Composable
fun FirstOpeningOverlay(modifier: Modifier = Modifier) {
    PureScaleScreenContainer(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(PureScaleDesign.spacing.xxl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            ScallopedCookieBadge(
                color = MaterialTheme.colorScheme.primary,
                size = 144.dp,
                lobes = 10,
                wobble = 0.08f,
                rotateSlowly = true
            ) {
                Box(
                    modifier = Modifier
                        .size(84.dp)
                        .clip(CircleShape),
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
            }
            Spacer(Modifier.height(PureScaleDesign.spacing.xxl))
            Text(
                text = stringResource(R.string.first_opening_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(PureScaleDesign.spacing.sm))
            Text(
                text = stringResource(R.string.first_opening_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
fun HomeScreen(
    models: List<ModelSpec>,
    onPickImages: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = PureScaleDesign.spacing
    val photoCount = remember(models) { models.count { it.category == ModelCategory.PHOTO } }
    val animeCount = remember(models) { models.count { it.category == ModelCategory.ANIME } }
    val mangaCount = remember(models) { models.count { it.category == ModelCategory.MANGA } }
    val iconShape = remember { RoundedCornerShape(12.dp) }

    PureScaleScreenContainer(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = spacing.screenHorizontal, vertical = spacing.screenVertical),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.md)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(iconShape),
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
                    Text(
                        text = stringResource(R.string.brand_wordmark),
                        style = MaterialTheme.typography.displaySmall.copy(
                            fontSize = 28.sp,
                            letterSpacing = (-0.3).sp,
                            fontWeight = FontWeight.ExtraBold
                        ),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
                PureScaleCircleIconButton(
                    symbol = PureScaleSymbols.SETTINGS,
                    contentDescription = stringResource(R.string.home_settings),
                    onClick = onOpenSettings,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    testTag = "home_settings_button"
                )
            }

            Spacer(Modifier.weight(1f))

            ScallopedCookieBadge(
                color = MaterialTheme.colorScheme.primary,
                size = 248.dp,
                lobes = 14,
                wobble = 0.055f,
                onClick = onPickImages,
                testTag = "home_pick_images_button"
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    PureScaleSymbol(
                        name = PureScaleSymbols.ADD_PHOTO,
                        contentDescription = stringResource(R.string.home_pick_images),
                        tint = MaterialTheme.colorScheme.onPrimary,
                        size = 48.dp
                    )
                    Spacer(Modifier.height(spacing.sm))
                    Text(
                        text = stringResource(R.string.home_pick_images),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.height(spacing.xxs))
                    Text(
                        text = stringResource(R.string.home_pick_subtitle, DesignGuards.MAX_BATCH_INPUTS),
                        fontFamily = MonoFontFamily,
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
                    )
                }
            }

            Spacer(Modifier.height(spacing.xl))

            Text(
                text = stringResource(R.string.home_tagline),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.weight(1f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.sm)
            ) {
                HomeCategoryTile(
                    symbol = PureScaleSymbols.PHOTO,
                    label = stringResource(R.string.category_photo),
                    modelCount = photoCount,
                    modifier = Modifier.weight(1f)
                )
                HomeCategoryTile(
                    symbol = PureScaleSymbols.DRAW,
                    label = stringResource(R.string.category_anime),
                    modelCount = animeCount,
                    modifier = Modifier.weight(1f)
                )
                HomeCategoryTile(
                    symbol = PureScaleSymbols.AUTO_STORIES,
                    label = stringResource(R.string.category_manga),
                    modelCount = mangaCount,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(spacing.md))
        }
    }
}

@Composable
private fun HomeCategoryTile(
    symbol: String,
    label: String,
    modelCount: Int,
    modifier: Modifier = Modifier
) {
    val spacing = PureScaleDesign.spacing
    Column(
        modifier = modifier
            .clip(PureScaleRadii.Card)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = spacing.md, vertical = spacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.xs)
    ) {
        PureScaleSymbol(
            name = symbol,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            size = 22.dp
        )
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (modelCount > 0) {
            Text(
                text = stringResource(R.string.home_category_models_count, modelCount),
                fontFamily = MonoFontFamily,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}
