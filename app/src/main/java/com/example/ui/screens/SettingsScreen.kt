package com.example.ui.screens

import android.app.Activity
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.BuildConfig
import com.example.R
import com.example.data.BackendPreference
import com.example.data.SaveFormatPreference
import com.example.data.ThemePreference
import com.example.ui.PureScaleAppState
import com.example.ui.components.ExpressiveChoiceGroup
import com.example.ui.design.PureScaleDesign
import com.example.ui.design.PureScaleMotion
import com.example.ui.design.PureScaleNavRow
import com.example.ui.design.PureScaleRadii
import com.example.ui.design.PureScaleScreenContainer
import com.example.ui.design.PureScaleSectionHeader
import com.example.ui.design.PureScaleSegmentedColumn
import com.example.ui.design.PureScaleStatusPill
import com.example.ui.design.PureScaleSymbol
import com.example.ui.design.PureScaleSymbols
import com.example.ui.design.PureScaleToggleRow
import com.example.ui.design.PureScaleTopBar
import com.example.ui.theme.MonoFontFamily

@Composable
fun SettingsScreen(
    state: PureScaleAppState,
    onBack: () -> Unit,
    onBackendChange: (BackendPreference) -> Unit,
    onRunSpeedTest: () -> Unit,
    onKeepScreenOnChange: (Boolean) -> Unit,
    onBatterySettingsUnavailable: () -> Unit,
    onSaveFormatChange: (SaveFormatPreference) -> Unit,
    onRemoveLocationChange: (Boolean) -> Unit,
    onGrayscaleLockChange: (Boolean) -> Unit,
    onOpenModels: () -> Unit,
    onThemeChange: (ThemePreference) -> Unit,
    onUseWallpaperColorChange: (Boolean) -> Unit,
    onPureBlackAmoledChange: (Boolean) -> Unit,
    onCheckUpdates: () -> Unit,
    onOpenAbout: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = PureScaleDesign.spacing
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var batteryStatus by remember(context) { mutableStateOf(readBatteryStatus(context)) }

    // Refresh live battery mode when the user returns from Android's App Info screen.
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryStatus = readBatteryStatus(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    PureScaleScreenContainer(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.screenHorizontal, vertical = spacing.screenVertical),
            verticalArrangement = Arrangement.spacedBy(spacing.sectionGap)
        ) {
            PureScaleTopBar(
                title = stringResource(R.string.settings_title),
                onBack = onBack,
                backTestTag = "settings_back_button"
            )

            Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                PureScaleSectionHeader(title = stringResource(R.string.settings_section_processing))
                ExpressiveChoiceGroup(
                    options = BackendPreference.entries,
                    selected = state.settings.backendPreference,
                    labelOf = { stringResource(it.labelRes) },
                    testTagOf = { "backend_${it.name.lowercase()}" },
                    onSelect = onBackendChange
                )
                Text(
                    text = stringResource(R.string.settings_backend_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = spacing.xs)
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(PureScaleRadii.xl))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(horizontal = spacing.lg, vertical = spacing.md),
                    verticalArrangement = Arrangement.spacedBy(spacing.md)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PureScaleSymbol(
                            name = PureScaleSymbols.SPEED,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            size = 22.dp
                        )
                        Spacer(Modifier.width(spacing.md))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_speed_test_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            val cpuMs = state.settings.cpuBenchmarkMs
                            val gpuMs = state.settings.gpuBenchmarkMs
                            val speedup = if (cpuMs > 0f && gpuMs > 0f) {
                                maxOf(cpuMs, gpuMs) / minOf(cpuMs, gpuMs)
                            } else {
                                0f
                            }
                            val speedSubtitle = when {
                                state.settings.benchmarkCompleted && speedup >= 1.05f ->
                                    stringResource(R.string.settings_benchmark_speedup, speedup)
                                state.settings.benchmarkCompleted &&
                                    (state.settings.fasterBackend == "CPU" || state.settings.fasterBackend == "GPU") ->
                                    stringResource(R.string.settings_benchmark_runs)
                                state.settings.fasterBackend == "GPU_FAILED" ->
                                    stringResource(R.string.settings_verdict_gpu_failed)
                                state.settings.fasterBackend == "CPU_ONLY" ->
                                    stringResource(R.string.settings_verdict_cpu_only)
                                else ->
                                    stringResource(R.string.settings_verdict_untested)
                            }
                            Text(
                                text = speedSubtitle,
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(
                            onClick = onRunSpeedTest,
                            enabled = !state.isRunningBenchmark,
                            modifier = Modifier.testTag("settings_test_again_button")
                        ) {
                            Text(
                                text = stringResource(
                                    if (state.isRunningBenchmark) R.string.settings_testing else R.string.settings_test_again
                                ),
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    if (state.settings.benchmarkCompleted) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(spacing.sm)
                        ) {
                            BackendCompareChip(
                                label = stringResource(R.string.backend_cpu),
                                timeText = if (state.settings.cpuBenchmarkMs > 0f) {
                                    stringResource(R.string.settings_time_ms, state.settings.cpuBenchmarkMs.toInt())
                                } else {
                                    stringResource(R.string.settings_time_dash)
                                },
                                isWinner = state.settings.fasterBackend == "CPU",
                                modifier = Modifier.weight(1f)
                            )
                            BackendCompareChip(
                                label = stringResource(R.string.backend_gpu),
                                timeText = when {
                                    state.settings.gpuBenchmarkMs > 0f ->
                                        stringResource(R.string.settings_time_ms, state.settings.gpuBenchmarkMs.toInt())
                                    state.settings.fasterBackend == "GPU_FAILED" ->
                                        stringResource(R.string.settings_test_failed)
                                    else ->
                                        stringResource(R.string.settings_unavailable)
                                },
                                isWinner = state.settings.fasterBackend == "GPU",
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (state.settings.gpuBenchmarkDetail.isNotBlank()) {
                            Text(
                                text = state.settings.gpuBenchmarkDetail,
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(horizontal = spacing.xxs)
                                    .testTag("settings_gpu_benchmark_detail")
                            )
                        }
                    }
                }
                val batteryStatusLabel = stringResource(
                    when (batteryStatus.bucket) {
                        BatteryBucket.UNRESTRICTED -> R.string.settings_battery_status_unrestricted
                        BatteryBucket.OPTIMIZED -> R.string.settings_battery_status_optimized
                        BatteryBucket.RESTRICTED -> R.string.settings_battery_status_restricted
                    }
                )
                val batterySubtitle = stringResource(
                    when {
                        batteryStatus.powerSaveOn -> R.string.settings_battery_sub_power_saver
                        batteryStatus.bucket == BatteryBucket.UNRESTRICTED -> R.string.settings_battery_sub_unrestricted
                        else -> R.string.settings_battery_sub_default
                    }
                )
                PureScaleSegmentedColumn {
                    PureScaleNavRow(
                        symbol = PureScaleSymbols.BATTERY_PROFILE,
                        title = stringResource(R.string.settings_battery_usage),
                        subtitle = batterySubtitle,
                        trailingText = batteryStatusLabel,
                        onClick = {
                            if (!openAppBatterySettings(context)) {
                                onBatterySettingsUnavailable()
                            }
                        },
                        shape = PureScaleRadii.segmentedItemShape(index = 0, count = 2),
                        testTag = "settings_battery_usage_row"
                    )
                    PureScaleToggleRow(
                        symbol = PureScaleSymbols.BRIGHTNESS_HIGH,
                        title = stringResource(R.string.settings_keep_screen_on),
                        subtitle = stringResource(R.string.settings_keep_screen_on_sub),
                        checked = state.settings.keepScreenOn,
                        onCheckedChange = onKeepScreenOnChange,
                        shape = PureScaleRadii.segmentedItemShape(index = 1, count = 2),
                        testTag = "toggle_keep_screen_on"
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                PureScaleSectionHeader(title = stringResource(R.string.settings_section_saving))
                Text(
                    text = stringResource(R.string.settings_file_format),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = spacing.xs)
                )
                ExpressiveChoiceGroup(
                    options = SaveFormatPreference.entries,
                    selected = state.settings.saveFormat,
                    labelOf = { stringResource(it.labelRes) },
                    testTagOf = { "save_format_${it.name.lowercase()}" },
                    onSelect = onSaveFormatChange
                )
                Text(
                    text = stringResource(R.string.settings_save_format_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = spacing.xs)
                )
                PureScaleSegmentedColumn {
                    PureScaleToggleRow(
                        symbol = PureScaleSymbols.LOCATION_OFF,
                        title = stringResource(R.string.settings_remove_location),
                        checked = state.settings.removeLocation,
                        onCheckedChange = onRemoveLocationChange,
                        shape = PureScaleRadii.segmentedItemShape(index = 0, count = 2),
                        testTag = "toggle_remove_location"
                    )
                    PureScaleToggleRow(
                        symbol = PureScaleSymbols.CONTRAST,
                        title = stringResource(R.string.settings_keep_bw),
                        checked = state.settings.grayscaleLockAuto,
                        onCheckedChange = onGrayscaleLockChange,
                        shape = PureScaleRadii.segmentedItemShape(index = 1, count = 2),
                        testTag = "toggle_grayscale_lock"
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                PureScaleSectionHeader(title = stringResource(R.string.settings_section_theme))
                ExpressiveChoiceGroup(
                    options = ThemePreference.entries,
                    selected = state.settings.themePreference,
                    labelOf = { stringResource(it.labelRes) },
                    testTagOf = { "theme_${it.name.lowercase()}" },
                    onSelect = onThemeChange
                )
                val supportsDynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                val canUsePureBlack = state.settings.themePreference != ThemePreference.LIGHT
                PureScaleSegmentedColumn {
                    PureScaleToggleRow(
                        symbol = PureScaleSymbols.PALETTE,
                        title = stringResource(R.string.settings_wallpaper_color),
                        subtitle = stringResource(
                            if (supportsDynamic) R.string.settings_wallpaper_subtitle else R.string.settings_wallpaper_unsupported
                        ),
                        checked = supportsDynamic && state.settings.useWallpaperColor,
                        enabled = supportsDynamic,
                        onCheckedChange = onUseWallpaperColorChange,
                        shape = PureScaleRadii.segmentedItemShape(index = 0, count = 2),
                        testTag = "toggle_wallpaper_color"
                    )
                    PureScaleToggleRow(
                        symbol = PureScaleSymbols.DARK_MODE,
                        symbolFilled = true,
                        title = stringResource(R.string.settings_pure_black),
                        subtitle = stringResource(
                            if (canUsePureBlack) R.string.settings_pure_black_subtitle else R.string.settings_pure_black_disabled
                        ),
                        checked = state.settings.pureBlackAmoled,
                        enabled = canUsePureBlack,
                        onCheckedChange = onPureBlackAmoledChange,
                        shape = PureScaleRadii.segmentedItemShape(index = 1, count = 2),
                        testTag = "toggle_pure_black_amoled"
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                PureScaleSectionHeader(title = stringResource(R.string.settings_section_app))
                val bundledCount = remember(state.models) { state.models.count { it.bundled } }
                val optionalCount = remember(state.models) { state.models.count { !it.bundled } }
                val installedOptionalCount = remember(state.models, state.installedWeightIds) {
                    state.models.count { !it.bundled && it.id in state.installedWeightIds }
                }
                val modelsSubtitle = if (installedOptionalCount > 0) {
                    stringResource(
                        R.string.settings_models_sub_with_dl,
                        bundledCount,
                        installedOptionalCount,
                        optionalCount
                    )
                } else {
                    stringResource(R.string.settings_models_sub, bundledCount, optionalCount)
                }
                PureScaleSegmentedColumn {
                    PureScaleNavRow(
                        symbol = PureScaleSymbols.DEPLOYED_CODE,
                        title = stringResource(R.string.settings_models),
                        subtitle = modelsSubtitle,
                        onClick = onOpenModels,
                        shape = PureScaleRadii.segmentedItemShape(index = 0, count = 3),
                        testTag = "settings_models_row"
                    )
                    PureScaleNavRow(
                        symbol = PureScaleSymbols.VERIFIED,
                        title = stringResource(R.string.settings_version),
                        trailingText = BuildConfig.VERSION_NAME,
                        onClick = onCheckUpdates,
                        shape = PureScaleRadii.segmentedItemShape(index = 1, count = 3),
                        testTag = "settings_version_row"
                    )
                    PureScaleNavRow(
                        symbol = PureScaleSymbols.INFO,
                        title = stringResource(R.string.settings_about),
                        onClick = onOpenAbout,
                        shape = PureScaleRadii.segmentedItemShape(index = 2, count = 3),
                        testTag = "settings_about_row"
                    )
                }
            }

            Spacer(Modifier.height(spacing.lg))
        }
    }
}

@Composable
private fun BackendCompareChip(
    label: String,
    timeText: String,
    isWinner: Boolean,
    modifier: Modifier = Modifier
) {
    val bgState = animateColorAsState(
        targetValue = if (isWinner) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        animationSpec = PureScaleMotion.FastEffectsColor,
        label = "backend_chip_bg"
    )
    val fg by animateColorAsState(
        targetValue = if (isWinner) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = PureScaleMotion.FastEffectsColor,
        label = "backend_chip_fg"
    )
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(PureScaleRadii.md))
            .drawBehind { drawRect(bgState.value) }
            .padding(horizontal = PureScaleDesign.spacing.md, vertical = PureScaleDesign.spacing.sm),
        verticalArrangement = Arrangement.spacedBy(PureScaleDesign.spacing.xxs)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = fg
            )
            if (isWinner) {
                PureScaleStatusPill(
                    text = stringResource(R.string.settings_faster_badge),
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    fontWeight = FontWeight.Bold,
                    horizontalPadding = 8.dp,
                    verticalPadding = 2.dp
                )
            }
        }
        Text(
            text = timeText,
            fontFamily = MonoFontFamily,
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold,
            color = fg
        )
    }
}

private enum class BatteryBucket { UNRESTRICTED, OPTIMIZED, RESTRICTED }

@Immutable
private data class BatteryStatus(
    val bucket: BatteryBucket,
    val powerSaveOn: Boolean
)

private fun readBatteryStatus(context: Context): BatteryStatus {
    val pm = context.getSystemService(PowerManager::class.java)
    val am = context.getSystemService(ActivityManager::class.java)
    val ignoringOptimizations = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    val backgroundRestricted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
        am?.isBackgroundRestricted == true
    val bucket = when {
        ignoringOptimizations -> BatteryBucket.UNRESTRICTED
        backgroundRestricted -> BatteryBucket.RESTRICTED
        else -> BatteryBucket.OPTIMIZED
    }
    return BatteryStatus(
        bucket = bucket,
        powerSaveOn = pm?.isPowerSaveMode == true
    )
}

private fun openAppBatterySettings(context: Context): Boolean {
    val candidates = listOf(
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        Intent(Settings.ACTION_SETTINGS)
    )
    for (intent in candidates) {
        if (context !is Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
            return true
        } catch (_: ActivityNotFoundException) {
            continue
        } catch (_: SecurityException) {
            continue
        }
    }
    return false
}
