package com.example.ui.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.MonoFontFamily

/**
 * Responsive centered wrapper that preserves edge-to-edge fluidity on phones
 * while preventing stretched rows on tablets and foldables.
 */
@Composable
fun PureScaleScreenContainer(
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.TopCenter,
    content: @Composable () -> Unit
) {
    val maxWidth = PureScaleDesign.spacing.maxContentWidth
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = contentAlignment
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = maxWidth)
        ) {
            content()
        }
    }
}

@Composable
fun PureScaleTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    backTestTag: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            IconButton(
                onClick = onBack,
                modifier = if (backTestTag != null) Modifier.testTag(backTestTag) else Modifier
            ) {
                PureScaleSymbol(
                    name = PureScaleSymbols.ARROW_BACK,
                    contentDescription = stringResource(R.string.action_back),
                    tint = MaterialTheme.colorScheme.onBackground,
                    autoMirror = true
                )
            }
            Spacer(Modifier.width(PureScaleDesign.spacing.xs))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        if (trailing != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(PureScaleDesign.spacing.xs),
                content = trailing
            )
        }
    }
}

@Composable
fun PureScaleCircleIconButton(
    symbol: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    symbolFilled: Boolean = false,
    autoMirror: Boolean = false,
    shadowElevation: Dp = 0.dp,
    border: BorderStroke? = null,
    testTag: String? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale = animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = PureScaleMotion.FastSpatialFloat,
        label = "circle_btn_scale"
    )

    Surface(
        shape = CircleShape,
        color = containerColor,
        shadowElevation = shadowElevation,
        border = border,
        modifier = modifier
            .size(PureScaleDesign.spacing.minTouchTarget)
            .graphicsLayer {
                val s = scale.value
                scaleX = s
                scaleY = s
            }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(),
                    role = Role.Button,
                    onClick = onClick
                )
                .semantics { this.contentDescription = contentDescription }
                .let { if (testTag != null) it.testTag(testTag) else it }
        ) {
            PureScaleSymbol(
                name = symbol,
                contentDescription = null,
                tint = contentColor,
                filled = symbolFilled,
                autoMirror = autoMirror
            )
        }
    }
}

@Composable
fun PureScaleSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    meta: String? = null,
    metaMonospace: Boolean = false,
    metaColor: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = PureScaleDesign.spacing.xs),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (meta != null) {
            Spacer(Modifier.width(PureScaleDesign.spacing.sm))
            Text(
                text = meta,
                fontFamily = if (metaMonospace) MonoFontFamily else null,
                style = if (metaMonospace) {
                    MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
                } else {
                    MaterialTheme.typography.labelSmall
                },
                color = metaColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun PureScaleSegmentedColumn(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(PureScaleDesign.spacing.xxs),
        content = content
    )
}

@Composable
fun PureScaleToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    symbol: String? = null,
    symbolFilled: Boolean = false,
    subtitle: String? = null,
    enabled: Boolean = true,
    shape: Shape = PureScaleRadii.Card,
    testTag: String? = null
) {
    val contentAlpha = animateFloatAsState(
        targetValue = if (enabled) 1f else 0.48f,
        animationSpec = PureScaleMotion.FastSpatialFloat,
        label = "toggle_alpha"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .let { if (testTag != null) it.testTag(testTag) else it }
            .padding(
                horizontal = PureScaleDesign.spacing.lg,
                vertical = PureScaleDesign.spacing.md
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .graphicsLayer { alpha = contentAlpha.value },
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (symbol != null) {
                PureScaleSymbol(
                    name = symbol,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    size = 22.dp,
                    filled = symbolFilled
                )
                Spacer(Modifier.width(PureScaleDesign.spacing.md))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Spacer(Modifier.width(PureScaleDesign.spacing.sm))
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary
            )
        )
    }
}

@Composable
fun PureScaleNavRow(
    symbol: String,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    symbolFilled: Boolean = false,
    subtitle: String? = null,
    trailingText: String? = null,
    shape: Shape = PureScaleRadii.Card,
    testTag: String? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = PureScaleDesign.spacing.minTouchTarget)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(onClick = onClick)
            .let { if (testTag != null) it.testTag(testTag) else it }
            .padding(
                horizontal = PureScaleDesign.spacing.lg,
                vertical = PureScaleDesign.spacing.lg
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PureScaleSymbol(
            name = symbol,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            size = 22.dp,
            filled = symbolFilled
        )
        Spacer(Modifier.width(PureScaleDesign.spacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (trailingText != null) {
            Spacer(Modifier.width(PureScaleDesign.spacing.sm))
            Text(
                text = trailingText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = PureScaleDesign.spacing.xs)
            )
        }
        PureScaleSymbol(
            name = PureScaleSymbols.KEYBOARD_ARROW_RIGHT,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            autoMirror = true
        )
    }
}

@Composable
fun PureScaleInfoBanner(
    text: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    borderColor: Color? = null,
    shape: Shape = PureScaleRadii.Banner
) {
    val borderMod = if (borderColor != null) {
        Modifier.border(BorderStroke(1.dp, borderColor), shape)
    } else {
        Modifier
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(containerColor)
            .then(borderMod)
            .padding(horizontal = PureScaleDesign.spacing.lg, vertical = PureScaleDesign.spacing.md),
        verticalArrangement = Arrangement.spacedBy(PureScaleDesign.spacing.xs)
    ) {
        if (title != null) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = contentColor
        )
    }
}

@Composable
fun PureScaleStatusPill(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    monospace: Boolean = false,
    shadowElevation: Dp = 0.dp,
    border: BorderStroke? = null,
    fontWeight: FontWeight = FontWeight.Medium,
    horizontalPadding: Dp = 12.dp,
    verticalPadding: Dp = 6.dp
) {
    Surface(
        shape = PureScaleRadii.Pill,
        color = containerColor,
        shadowElevation = shadowElevation,
        border = border,
        modifier = modifier
    ) {
        Text(
            text = text,
            fontFamily = if (monospace) MonoFontFamily else null,
            style = if (monospace) {
                MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
            } else {
                MaterialTheme.typography.labelLarge
            },
            fontWeight = fontWeight,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = horizontalPadding, vertical = verticalPadding)
        )
    }
}

@Composable
fun PureScalePrimaryActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
    height: Dp = 60.dp,
    containerColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
    testTag: String? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale = animateFloatAsState(
        targetValue = if (pressed && enabled) 0.98f else 1f,
        animationSpec = PureScaleMotion.FastSpatialFloat,
        label = "primary_cta_scale"
    )

    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        shape = PureScaleRadii.Pill,
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor
        ),
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .graphicsLayer {
                val s = scale.value
                scaleX = s
                scaleY = s
            }
            .let { if (testTag != null) it.testTag(testTag) else it }
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    fontFamily = MonoFontFamily,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = contentColor.copy(alpha = 0.86f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
