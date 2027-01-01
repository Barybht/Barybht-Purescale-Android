package com.example.ui.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.R

@OptIn(ExperimentalTextApi::class)
private val MaterialSymbolsOutlinedRegular = FontFamily(
    Font(
        resId = R.font.material_symbols_outlined,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(
            FontVariation.Setting("FILL", 0f),
            FontVariation.weight(400),
            FontVariation.Setting("GRAD", 0f),
            FontVariation.Setting("opsz", 24f)
        )
    )
)

@OptIn(ExperimentalTextApi::class)
private val MaterialSymbolsOutlinedFilled = FontFamily(
    Font(
        resId = R.font.material_symbols_outlined,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(
            FontVariation.Setting("FILL", 1f),
            FontVariation.weight(400),
            FontVariation.Setting("GRAD", 0f),
            FontVariation.Setting("opsz", 24f)
        )
    )
)

/**
 * Verified ligature names bundled in R.font.material_symbols_outlined.
 */
object PureScaleSymbols {
    const val ADD = "add"
    const val ADD_PHOTO = "add_photo_alternate"
    const val ARROW_BACK = "arrow_back"
    const val AUTO_STORIES = "auto_stories"
    const val BATTERY_PROFILE = "battery_profile"
    const val BLUR_ON = "blur_on"
    const val BRIGHTNESS_HIGH = "brightness_high"
    const val CHECK_CIRCLE = "check_circle"
    const val CLOSE = "close"
    const val COMPARE = "compare"
    const val CONTRAST = "contrast"
    const val DARK_MODE = "dark_mode"
    const val DEBLUR = "deblur"
    const val DELETE = "delete"
    const val DEPLOYED_CODE = "deployed_code"
    const val DOWNLOAD = "download"
    const val DRAW = "draw"
    const val EQUALIZER = "equalizer"
    const val ERROR = "error"
    const val EXPAND_MORE = "expand_more"
    const val FIT_SCREEN = "fit_screen"
    const val GRAIN = "grain"
    const val GRID_OFF = "grid_off"
    const val INFO = "info"
    const val KEYBOARD_ARROW_LEFT = "keyboard_arrow_left"
    const val KEYBOARD_ARROW_RIGHT = "keyboard_arrow_right"
    const val LAYERS = "layers"
    const val LIGHT_MODE = "light_mode"
    const val LOCATION_OFF = "location_off"
    const val MEMORY = "memory"
    const val MIST = "mist"
    const val MONITORING = "monitoring"
    const val PALETTE = "palette"
    const val PHOTO = "photo"
    const val SAVE = "save"
    const val SETTINGS = "settings"
    const val SHARE = "share"
    const val SPEED = "speed"
    const val TUNE = "tune"
    const val VERIFIED = "verified"
    const val WB_INCANDESCENT = "wb_incandescent"
    const val WIFI_OFF = "wifi_off"
}

/**
 * Renders a Material Symbols Outlined glyph from the bundled variable font.
 * Uses dp-to-sp conversion so icon bounds stay invariant under system font scaling,
 * and replaces ligature text semantics so TalkBack never reads raw glyph names.
 */
@Composable
fun PureScaleSymbol(
    name: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 24.dp,
    filled: Boolean = false,
    autoMirror: Boolean = false
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val fontSize = with(LocalDensity.current) { size.toSp() }
    val semanticsModifier = if (contentDescription != null) {
        modifier.clearAndSetSemantics {
            this.contentDescription = contentDescription
            this.role = Role.Image
        }
    } else {
        modifier.clearAndSetSemantics {}
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = semanticsModifier
            .size(size)
            .let {
                if (autoMirror && isRtl) it.graphicsLayer { scaleX = -1f } else it
            }
    ) {
        Text(
            text = name,
            color = tint,
            fontFamily = if (filled) MaterialSymbolsOutlinedFilled else MaterialSymbolsOutlinedRegular,
            fontSize = fontSize,
            lineHeight = fontSize,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
            style = TextStyle(
                fontFeatureSettings = "liga",
                platformStyle = PlatformTextStyle(includeFontPadding = false)
            )
        )
    }
}
