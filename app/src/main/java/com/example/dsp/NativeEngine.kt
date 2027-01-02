package com.example.dsp

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.annotation.Keep
import androidx.core.graphics.createBitmap
import kotlin.math.roundToInt
import kotlin.math.sqrt

@Keep
object NativeEngine {

    private val MODEL_ID_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$")

    @Keep
    fun interface ProgressListener {
        @Keep
        fun onProgress(fraction: Float)
    }

    init {
        System.loadLibrary("purescale_dsp")
    }

    private external fun nativeCancel()
    private external fun nativeCancelPreview()
    private external fun nativeReleaseCaches()
    private external fun nativeIsNcnnLinked(): Boolean
    private external fun nativeHasModel(modelId: String, modelsDir: String, assetManager: AssetManager?): Boolean
    private external fun nativeEngineSummary(): String
    private external fun nativeGetModelPreset(modelId: String, scale: Int, grayscaleLock: Boolean): FloatArray
    private external fun nativeToggleToolParams(paramsArray: FloatArray, toolId: Int, enable: Boolean): FloatArray
    private external fun nativeScanInstalledModels(modelsDir: String): Array<String>?
    private external fun nativeRunBackendBenchmark(modelsDir: String, assetManager: AssetManager?): FloatArray?
    private external fun nativeGetLastBenchmarkDetail(): String?
    private external fun nativeProcessBitmap(
        srcBitmap: Bitmap,
        dstBitmap: Bitmap,
        paramsArray: FloatArray,
        modelId: String,
        maxOutputDim: Int,
        maxOutputPixels: Long
    ): Boolean
    private external fun nativeUpscaleWithModel(
        srcBitmap: Bitmap,
        dstBitmap: Bitmap,
        paramsArray: FloatArray,
        modelId: String,
        modelsDir: String,
        assetManager: AssetManager?,
        prePadding: Int,
        tileAlignment: Int,
        netScaleHint: Int,
        backendMode: Int,
        upscaleMode: Int,
        maxOutputDim: Int,
        maxOutputPixels: Long,
        progressListener: ProgressListener?
    ): Int
    private external fun nativeGetLastFallbackReason(): String?
    private external fun nativeAnalyzeBitmap(srcBitmap: Bitmap): FloatArray?

    val isNcnnLinked: Boolean
        get() = nativeIsNcnnLinked()

    val engineSummary: String
        get() = nativeEngineSummary()

    private fun validateModelId(modelId: String): String {
        require(MODEL_ID_REGEX.matches(modelId)) { "Invalid model identifier" }
        return modelId
    }

    private fun validateBitmap(source: Bitmap) {
        require(!source.isRecycled) { "Source bitmap is recycled" }
        require(source.width > 0 && source.height > 0) { "Source bitmap must have positive dimensions" }
    }

    fun hasModel(modelId: String, modelsDir: String, assetManager: AssetManager?): Boolean {
        val safeId = validateModelId(modelId)
        require(!modelsDir.contains('\u0000')) { "Invalid models directory" }
        return nativeHasModel(safeId, modelsDir, assetManager)
    }

    fun cancel() = nativeCancel()

    fun cancelPreview() = nativeCancelPreview()

    fun releaseCaches() = nativeReleaseCaches()

    fun modelPreset(modelId: String, scale: Int, grayscaleLock: Boolean): DspParameters {
        val safeId = validateModelId(modelId)
        return unpackParams(nativeGetModelPreset(safeId, scale.coerceIn(1, 4), grayscaleLock))
    }

    fun toggleTool(current: DspParameters, tool: EditorTool, enable: Boolean): DspParameters =
        unpackParams(nativeToggleToolParams(packParams(current), tool.ordinal, enable))

    fun scanInstalledModels(modelsDir: String): Set<String> {
        require(modelsDir.isNotBlank() && !modelsDir.contains('\u0000')) { "Invalid models directory" }
        return nativeScanInstalledModels(modelsDir)?.filter { MODEL_ID_REGEX.matches(it) }?.toSet() ?: emptySet()
    }

    fun inputCapForScale(@Suppress("UNUSED_PARAMETER") scale: Int): Int = 0

    fun inputCapForModel(
        @Suppress("UNUSED_PARAMETER") scale: Int,
        @Suppress("UNUSED_PARAMETER") model: ModelSpec?,
        @Suppress("UNUSED_PARAMETER") upscaleMode: UpscaleMode,
        @Suppress("UNUSED_PARAMETER") maxOutputPixels: Long = 0L
    ): Int = 0

    fun computeInputDimensions(width: Int, height: Int, maxInputDimension: Int): Pair<Int, Int> {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        val maxSide = maxOf(safeW, safeH)
        if (maxInputDimension <= 0 || maxSide <= maxInputDimension) return safeW to safeH
        val ratio = maxInputDimension.toFloat() / maxSide.toFloat()
        return (safeW * ratio).roundToInt().coerceAtLeast(1) to
            (safeH * ratio).roundToInt().coerceAtLeast(1)
    }

    fun computeOutputDimensions(
        width: Int,
        height: Int,
        scale: Int,
        maxOutputDimension: Int = 0,
        maxOutputPixels: Long = 0L
    ): OutputDimensions {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        val factor = scale.coerceIn(1, 4)
        val maxOut = maxOutputDimension.coerceAtLeast(0)
        val boundedMaxPixels = maxOutputPixels.coerceAtLeast(0L)
        val maxDim = maxOf(safeW, safeH)

        var ratio = factor.toDouble()
        var capped = false
        if (maxOut > 0 && maxDim.toDouble() * ratio > maxOut.toDouble()) {
            ratio = maxOut.toDouble() / maxDim.toDouble()
            capped = true
        }
        if (boundedMaxPixels > 0L) {
            val srcPixels = safeW.toDouble() * safeH.toDouble()
            val dstPixels = srcPixels * ratio * ratio
            if (dstPixels > boundedMaxPixels.toDouble()) {
                val pxRatio = sqrt(boundedMaxPixels.toDouble() / srcPixels)
                if (pxRatio < ratio) {
                    ratio = pxRatio
                    capped = true
                }
            }
        }
        var outW = (safeW.toDouble() * ratio).roundToInt().coerceAtLeast(1)
        var outH = (safeH.toDouble() * ratio).roundToInt().coerceAtLeast(1)
        if (maxOut > 0) {
            outW = outW.coerceAtMost(maxOut)
            outH = outH.coerceAtMost(maxOut)
        }
        // Mirror C++ pixel-cap trim so Kotlin allocation and native output match exactly.
        while (boundedMaxPixels > 0L && outW.toLong() * outH.toLong() > boundedMaxPixels) {
            if (outW >= outH && outW > 1) {
                outW--
            } else if (outH > 1) {
                outH--
            } else {
                break
            }
        }
        return OutputDimensions(width = outW, height = outH, wasCapped = capped)
    }

    data class BackendBenchmarkResult(
        val cpuMs: Float,
        val gpuMs: Float,
        val fasterBackend: String,
        val gpuMeanAbsDiff: Float = -1f,
        val gpuVerified: Boolean = false,
        val gpuDetail: String = ""
    )

    fun runBackendBenchmark(modelsDir: String, assetManager: AssetManager?): BackendBenchmarkResult {
        require(!modelsDir.contains('\u0000')) { "Invalid models directory" }
        val raw = nativeRunBackendBenchmark(modelsDir, assetManager) ?: FloatArray(0)
        val cpuMs = raw.getOrElse(0) { -1f }
        val gpuMs = raw.getOrElse(1) { -1f }
        val faster = when (raw.getOrElse(2) { 0f }.toInt()) {
            3 -> "GPU_FAILED"
            2 -> "GPU"
            1 -> "CPU"
            else -> "CPU_ONLY"
        }
        val gpuDiff = raw.getOrElse(3) { -1f }
        val gpuVerified = raw.getOrElse(4) { 0f } > 0.5f
        val gpuDetail = nativeGetLastBenchmarkDetail().orEmpty()
        return BackendBenchmarkResult(
            cpuMs = cpuMs,
            gpuMs = gpuMs,
            fasterBackend = faster,
            gpuMeanAbsDiff = gpuDiff,
            gpuVerified = gpuVerified,
            gpuDetail = gpuDetail
        )
    }

    fun processBitmap(
        source: Bitmap,
        params: DspParameters,
        modelId: String,
        maxOutputDimension: Int = 0,
        maxOutputPixels: Long = 0L
    ): DspRenderResult {
        validateBitmap(source)
        val safeId = validateModelId(modelId)
        val boundedMaxDim = maxOutputDimension.coerceAtLeast(0)
        val boundedMaxPixels = maxOutputPixels.coerceAtLeast(0L)
        val start = SystemClock.elapsedRealtime()
        val src = ensureArgb8888(source)
        var dst: Bitmap? = null
        try {
            val outSize = computeOutputDimensions(src.width, src.height, params.upscaleFactor, boundedMaxDim, boundedMaxPixels)
            val createdDst = createBitmap(outSize.width, outSize.height)
            dst = createdDst
            val ok = nativeProcessBitmap(src, createdDst, packParams(params), safeId, boundedMaxDim, boundedMaxPixels)
            if (!ok) {
                throw IllegalStateException("Processing cancelled or failed")
            }
            dst = null
            return DspRenderResult(
                bitmap = createdDst,
                renderTimeMs = SystemClock.elapsedRealtime() - start,
                outputWidth = createdDst.width,
                outputHeight = createdDst.height,
                backendType = BackendType.PURE_DSP
            )
        } finally {
            if (src !== source && !src.isRecycled) src.recycle()
            dst?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    fun upscaleWithModel(
        source: Bitmap,
        params: DspParameters,
        modelId: String,
        modelsDir: String,
        assetManager: AssetManager?,
        prePadding: Int,
        tileAlignment: Int,
        netScaleHint: Int,
        backendMode: Int,
        upscaleMode: UpscaleMode,
        maxOutputDimension: Int = 0,
        maxOutputPixels: Long = 0L,
        onProgress: ((Float) -> Unit)? = null
    ): DspRenderResult {
        validateBitmap(source)
        val safeId = validateModelId(modelId)
        require(!modelsDir.contains('\u0000')) { "Invalid models directory" }
        require(backendMode in 0..1) { "Invalid backend mode: $backendMode" }
        val boundedMaxDim = maxOutputDimension.coerceAtLeast(0)
        val boundedMaxPixels = maxOutputPixels.coerceAtLeast(0L)
        val start = SystemClock.elapsedRealtime()
        val src = ensureArgb8888(source)
        var dst: Bitmap? = null
        try {
            val outSize = computeOutputDimensions(src.width, src.height, params.upscaleFactor, boundedMaxDim, boundedMaxPixels)
            val createdDst = createBitmap(outSize.width, outSize.height)
            dst = createdDst
            val listener = onProgress?.let { cb -> ProgressListener { cb(it) } }
            val code = nativeUpscaleWithModel(
                src,
                createdDst,
                packParams(params),
                safeId,
                modelsDir,
                assetManager,
                prePadding.coerceIn(0, 256),
                tileAlignment.coerceIn(1, 64),
                netScaleHint.coerceIn(0, 8),
                backendMode,
                upscaleMode.ordinal,
                boundedMaxDim,
                boundedMaxPixels,
                listener
            )
            if (code == 0) {
                val reason = nativeGetLastFallbackReason()?.takeIf { it.isNotBlank() }
                throw IllegalStateException(reason ?: "Processing cancelled or failed")
            }
            val backendType = when (code) {
                5 -> BackendType.NEURAL_VULKAN
                4 -> BackendType.NEURAL_CPU
                3 -> BackendType.HYBRID_VULKAN
                2 -> BackendType.HYBRID_CPU
                else -> BackendType.PURE_DSP
            }
            if (upscaleMode != UpscaleMode.PURE_DSP && backendType == BackendType.PURE_DSP) {
                val reason = nativeGetLastFallbackReason()?.takeIf { it.isNotBlank() }
                throw IllegalStateException(reason ?: "Neural inference failed")
            }
            dst = null
            return DspRenderResult(
                bitmap = createdDst,
                renderTimeMs = SystemClock.elapsedRealtime() - start,
                outputWidth = createdDst.width,
                outputHeight = createdDst.height,
                backendType = backendType
            )
        } finally {
            if (src !== source && !src.isRecycled) src.recycle()
            dst?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    fun analyzeBitmap(source: Bitmap): SignalDiagnostics {
        validateBitmap(source)
        val src = ensureArgb8888(source)
        val packed = try {
            nativeAnalyzeBitmap(src)
        } finally {
            if (src !== source && !src.isRecycled) src.recycle()
        }
        if (packed == null || packed.size < 279) {
            return SignalDiagnostics(width = source.width, height = source.height)
        }
        return SignalDiagnostics(
            width = packed[0].toInt(),
            height = packed[1].toInt(),
            waveletNoiseSigma = packed[2],
            laplacianBlurIndex = packed[3],
            shannonEntropyBits = packed[4],
            shadowCrushPercent = packed[5],
            highlightClipPercent = packed[6],
            veilingIndex = packed[7],
            illuminantKelvin = packed[8].toInt(),
            illuminantR = packed[9],
            illuminantG = packed[10],
            illuminantB = packed[11],
            meanLuma = packed[12],
            isGrayscale = packed[13] > 0.5f,
            pyramidEnergy = PyramidEnergy(
                l0Noise = packed[14],
                l1MicroTexture = packed[15],
                l2Structure = packed[16],
                g3Base = packed[17]
            ),
            semanticCoverage = SemanticCoverage(
                skyPercent = packed[18],
                foliagePercent = packed[19],
                skinPercent = packed[20],
                shadowPercent = packed[21],
                edgePercent = packed[22]
            ),
            histogramR = packed.slice(23 until 87),
            histogramG = packed.slice(87 until 151),
            histogramB = packed.slice(151 until 215),
            histogramL = packed.slice(215 until 279)
        )
    }

    private fun ensureArgb8888(bmp: Bitmap): Bitmap {
        if (bmp.config == Bitmap.Config.ARGB_8888 && !bmp.isRecycled) return bmp
        return bmp.copy(Bitmap.Config.ARGB_8888, false)
            ?: throw IllegalStateException("Unable to convert bitmap to ARGB_8888")
    }

    private fun packParams(p: DspParameters): FloatArray = floatArrayOf(
        p.dehazeStrength,
        p.exposureEv,
        p.shadowLift,
        p.highlightRecovery,
        p.contrast,
        p.microTexture,
        p.structuralClarity,
        p.contourSharpen,
        p.denoiseLuma,
        p.denoiseChroma,
        p.jpegRepair,
        p.autoWhiteBalance,
        p.colorStrength,
        p.temperature,
        p.tint,
        p.brighten,
        p.vibrance,
        p.semanticGuidance,
        if (p.grayscaleLock) 1f else 0f,
        p.upscaleFactor.toFloat()
    )

    private fun unpackParams(raw: FloatArray): DspParameters = DspParameters(
        dehazeStrength = raw.getOrElse(0) { 0f },
        exposureEv = raw.getOrElse(1) { 0f },
        shadowLift = raw.getOrElse(2) { 0f },
        highlightRecovery = raw.getOrElse(3) { 0f },
        contrast = raw.getOrElse(4) { 0f },
        microTexture = raw.getOrElse(5) { 0f },
        structuralClarity = raw.getOrElse(6) { 0f },
        contourSharpen = raw.getOrElse(7) { 0f },
        denoiseLuma = raw.getOrElse(8) { 0f },
        denoiseChroma = raw.getOrElse(9) { 0f },
        jpegRepair = raw.getOrElse(10) { 0f },
        autoWhiteBalance = raw.getOrElse(11) { 0f },
        colorStrength = raw.getOrElse(12) { 0f },
        temperature = raw.getOrElse(13) { 0f },
        tint = raw.getOrElse(14) { 0f },
        brighten = raw.getOrElse(15) { 0f },
        vibrance = raw.getOrElse(16) { 0f },
        semanticGuidance = raw.getOrElse(17) { 0.65f },
        grayscaleLock = raw.getOrElse(18) { 0f } > 0.5f,
        upscaleFactor = raw.getOrElse(19) { 2f }.toInt().coerceIn(1, 4)
    )
}
