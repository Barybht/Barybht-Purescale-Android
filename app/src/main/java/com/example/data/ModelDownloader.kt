package com.example.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import android.os.SystemClock
import com.example.R
import com.example.dsp.ModelSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicReference

object ModelDownloader {

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val MAX_REDIRECTS = 6
    private const val BUFFER_BYTES = 32 * 1024
    private const val MAX_PARAM_BYTES = 2L * 1024L * 1024L
    private const val MAX_BIN_BYTES = 512L * 1024L * 1024L
    private const val NCNN_PARAM_MAGIC = "7767517"
    private val MODEL_ID_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$")

    sealed class Result {
        data object Success : Result()
        data object Cancelled : Result()
        data class Failed(val message: String) : Result()
    }

    fun isOnUnmeteredWifi(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    fun hasNetworkConnection(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun cleanupOrphanedParts(context: Context, activeModelIds: Set<String> = emptySet()) {
        try {
            val dir = File(context.filesDir, "models")
            if (!dir.exists()) return
            dir.listFiles()?.forEach { file ->
                val name = file.name
                val stem = when {
                    name.endsWith(".param.part") -> name.removeSuffix(".param.part")
                    name.endsWith(".bin.part") -> name.removeSuffix(".bin.part")
                    name.endsWith(".param.bak") -> name.removeSuffix(".param.bak")
                    name.endsWith(".bin.bak") -> name.removeSuffix(".bin.bak")
                    else -> null
                }
                if (stem != null && stem !in activeModelIds) {
                    file.delete()
                }
            }
        } catch (_: Throwable) {
        }
    }

    fun deleteModel(context: Context, modelId: String): Boolean {
        if (!MODEL_ID_REGEX.matches(modelId)) return false
        val dir = File(context.filesDir, "models")
        val param = File(dir, "$modelId.param")
        val bin = File(dir, "$modelId.bin")
        File(dir, "$modelId.param.part").delete()
        File(dir, "$modelId.bin.part").delete()
        val deletedParam = !param.exists() || param.delete()
        val deletedBin = !bin.exists() || bin.delete()
        return deletedParam && deletedBin
    }

    suspend fun downloadModel(
        context: Context,
        model: ModelSpec,
        wifiOnly: Boolean,
        isCancelled: () -> Boolean,
        activeConnectionRef: AtomicReference<HttpURLConnection?>? = null,
        onProgress: (Float) -> Unit
    ): Result {
        if (!MODEL_ID_REGEX.matches(model.id) || !model.isDownloadable) {
            return Result.Failed(context.getString(R.string.err_no_download_url, model.name))
        }
        if (!hasNetworkConnection(context)) {
            return Result.Failed(context.getString(R.string.err_no_internet))
        }
        if (wifiOnly && !isOnUnmeteredWifi(context)) {
            return Result.Failed(context.getString(R.string.err_wifi_required))
        }

        val modelsDir = File(context.filesDir, "models").apply { mkdirs() }
        val neededBytes = ((model.sizeMb * 1024f * 1024f * 1.25f).toLong()).coerceAtLeast(8L * 1024L * 1024L)
        val availBytes = try {
            StatFs(modelsDir.absolutePath).availableBytes
        } catch (_: Throwable) {
            Long.MAX_VALUE
        }
        if (availBytes < neededBytes) {
            return Result.Failed(context.getString(R.string.err_download_storage, model.name))
        }
        val paramTarget = File(modelsDir, "${model.id}.param")
        val binTarget = File(modelsDir, "${model.id}.bin")
        val paramPart = File(modelsDir, "${model.id}.param.part")
        val binPart = File(modelsDir, "${model.id}.bin.part")

        return try {
            onProgress(0.01f)
            val paramOk = downloadFile(
                urlStr = model.paramUrl,
                dest = paramPart,
                maxBytes = MAX_PARAM_BYTES,
                isCancelled = isCancelled,
                activeConnectionRef = activeConnectionRef,
                onByteProgress = { done, total ->
                    val frac = if (total > 0L) (done.toFloat() / total.toFloat()) else 0.5f
                    onProgress((frac * 0.04f).coerceIn(0.01f, 0.04f))
                }
            )
            if (paramOk == FileOutcome.CANCELLED) {
                paramPart.delete()
                return Result.Cancelled
            }
            if (paramOk != FileOutcome.OK) {
                paramPart.delete()
                return Result.Failed(context.getString(R.string.err_graph_download, model.name))
            }

            // Verify ncnn param magic and layer/blob count header before downloading weights.
            val paramLines = paramPart.bufferedReader().use { reader ->
                val collected = ArrayList<String>(2)
                while (collected.size < 2) {
                    val line = reader.readLine()?.trim() ?: break
                    if (line.isNotEmpty()) collected.add(line)
                }
                collected
            }
            if (!isValidParamHeader(paramLines)) {
                paramPart.delete()
                return Result.Failed(context.getString(R.string.err_graph_invalid, model.name))
            }

            val binOk = downloadFile(
                urlStr = model.binUrl,
                dest = binPart,
                maxBytes = MAX_BIN_BYTES,
                rejectTextContent = true,
                isCancelled = isCancelled,
                activeConnectionRef = activeConnectionRef,
                onByteProgress = { done, total ->
                    val fallbackTotal = (model.sizeMb * 1024f * 1024f).toLong().coerceAtLeast(1L)
                    val denom = if (total > 0L) total else fallbackTotal
                    val frac = (done.toFloat() / denom.toFloat()).coerceIn(0f, 1f)
                    onProgress(0.04f + frac * 0.96f)
                }
            )
            if (binOk == FileOutcome.CANCELLED) {
                paramPart.delete()
                binPart.delete()
                return Result.Cancelled
            }
            val minExpectedBinBytes = if (model.sizeMb >= 1f) {
                (model.sizeMb * 1024f * 1024f * 0.5f).toLong().coerceAtLeast(1024L)
            } else {
                1024L
            }
            if (binOk != FileOutcome.OK || binPart.length() < minExpectedBinBytes || looksLikeTextPayload(binPart)) {
                paramPart.delete()
                binPart.delete()
                return Result.Failed(context.getString(R.string.err_weights_download, model.name))
            }

            // Back up any installed model before moving new files in so a failed rename cannot destroy working weights.
            val paramBak = File(modelsDir, "${model.id}.param.bak")
            val binBak = File(modelsDir, "${model.id}.bin.bak")
            paramBak.delete()
            binBak.delete()
            val hadOldParam = paramTarget.exists() && paramTarget.renameTo(paramBak)
            val hadOldBin = binTarget.exists() && binTarget.renameTo(binBak)

            val movedParam = paramPart.renameTo(paramTarget)
            val movedBin = movedParam && binPart.renameTo(binTarget)
            if (!movedParam || !movedBin) {
                paramPart.delete()
                binPart.delete()
                if (movedParam) paramTarget.delete()
                if (hadOldParam) paramBak.renameTo(paramTarget)
                if (hadOldBin) binBak.renameTo(binTarget)
                return Result.Failed(context.getString(R.string.err_weights_save, model.name))
            }
            paramBak.delete()
            binBak.delete()
            onProgress(1f)
            Result.Success
        } catch (t: Throwable) {
            paramPart.delete()
            binPart.delete()
            if (isCancelled() || t is CancellationException) {
                Result.Cancelled
            } else {
                Result.Failed(t.message ?: context.getString(R.string.err_download_failed))
            }
        }
    }

    private enum class FileOutcome { OK, CANCELLED, FAILED }

    private fun isValidParamHeader(lines: List<String>): Boolean {
        if (lines.size < 2) return false
        if (!lines[0].startsWith(NCNN_PARAM_MAGIC)) return false
        val counts = lines[1].split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (counts.size < 2) return false
        val layerCount = counts[0].toIntOrNull() ?: return false
        val blobCount = counts[1].toIntOrNull() ?: return false
        return layerCount > 0 && blobCount > 0
    }

    private fun looksLikeTextPayload(file: File): Boolean {
        return try {
            val head = ByteArray(16)
            val n = file.inputStream().use { it.read(head) }
            if (n < 4) return true
            val prefix = String(head, 0, n, Charsets.US_ASCII).trimStart()
            prefix.startsWith("<") ||
                prefix.startsWith("{") ||
                prefix.startsWith("<!DO", ignoreCase = true) ||
                prefix.startsWith("Not Found", ignoreCase = true)
        } catch (_: Throwable) {
            true
        }
    }

    private suspend fun downloadFile(
        urlStr: String,
        dest: File,
        maxBytes: Long,
        rejectTextContent: Boolean = false,
        isCancelled: () -> Boolean,
        activeConnectionRef: AtomicReference<HttpURLConnection?>?,
        onByteProgress: (Long, Long) -> Unit
    ): FileOutcome {
        var currentUrl = urlStr
        var redirects = 0
        var conn: HttpURLConnection? = null
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                if (isCancelled()) return FileOutcome.CANCELLED

                val url = URL(currentUrl)
                if (url.protocol != "https") {
                    throw IOException("Only HTTPS downloads are supported")
                }
                conn = (url.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "PureScale-Android/1.0")
                }
                activeConnectionRef?.set(conn)
                if (isCancelled()) return FileOutcome.CANCELLED
                val code = conn.responseCode
                if (code in 301..308) {
                    val location = conn.getHeaderField("Location") ?: return FileOutcome.FAILED
                    activeConnectionRef?.compareAndSet(conn, null)
                    conn.disconnect()
                    conn = null
                    if (++redirects > MAX_REDIRECTS) return FileOutcome.FAILED
                    currentUrl = URL(url, location).toString()
                    continue
                }
                if (code !in 200..299) return FileOutcome.FAILED

                if (rejectTextContent) {
                    val contentType = conn.contentType?.lowercase() ?: ""
                    if (contentType.startsWith("text/") || contentType.contains("json") || contentType.contains("html")) {
                        return FileOutcome.FAILED
                    }
                }

                val total = conn.contentLengthLong
                if (total > maxBytes) return FileOutcome.FAILED
                var downloaded = 0L
                var lastReportMs = 0L
                val buf = ByteArray(BUFFER_BYTES)

                conn.inputStream.use { input ->
                    FileOutputStream(dest).use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            if (isCancelled()) return FileOutcome.CANCELLED
                            val read = input.read(buf)
                            if (read < 0) break
                            if (read == 0) continue
                            downloaded += read
                            if (downloaded > maxBytes) return FileOutcome.FAILED
                            output.write(buf, 0, read)
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastReportMs >= 80L || (total > 0 && downloaded >= total)) {
                                lastReportMs = now
                                onByteProgress(downloaded, total)
                            }
                        }
                        output.flush()
                    }
                }
                // Reject truncated responses when the server advertises an exact Content-Length.
                if (total > 0L && downloaded != total) {
                    return FileOutcome.FAILED
                }
                if (downloaded <= 0L) {
                    return FileOutcome.FAILED
                }
                onByteProgress(downloaded, total)
                return FileOutcome.OK
            }
        } finally {
            if (conn != null) {
                activeConnectionRef?.compareAndSet(conn, null)
                conn.disconnect()
            }
        }
    }
}
