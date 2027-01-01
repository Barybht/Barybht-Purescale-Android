package com.example.dsp

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

data class ImportedImage(
    val file: File,
    val displayName: String,
    val width: Int,
    val height: Int,
    val gpsExif: Map<String, String> = emptyMap()
)

object ImageIoHelper {

    private const val TAG = "ImageIoHelper"
    private const val NCNN_PARAM_MAGIC = "7767517"
    private val MODEL_STEM_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$")
    private val GPS_EXIF_TAGS = arrayOf(
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_PROCESSING_METHOD
    )

    fun importUriToCache(context: Context, uri: Uri, maxDimension: Int = 0): ImportedImage? {
        return try {
            val gpsExif = readGpsExifTags(context, uri)
            val bitmap = decodeUri(context, uri, maxDimension) ?: return null
            val dir = File(context.cacheDir, "inputs").apply { mkdirs() }
            val hasAlpha = bitmap.hasAlpha()
            val ext = if (hasAlpha) "png" else "jpg"
            val outFile = File(dir, "${UUID.randomUUID()}.$ext")
            val w: Int
            val h: Int
            val compressed = try {
                w = bitmap.width
                h = bitmap.height
                FileOutputStream(outFile).use { out ->
                    val fmt = if (hasAlpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                    bitmap.compress(fmt, if (hasAlpha) 100 else 96, out)
                }
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
            if (!compressed) {
                outFile.delete()
                return null
            }
            val name = queryDisplayName(context, uri)
                ?: uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')?.take(28)
                ?: "image_${System.currentTimeMillis() % 10000}"
            ImportedImage(file = outFile, displayName = name, width = w, height = h, gpsExif = gpsExif)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to import uri=$uri", t)
            null
        }
    }

    fun importModelFile(context: Context, uri: Uri): String? {
        return try {
            val rawName = queryRawFileName(context, uri) ?: return null
            val lower = rawName.lowercase()
            val ext = when {
                lower.endsWith(".param") -> ".param"
                lower.endsWith(".bin") -> ".bin"
                else -> return null
            }
            val rawStem = rawName.dropLast(ext.length).replace(Regex("[^a-zA-Z0-9_-]"), "_")
            if (!MODEL_STEM_REGEX.matches(rawStem)) return null

            val modelsDir = File(context.filesDir, "models").apply { mkdirs() }
            val safeName = "$rawStem$ext"
            val target = File(modelsDir, safeName)
            if (target.canonicalFile.parentFile != modelsDir.canonicalFile) return null

            val partFile = File(modelsDir, "$safeName.part")
            if (partFile.canonicalFile.parentFile != modelsDir.canonicalFile) return null

            val copied = context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(partFile).use { output ->
                    input.copyTo(output)
                }
                true
            } ?: false
            if (!copied || partFile.length() == 0L) {
                partFile.delete()
                return null
            }

            if (ext == ".param") {
                val magic = partFile.bufferedReader().use { it.readLine()?.trim() ?: "" }
                if (!magic.startsWith(NCNN_PARAM_MAGIC)) {
                    partFile.delete()
                    return null
                }
            }

            if (target.exists()) target.delete()
            if (!partFile.renameTo(target)) {
                partFile.delete()
                return null
            }
            safeName
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to import model file uri=$uri", t)
            null
        }
    }

    fun decodeFile(file: File, maxDimension: Int = 1800): Bitmap? {
        if (!file.exists()) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)?.let { decoded ->
                val scaled = scaleDownIfNeeded(decoded, maxDimension)
                try {
                    ensureSoftwareArgb(scaled)
                } catch (t: Throwable) {
                    if (!scaled.isRecycled) scaled.recycle()
                    throw t
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "decodeFile failed: ${file.absolutePath}", t)
            null
        }
    }

    fun decodeUri(context: Context, uri: Uri, maxDimension: Int = 1800): Bitmap? {
        val resolver = context.contentResolver

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val source = ImageDecoder.createSource(resolver, uri)
                val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                    val w = info.size.width
                    val h = info.size.height
                    val maxSide = max(w, h)
                    if (maxSide > maxDimension && maxDimension > 0) {
                        val ratio = maxDimension.toFloat() / maxSide.toFloat()
                        decoder.setTargetSize(
                            (w * ratio).roundToInt().coerceAtLeast(1),
                            (h * ratio).roundToInt().coerceAtLeast(1)
                        )
                    }
                }
                return try {
                    ensureSoftwareArgb(decoded)
                } catch (t: Throwable) {
                    if (!decoded.isRecycled) decoded.recycle()
                    throw t
                }
            } catch (t: Throwable) {
                Log.w(TAG, "ImageDecoder failed for $uri, falling back to stream decode", t)
            }
        }

        val decoded = try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            } else {
                null
            }
        } catch (t: Throwable) {
            Log.w(TAG, "stream decode failed for $uri", t)
            null
        } ?: try {
            resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, opts)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "openFileDescriptor decode failed for $uri", t)
            null
        } ?: return null

        val orientMatrix = readExifMatrix(context, uri)
        val oriented = if (orientMatrix != null) {
            try {
                Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, orientMatrix, true).also {
                    if (it !== decoded && !decoded.isRecycled) decoded.recycle()
                }
            } catch (t: Throwable) {
                if (!decoded.isRecycled) decoded.recycle()
                throw t
            }
        } else {
            decoded
        }
        val scaled = scaleDownIfNeeded(oriented, maxDimension)
        return try {
            ensureSoftwareArgb(scaled)
        } catch (t: Throwable) {
            if (!scaled.isRecycled) scaled.recycle()
            throw t
        }
    }

    private fun readExifMatrix(context: Context, uri: Uri): Matrix? = try {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val exif = ExifInterface(stream)
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> Matrix().apply { setScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_180 -> Matrix().apply { setRotate(180f) }
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> Matrix().apply { setScale(1f, -1f) }
                ExifInterface.ORIENTATION_TRANSPOSE -> Matrix().apply {
                    setRotate(90f)
                    postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_90 -> Matrix().apply { setRotate(90f) }
                ExifInterface.ORIENTATION_TRANSVERSE -> Matrix().apply {
                    setRotate(-90f)
                    postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_270 -> Matrix().apply { setRotate(270f) }
                else -> null
            }
        }
    } catch (_: Throwable) {
        null
    }

    private fun readGpsExifTags(context: Context, uri: Uri): Map<String, String> = try {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val exif = ExifInterface(stream)
            buildMap {
                for (tag in GPS_EXIF_TAGS) {
                    val value = exif.getAttribute(tag)
                    if (!value.isNullOrEmpty()) put(tag, value)
                }
            }
        } ?: emptyMap()
    } catch (_: Throwable) {
        emptyMap()
    }

    private fun writeGpsExifToDescriptor(fd: FileDescriptor, gpsExif: Map<String, String>) {
        if (gpsExif.isEmpty()) return
        try {
            val exif = ExifInterface(fd)
            for ((tag, value) in gpsExif) {
                exif.setAttribute(tag, value)
            }
            exif.saveAttributes()
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to preserve GPS EXIF attributes", t)
        }
    }

    private fun writeGpsExifToFile(file: File, gpsExif: Map<String, String>) {
        if (gpsExif.isEmpty()) return
        try {
            val exif = ExifInterface(file.absolutePath)
            for ((tag, value) in gpsExif) {
                exif.setAttribute(tag, value)
            }
            exif.saveAttributes()
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to preserve GPS EXIF attributes on file", t)
        }
    }

    private fun ensureSoftwareArgb(bmp: Bitmap): Bitmap {
        if (bmp.config == Bitmap.Config.ARGB_8888) return bmp
        val copied = bmp.copy(Bitmap.Config.ARGB_8888, false)
            ?: throw IllegalStateException("Failed to convert bitmap to ARGB_8888")
        if (copied !== bmp) bmp.recycle()
        return copied
    }

    fun scaleDownIfNeeded(bitmap: Bitmap, maxDimension: Int, recycleSource: Boolean = true): Bitmap {
        if (maxDimension <= 0) return bitmap
        val maxSide = max(bitmap.width, bitmap.height)
        if (maxSide <= maxDimension) return bitmap
        val ratio = maxDimension.toFloat() / maxSide.toFloat()
        val targetW = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val targetH = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        val scaled = bitmap.scale(targetW, targetH)
        if (recycleSource && scaled !== bitmap && !bitmap.isRecycled) bitmap.recycle()
        return scaled
    }

    fun saveToGallery(
        context: Context,
        bitmap: Bitmap,
        baseName: String,
        format: ExportFormat,
        quality: Int,
        gpsExif: Map<String, String> = emptyMap(),
        removeLocation: Boolean = true
    ): Uri? {
        if (bitmap.isRecycled) return null
        val cleanName = baseName.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32)
        val fileName = "PureScale_${cleanName}_${System.currentTimeMillis()}.${format.extension}"
        val compressFormat = if (format == ExportFormat.PNG) {
            Bitmap.CompressFormat.PNG
        } else {
            Bitmap.CompressFormat.JPEG
        }

        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/PureScale")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            val wrote = resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(compressFormat, quality.coerceIn(50, 100), out)
            } ?: false
            if (!wrote) {
                resolver.delete(uri, null, null)
                return null
            }
            if (!removeLocation && format == ExportFormat.JPEG && gpsExif.isNotEmpty()) {
                resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                    writeGpsExifToDescriptor(pfd.fileDescriptor, gpsExif)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        } catch (t: Throwable) {
            Log.e(TAG, "saveToGallery failed", t)
            resolver.delete(uri, null, null)
            null
        }
    }

    fun createShareIntent(
        context: Context,
        bitmap: Bitmap,
        baseName: String,
        format: ExportFormat,
        quality: Int,
        gpsExif: Map<String, String> = emptyMap(),
        removeLocation: Boolean = true
    ): Intent? {
        if (bitmap.isRecycled) return null
        return try {
            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            exportDir.listFiles()?.forEach { old -> old.delete() }
            val cleanName = baseName.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32)
            val file = File(exportDir, "PureScale_${cleanName}.${format.extension}")
            val compressFormat = if (format == ExportFormat.PNG) {
                Bitmap.CompressFormat.PNG
            } else {
                Bitmap.CompressFormat.JPEG
            }
            val wrote = FileOutputStream(file).use { out ->
                bitmap.compress(compressFormat, quality.coerceIn(50, 100), out)
            }
            if (!wrote) {
                file.delete()
                return null
            }
            if (!removeLocation && format == ExportFormat.JPEG && gpsExif.isNotEmpty()) {
                writeGpsExifToFile(file, gpsExif)
            }
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            Intent(Intent.ACTION_SEND).apply {
                type = format.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "createShareIntent failed", t)
            null
        }
    }

    fun saveResultToCache(context: Context, bitmap: Bitmap): File? {
        if (bitmap.isRecycled) return null
        return try {
            val dir = File(context.cacheDir, "results").apply { mkdirs() }
            val useWebpLossless = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                bitmap.width <= 16383 && bitmap.height <= 16383
            val ext = if (useWebpLossless) "webp" else "png"
            val format = if (useWebpLossless) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.PNG
            val quality = if (useWebpLossless) 0 else 100
            val outFile = File(dir, "${UUID.randomUUID()}.$ext")
            val ok = FileOutputStream(outFile).use { out ->
                bitmap.compress(format, quality, out)
            }
            if (!ok) {
                outFile.delete()
                null
            } else {
                outFile
            }
        } catch (t: Throwable) {
            Log.e(TAG, "saveResultToCache failed", t)
            null
        }
    }

    fun decodeResultFile(file: File, maxDimension: Int = 0): Bitmap? {
        if (!file.exists()) return null
        return try {
            val opts = BitmapFactory.Options().apply {
                if (maxDimension > 0) {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, bounds)
                    if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                        inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
                    }
                }
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = false
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)?.let { decoded ->
                val scaled = scaleDownIfNeeded(decoded, maxDimension)
                try {
                    ensureSoftwareArgb(scaled)
                } catch (t: Throwable) {
                    if (!scaled.isRecycled) scaled.recycle()
                    throw t
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "decodeResultFile failed: ${file.absolutePath}", t)
            null
        }
    }

    fun clearResultCache(context: Context) {
        try {
            File(context.cacheDir, "results").listFiles()?.forEach { it.deleteRecursively() }
        } catch (_: Throwable) {
        }
    }

    fun clearExportCache(context: Context) {
        try {
            File(context.cacheDir, "exports").listFiles()?.forEach { it.deleteRecursively() }
        } catch (_: Throwable) {
        }
    }

    fun pruneOrphanedInputCaches(context: Context, activeFiles: Set<File>) {
        try {
            val activePaths = activeFiles.mapTo(HashSet()) { it.absolutePath }
            File(context.cacheDir, "inputs").listFiles()?.forEach { file ->
                if (file.absolutePath !in activePaths) {
                    file.deleteRecursively()
                }
            }
        } catch (_: Throwable) {
        }
    }

    fun clearTempCaches(context: Context) {
        try {
            File(context.cacheDir, "inputs").listFiles()?.forEach { it.deleteRecursively() }
            File(context.cacheDir, "exports").listFiles()?.forEach { it.deleteRecursively() }
            File(context.cacheDir, "results").listFiles()?.forEach { it.deleteRecursively() }
        } catch (_: Throwable) {
        }
    }

    private fun queryRawFileName(context: Context, uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (_: Throwable) {
        null
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? =
        queryRawFileName(context, uri)?.substringBeforeLast('.')?.take(28)

    private fun calculateInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        if (maxDim <= 0) return 1
        var sample = 1
        val longest = max(width, height)
        while (longest / sample > maxDim * 2) {
            sample *= 2
        }
        return sample
    }
}
