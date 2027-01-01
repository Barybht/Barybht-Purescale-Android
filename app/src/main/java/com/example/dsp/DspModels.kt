package com.example.dsp

import android.graphics.Bitmap
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import com.example.R

enum class UpscaleMode(
    val key: String,
    @StringRes val labelRes: Int,
    @StringRes val subtitleRes: Int
) {
    PURE_DSP("pure_dsp", R.string.mode_pure_dsp, R.string.mode_pure_dsp_subtitle),
    NEURAL_AI("neural_ai", R.string.mode_neural_ai, R.string.mode_neural_ai_subtitle),
    HYBRID("hybrid", R.string.mode_hybrid, R.string.mode_hybrid_subtitle);

    companion object {
        fun fromKey(key: String): UpscaleMode =
            entries.firstOrNull { it.key == key } ?: HYBRID
    }
}

enum class ModelCategory(val id: String, @StringRes val labelRes: Int) {
    PHOTO("photo", R.string.category_photo),
    ANIME("anime", R.string.category_anime),
    MANGA("manga", R.string.category_manga);

    companion object {
        fun fromKey(key: String): ModelCategory =
            entries.firstOrNull { it.id == key } ?: PHOTO
    }
}

@Immutable
data class ModelSpec(
    val id: String,
    val category: ModelCategory,
    val name: String,
    val description: String,
    val speedBadge: String,
    val sizeMb: Float,
    val bundled: Boolean,
    val networkScale: Int,
    val prePadding: Int,
    val tileAlignment: Int,
    val weightClass: String,
    val relativeTime: Float,
    val author: String,
    val license: String,
    val nonCommercial: Boolean,
    val paramUrl: String = "",
    val binUrl: String = "",
    val supportedScales: List<Int> = if (networkScale in 1..4) listOf(networkScale) else listOf(1, 2, 3, 4)
) {
    val isDownloadable: Boolean
        get() = paramUrl.isNotBlank() && binUrl.isNotBlank()
}

private val FullScaleRange = listOf(1, 2, 3, 4)

fun allowedScalesFor(
    upscaleMode: UpscaleMode,
    model: ModelSpec?,
    isNcnnLinked: Boolean
): List<Int> {
    if (upscaleMode == UpscaleMode.PURE_DSP || !isNcnnLinked || model == null) {
        return FullScaleRange
    }
    val declared = model.supportedScales.filter { it in 1..4 }.distinct().sorted()
    return when {
        declared.isNotEmpty() -> declared
        model.networkScale in 1..4 -> listOf(model.networkScale)
        else -> FullScaleRange
    }
}

enum class EditorTool(@StringRes val labelRes: Int) {
    DENOISE(R.string.tool_denoise),
    FIX_JPEG(R.string.tool_fix_jpeg),
    COLOR(R.string.tool_color),
    LIGHT(R.string.tool_light),
    DEHAZE(R.string.tool_dehaze),
    DETAIL(R.string.tool_detail)
}

enum class ExportFormat(val extension: String, val mimeType: String) {
    JPEG("jpg", "image/jpeg"),
    PNG("png", "image/png")
}

enum class BackendType(@StringRes val labelRes: Int) {
    NEURAL_VULKAN(R.string.backend_neural_vulkan),
    NEURAL_CPU(R.string.backend_neural_cpu),
    HYBRID_VULKAN(R.string.backend_hybrid_vulkan),
    HYBRID_CPU(R.string.backend_hybrid_cpu),
    PURE_DSP(R.string.backend_puredsp)
}

@Immutable
data class OutputDimensions(
    val width: Int,
    val height: Int,
    val wasCapped: Boolean
) {
    val megapixels: Double
        get() = (width.toLong() * height.toLong()) / 1_000_000.0
}

@Immutable
data class DspParameters(
    val dehazeStrength: Float = 0f,
    val exposureEv: Float = 0f,
    val shadowLift: Float = 0f,
    val highlightRecovery: Float = 0f,
    val contrast: Float = 0f,
    val microTexture: Float = 0f,
    val structuralClarity: Float = 0f,
    val contourSharpen: Float = 0f,
    val denoiseLuma: Float = 0f,
    val denoiseChroma: Float = 0f,
    val jpegRepair: Float = 0f,
    val autoWhiteBalance: Float = 0f,
    val colorStrength: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val brighten: Float = 0f,
    val vibrance: Float = 0f,
    val semanticGuidance: Float = 0.65f,
    val grayscaleLock: Boolean = false,
    val upscaleFactor: Int = 2
)

@Immutable
data class SemanticCoverage(
    val skyPercent: Float = 0f,
    val foliagePercent: Float = 0f,
    val skinPercent: Float = 0f,
    val shadowPercent: Float = 0f,
    val edgePercent: Float = 0f
)

@Immutable
data class PyramidEnergy(
    val l0Noise: Float = 0f,
    val l1MicroTexture: Float = 0f,
    val l2Structure: Float = 0f,
    val g3Base: Float = 0f
)

@Immutable
data class SignalDiagnostics(
    val width: Int = 0,
    val height: Int = 0,
    val waveletNoiseSigma: Float = 0f,
    val laplacianBlurIndex: Float = 0f,
    val shannonEntropyBits: Float = 0f,
    val shadowCrushPercent: Float = 0f,
    val highlightClipPercent: Float = 0f,
    val veilingIndex: Float = 0f,
    val illuminantKelvin: Int = 5600,
    val illuminantR: Float = 1f,
    val illuminantG: Float = 1f,
    val illuminantB: Float = 1f,
    val meanLuma: Float = 128f,
    val isGrayscale: Boolean = false,
    val histogramR: List<Float> = emptyList(),
    val histogramG: List<Float> = emptyList(),
    val histogramB: List<Float> = emptyList(),
    val histogramL: List<Float> = emptyList(),
    val pyramidEnergy: PyramidEnergy = PyramidEnergy(),
    val semanticCoverage: SemanticCoverage = SemanticCoverage()
)

data class DspRenderResult(
    val bitmap: Bitmap,
    val renderTimeMs: Long,
    val outputWidth: Int,
    val outputHeight: Int,
    val backendType: BackendType = BackendType.PURE_DSP
)
