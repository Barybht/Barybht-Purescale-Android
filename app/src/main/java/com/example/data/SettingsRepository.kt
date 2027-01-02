package com.example.data

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.R
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "purescale_settings")

enum class BackendPreference(@StringRes val labelRes: Int) {
    GPU(R.string.backend_gpu),
    CPU(R.string.backend_cpu)
}

enum class SaveFormatPreference(@StringRes val labelRes: Int) {
    JPEG(R.string.save_format_jpeg),
    PNG(R.string.save_format_png)
}

enum class ThemePreference(@StringRes val labelRes: Int) {
    SYSTEM(R.string.theme_system),
    LIGHT(R.string.theme_light),
    DARK(R.string.theme_dark)
}

@Immutable
data class AppSettings(
    val benchmarkCompleted: Boolean = false,
    val cpuBenchmarkMs: Float = -1f,
    val gpuBenchmarkMs: Float = -1f,
    val gpuMeanAbsDiff: Float = -1f,
    val gpuVerified: Boolean = false,
    val gpuBenchmarkDetail: String = "",
    val fasterBackend: String = "",
    val backendPreference: BackendPreference = BackendPreference.CPU,
    val saveFormat: SaveFormatPreference = SaveFormatPreference.JPEG,
    val removeLocation: Boolean = true,
    val grayscaleLockAuto: Boolean = true,
    val wifiOnlyDownloads: Boolean = true,
    val keepScreenOn: Boolean = false,
    val themePreference: ThemePreference = ThemePreference.SYSTEM,
    val useWallpaperColor: Boolean = false,
    val pureBlackAmoled: Boolean = false,
    val lastCategoryId: String = "photo",
    val lastModelId: String = "compact_c3",
    val lastUpscaleMode: String = "hybrid"
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val BENCHMARK_DONE = booleanPreferencesKey("benchmark_done")
        val CPU_BENCHMARK_MS = floatPreferencesKey("cpu_benchmark_ms")
        val GPU_BENCHMARK_MS = floatPreferencesKey("gpu_benchmark_ms")
        val GPU_MEAN_DIFF = floatPreferencesKey("gpu_mean_diff")
        val GPU_VERIFIED = booleanPreferencesKey("gpu_verified")
        val GPU_BENCHMARK_DETAIL = stringPreferencesKey("gpu_benchmark_detail")
        val FASTER_BACKEND = stringPreferencesKey("faster_backend")
        val BACKEND = stringPreferencesKey("backend_pref")
        val SAVE_FORMAT = stringPreferencesKey("save_format")
        val REMOVE_LOCATION = booleanPreferencesKey("remove_location")
        val GRAYSCALE_LOCK = booleanPreferencesKey("grayscale_lock")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val THEME = stringPreferencesKey("theme_pref")
        val USE_WALLPAPER_COLOR = booleanPreferencesKey("use_wallpaper_color")
        val PURE_BLACK_AMOLED = booleanPreferencesKey("pure_black_amoled")
        val LAST_CATEGORY = stringPreferencesKey("last_category")
        val LAST_MODEL = stringPreferencesKey("last_model")
        val LAST_UPSCALE_MODE = stringPreferencesKey("last_upscale_mode")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data
        .catch { err ->
            if (err is IOException) emit(emptyPreferences()) else throw err
        }
        .map { prefs ->
        val faster = prefs[Keys.FASTER_BACKEND] ?: ""
        val fallbackBackend = if (faster == "GPU") BackendPreference.GPU else BackendPreference.CPU
        AppSettings(
            benchmarkCompleted = prefs[Keys.BENCHMARK_DONE] ?: false,
            cpuBenchmarkMs = prefs[Keys.CPU_BENCHMARK_MS] ?: -1f,
            gpuBenchmarkMs = prefs[Keys.GPU_BENCHMARK_MS] ?: -1f,
            gpuMeanAbsDiff = prefs[Keys.GPU_MEAN_DIFF] ?: -1f,
            gpuVerified = prefs[Keys.GPU_VERIFIED] ?: false,
            gpuBenchmarkDetail = prefs[Keys.GPU_BENCHMARK_DETAIL] ?: "",
            fasterBackend = faster,
            backendPreference = prefs[Keys.BACKEND]?.let { name ->
                BackendPreference.entries.firstOrNull { it.name == name }
            } ?: fallbackBackend,
            saveFormat = prefs[Keys.SAVE_FORMAT]?.let { name ->
                SaveFormatPreference.entries.firstOrNull { it.name == name }
            } ?: SaveFormatPreference.JPEG,
            removeLocation = prefs[Keys.REMOVE_LOCATION] ?: true,
            grayscaleLockAuto = prefs[Keys.GRAYSCALE_LOCK] ?: true,
            wifiOnlyDownloads = prefs[Keys.WIFI_ONLY] ?: true,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: false,
            themePreference = prefs[Keys.THEME]?.let { name ->
                ThemePreference.entries.firstOrNull { it.name == name }
            } ?: ThemePreference.SYSTEM,
            useWallpaperColor = prefs[Keys.USE_WALLPAPER_COLOR] ?: false,
            pureBlackAmoled = prefs[Keys.PURE_BLACK_AMOLED] ?: false,
            lastCategoryId = prefs[Keys.LAST_CATEGORY] ?: "photo",
            lastModelId = prefs[Keys.LAST_MODEL] ?: "compact_c3",
            lastUpscaleMode = prefs[Keys.LAST_UPSCALE_MODE] ?: "hybrid"
        )
    }

    suspend fun saveBenchmark(
        cpuMs: Float,
        gpuMs: Float,
        gpuMeanAbsDiff: Float,
        gpuVerified: Boolean,
        gpuDetail: String,
        fasterBackend: String,
        selectedBackend: BackendPreference
    ) {
        context.dataStore.edit {
            it[Keys.BENCHMARK_DONE] = true
            it[Keys.CPU_BENCHMARK_MS] = cpuMs
            it[Keys.GPU_BENCHMARK_MS] = gpuMs
            it[Keys.GPU_MEAN_DIFF] = gpuMeanAbsDiff
            it[Keys.GPU_VERIFIED] = gpuVerified
            it[Keys.GPU_BENCHMARK_DETAIL] = gpuDetail
            it[Keys.FASTER_BACKEND] = fasterBackend
            it[Keys.BACKEND] = selectedBackend.name
        }
    }

    suspend fun setBackend(backend: BackendPreference) {
        context.dataStore.edit { it[Keys.BACKEND] = backend.name }
    }

    suspend fun setSaveFormat(format: SaveFormatPreference) {
        context.dataStore.edit { it[Keys.SAVE_FORMAT] = format.name }
    }

    suspend fun setRemoveLocation(enabled: Boolean) {
        context.dataStore.edit { it[Keys.REMOVE_LOCATION] = enabled }
    }

    suspend fun setGrayscaleLockAuto(enabled: Boolean) {
        context.dataStore.edit { it[Keys.GRAYSCALE_LOCK] = enabled }
    }

    suspend fun setWifiOnly(enabled: Boolean) {
        context.dataStore.edit { it[Keys.WIFI_ONLY] = enabled }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        context.dataStore.edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    }

    suspend fun setTheme(theme: ThemePreference) {
        context.dataStore.edit { it[Keys.THEME] = theme.name }
    }

    suspend fun setUseWallpaperColor(enabled: Boolean) {
        context.dataStore.edit { it[Keys.USE_WALLPAPER_COLOR] = enabled }
    }

    suspend fun setPureBlackAmoled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.PURE_BLACK_AMOLED] = enabled }
    }

    suspend fun setLastSelection(categoryId: String, modelId: String) {
        context.dataStore.edit {
            it[Keys.LAST_CATEGORY] = categoryId
            it[Keys.LAST_MODEL] = modelId
        }
    }

    suspend fun setLastUpscaleMode(modeKey: String) {
        context.dataStore.edit {
            it[Keys.LAST_UPSCALE_MODE] = modeKey
        }
    }
}
