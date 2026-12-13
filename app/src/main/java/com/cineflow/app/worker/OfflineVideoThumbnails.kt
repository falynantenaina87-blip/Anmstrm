package com.cineflow.app.worker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Extrait et met en cache une vignette (affiche) directement depuis le fichier vidéo hors-ligne local
 * via MediaMetadataRetriever (0 octet réseau, 0 appel TMDB).
 */
object OfflineVideoThumbnails {
    private val memoryCache = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    private fun thumbsDir(context: Context): File =
        File(context.applicationContext.cacheDir, "offline_thumbs").apply {
            if (!exists()) mkdirs()
        }

    private fun thumbFileFor(context: Context, episodeKey: String): File =
        File(thumbsDir(context), "${DirectDownloader.safeKey(episodeKey)}.jpg")

    fun deleteThumbnail(context: Context, episodeKey: String) {
        if (episodeKey.isBlank()) return
        memoryCache.remove(episodeKey)
        runCatching { thumbFileFor(context, episodeKey).delete() }
    }

    private fun resolveExistingVideoFile(
        context: Context,
        episodeKey: String,
        localFilePath: String
    ): File? {
        if (localFilePath.isNotBlank() && !localFilePath.startsWith("http", ignoreCase = true)) {
            val clean = localFilePath.removePrefix("file://").trim()
            val confined = runCatching {
                val f = File(clean).canonicalFile
                val allowedRoots = listOfNotNull(
                    runCatching { context.applicationContext.filesDir.canonicalPath }.getOrNull(),
                    runCatching { context.applicationContext.cacheDir.canonicalPath }.getOrNull()
                )
                if (allowedRoots.any { f.path.startsWith(it + File.separator) } && f.exists() && f.length() > 0L) {
                    f
                } else {
                    null
                }
            }.getOrNull()
            if (confined != null) return confined
        }
        return DirectDownloader.getCompletedFileIfExists(context, episodeKey)
    }

    suspend fun getOrExtractThumbnail(
        context: Context,
        episodeKey: String,
        localFilePath: String
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (episodeKey.isBlank()) return@withContext null

        memoryCache.get(episodeKey)?.let { cached ->
            if (!cached.isRecycled) return@withContext cached
            memoryCache.remove(episodeKey)
        }

        val diskFile = thumbFileFor(context, episodeKey)
        if (diskFile.exists() && diskFile.length() > 512L) {
            val decoded = runCatching { BitmapFactory.decodeFile(diskFile.absolutePath) }.getOrNull()
            if (decoded != null) {
                memoryCache.put(episodeKey, decoded)
                return@withContext decoded
            }
            runCatching { diskFile.delete() }
        }

        val videoFile = resolveExistingVideoFile(context, episodeKey, localFilePath)
            ?: return@withContext null

        val extracted = extractFrameBitmap(videoFile) ?: return@withContext null
        memoryCache.put(episodeKey, extracted)
        runCatching {
            FileOutputStream(diskFile).use { out ->
                extracted.compress(Bitmap.CompressFormat.JPEG, 84, out)
            }
        }
        extracted
    }

    private fun extractFrameBitmap(videoFile: File): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(videoFile.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L)
                ?: 0L

            val targetUs = if (durationMs > 2_000L) {
                (durationMs * 150L).coerceIn(4_000_000L, 45_000_000L)
            } else {
                10_000_000L
            }

            val raw = fetchScaledOrFallback(retriever, targetUs)
                ?: fetchScaledOrFallback(retriever, 1_500_000L)
                ?: fetchScaledOrFallback(retriever, 0L)
            raw
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun fetchScaledOrFallback(retriever: MediaMetadataRetriever, timeUs: Long): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val scaled = runCatching {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    360,
                    204
                )
            }.getOrNull()
            if (scaled != null) return scaled
        }

        val full = runCatching {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }.getOrNull() ?: return null

        val maxW = 360
        if (full.width <= maxW || full.width <= 0 || full.height <= 0) return full
        val targetH = ((full.height.toFloat() / full.width.toFloat()) * maxW).toInt().coerceAtLeast(1)
        val resized = runCatching { Bitmap.createScaledBitmap(full, maxW, targetH, true) }.getOrNull()
        if (resized != null && resized !== full) {
            full.recycle()
            return resized
        }
        return full
    }
}
