package com.example

import android.content.ComponentCallbacks2
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.dsp.NativeEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.example.ui.AppEvent
import com.example.ui.AppRoute
import com.example.ui.PureScaleViewModel
import com.example.ui.design.DesignGuards
import com.example.ui.design.PureScaleMotion
import com.example.ui.screens.AboutScreen
import com.example.ui.screens.DiagnosticsScreen
import com.example.ui.screens.EditorScreen
import com.example.ui.screens.FirstOpeningOverlay
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ModelsScreen
import com.example.ui.screens.ProgressScreen
import com.example.ui.screens.ResultScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.PureScaleTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PureScaleRoot()
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW || level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            lifecycleScope.launch(Dispatchers.IO) {
                NativeEngine.releaseCaches()
            }
        }
    }
}

private fun AppRoute.navigationDepth(): Int = when (this) {
    AppRoute.HOME -> 0
    AppRoute.EDITOR -> 1
    AppRoute.SETTINGS -> 1
    AppRoute.PROGRESS -> 2
    AppRoute.DIAGNOSTICS -> 2
    AppRoute.MODELS -> 2
    AppRoute.ABOUT -> 2
    AppRoute.RESULT -> 3
}

private fun routeTransition(from: AppRoute, to: AppRoute): ContentTransform {
    if (to == AppRoute.PROGRESS || from == AppRoute.PROGRESS) {
        return (fadeIn(animationSpec = PureScaleMotion.FastEffectsFloat) +
            scaleIn(initialScale = 0.96f, animationSpec = PureScaleMotion.noBouncySpatial()))
            .togetherWith(
                fadeOut(animationSpec = PureScaleMotion.FastEffectsFloat) +
                    scaleOut(targetScale = 0.98f, animationSpec = PureScaleMotion.noBouncySpatial())
            )
    }

    val forward = to.navigationDepth() >= from.navigationDepth()
    val slideOffset = if (forward) { width: Int -> width / 6 } else { width: Int -> -width / 6 }
    val exitOffset = if (forward) { width: Int -> -width / 8 } else { width: Int -> width / 8 }

    return (slideInHorizontally(animationSpec = PureScaleMotion.noBouncySpatial(), initialOffsetX = slideOffset) +
        fadeIn(animationSpec = PureScaleMotion.FastEffectsFloat))
        .togetherWith(
            slideOutHorizontally(animationSpec = PureScaleMotion.noBouncySpatial(), targetOffsetX = exitOffset) +
                fadeOut(animationSpec = PureScaleMotion.FastEffectsFloat)
        )
}

@Composable
fun PureScaleRoot(vm: PureScaleViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    val pickMultipleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = DesignGuards.MAX_BATCH_INPUTS)
    ) { uris ->
        if (uris.isNotEmpty()) {
            vm.addPickedUris(uris, replace = state.route == AppRoute.HOME)
        }
    }

    LaunchedEffect(Unit) {
        vm.events.collect { event ->
            when (event) {
                is AppEvent.Snackbar -> snackbarHostState.showSnackbar(event.message)
                is AppEvent.LaunchShare -> context.startActivity(event.intent)
            }
        }
    }

    BackHandler(enabled = state.route != AppRoute.HOME) {
        vm.navigateBack()
    }

    val openPicker = remember(pickMultipleLauncher) {
        {
            pickMultipleLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }
    }

    val view = LocalView.current
    val keepScreenOnActive = state.route == AppRoute.PROGRESS && state.settings.keepScreenOn
    DisposableEffect(view, keepScreenOnActive) {
        if (keepScreenOnActive) {
            val previous = view.keepScreenOn
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = previous }
        } else {
            onDispose {}
        }
    }

    PureScaleTheme(
        themePreference = state.settings.themePreference,
        useDynamicColor = state.settings.useWallpaperColor,
        pureBlackAmoled = state.settings.pureBlackAmoled
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(innerPadding)
            ) {
                Crossfade(
                    targetState = state.isRunningBenchmark && !state.settings.benchmarkCompleted,
                    animationSpec = PureScaleMotion.noBouncySpatial(),
                    label = "startup_crossfade"
                ) { initializing ->
                    if (initializing) {
                        FirstOpeningOverlay()
                    } else {
                        AnimatedContent(
                            targetState = state.route,
                            transitionSpec = { routeTransition(initialState, targetState) },
                            label = "app_route"
                        ) { route ->
                        when (route) {
                            AppRoute.HOME -> HomeScreen(
                                models = state.models,
                                onPickImages = openPicker,
                                onOpenSettings = { vm.navigateTo(AppRoute.SETTINGS) }
                            )
                            AppRoute.EDITOR -> EditorScreen(
                                state = state,
                                onBack = vm::navigateBack,
                                onAddImages = openPicker,
                                onRemoveImage = vm::removeInput,
                                onClearAll = vm::clearAllInputs,
                                onFocusImage = vm::focusInput,
                                onCategorySelected = vm::selectCategory,
                                onModelSelected = vm::selectModel,
                                onUpscaleModeSelected = vm::selectUpscaleMode,
                                onScaleSelected = vm::selectScale,
                                onToggleToolRow = vm::toggleToolRow,
                                onSetToolEnabled = vm::setToolEnabled,
                                onUpdateParams = vm::updateParams,
                                onResetTool = vm::resetTool,
                                onResetAllTools = vm::resetAllTools,
                                onSetMagnifier = vm::setMagnifierOpen,
                                onSplitChange = vm::setSplitPosition,
                                onOpenDiagnostics = { vm.navigateTo(AppRoute.DIAGNOSTICS) },
                                onStartUpscale = vm::startUpscaleJob,
                                onDismissDownloadSheet = vm::dismissDownloadSheet,
                                onConfirmDownloadPack = vm::confirmPackDownloadNotice,
                                onCancelDownload = vm::cancelDownload
                            )
                            AppRoute.PROGRESS -> ProgressScreen(
                                state = state,
                                onCancel = vm::cancelJob
                            )
                            AppRoute.RESULT -> ResultScreen(
                                state = state,
                                onBack = vm::navigateBack,
                                onInspectResult = vm::inspectResult,
                                onSplitChange = vm::setSplitPosition,
                                onShare = vm::shareCurrentResult,
                                onSaveAll = { vm.saveAllResults(andLeave = false) },
                                onNewImage = { vm.discardAndLeave() },
                                onRetryFailed = vm::retryFailed,
                                onDismissLeaveSheet = vm::dismissLeaveSheet,
                                onSaveAndLeave = { vm.saveAllResults(andLeave = true) },
                                onDiscardAndLeave = vm::discardAndLeave
                            )
                            AppRoute.SETTINGS -> SettingsScreen(
                                state = state,
                                onBack = vm::navigateBack,
                                onBackendChange = vm::setBackend,
                                onRunSpeedTest = vm::runDeviceBenchmark,
                                onKeepScreenOnChange = vm::setKeepScreenOn,
                                onBatterySettingsUnavailable = {
                                    vm.notifyMessage(context.getString(R.string.settings_battery_open_failed))
                                },
                                onSaveFormatChange = vm::setSaveFormat,
                                onRemoveLocationChange = vm::setRemoveLocation,
                                onGrayscaleLockChange = vm::setGrayscaleLockAuto,
                                onOpenModels = { vm.navigateTo(AppRoute.MODELS) },
                                onThemeChange = vm::setTheme,
                                onUseWallpaperColorChange = vm::setUseWallpaperColor,
                                onPureBlackAmoledChange = vm::setPureBlackAmoled,
                                onCheckUpdates = {
                                    vm.notifyMessage(
                                        context.getString(
                                            R.string.msg_version_info,
                                            BuildConfig.VERSION_NAME
                                        )
                                    )
                                },
                                onOpenAbout = { vm.navigateTo(AppRoute.ABOUT) }
                            )
                            AppRoute.MODELS -> ModelsScreen(
                                state = state,
                                onBack = vm::navigateBack,
                                onWifiOnlyChange = vm::setWifiOnly,
                                onDownloadClick = vm::downloadModel,
                                onCancelDownload = vm::cancelDownload,
                                onDeleteModel = vm::deleteDownloadedModel
                            )
                            AppRoute.ABOUT -> AboutScreen(onBack = vm::navigateBack)
                            AppRoute.DIAGNOSTICS -> DiagnosticsScreen(
                                state = state,
                                onBack = vm::navigateBack
                            )
                        }
                        }
                    }
                }
            }
        }
    }
}
