package com.cineflow.app.worker

import android.content.Context
import com.cineflow.app.data.model.DownloadQuality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Call
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class HlsDownloadResult(
    val outputFile: File,
    val totalBytes: Long
)

private data class HlsVariant(
    val url: String,
    val height: Int,
    val bandwidth: Long
)

private data class HlsByteRange(
    val length: Long,
    val offset: Long
)

private data class HlsKeySpec(
    val method: String,
    val keyUrl: String,
    val explicitIv: ByteArray?
)

private data class HlsInitMap(
    val url: String,
    val byteRange: HlsByteRange?
)

private data class HlsSegment(
    val index: Int,
    val mediaSequence: Long,
    val url: String,
    val byteRange: HlsByteRange?,
    val keySpec: HlsKeySpec?
)

private data class HlsMediaPlaylist(
    val mediaUrl: String,
    val initMap: HlsInitMap?,
    val segments: List<HlsSegment>,
    val isFmp4: Boolean
)

/**
 * Moteur de téléchargement HLS (.m3u8) parallèle maison :
 * - Parse la playlist master selon targetQuality sans DownloadHelper sur le thread principal
 * - Télécharge les segments avec 8 workers OkHttp (tampon 128 Ko), support EXT-X-MAP (fMP4) & AES-128
 * - Watchdog 15s / 8s (<20 Ko/s quand global >= 300 Ko/s) + réduction 8->4->2->1 uniquement sur 429/503
 * - Fusionne en .mp4 / .ts dans filesDir/direct_downloads/ tout en libérant le slot réseau pendant la fusion
 */
object HlsDownloader {
    private const val WORKERS = 8
    private const val BUF = 128 * 1024
    private const val MERGE_BUF = 256 * 1024
    private const val STALL_IDLE_MS = 15_000L
    private const val STALL_SLOW_WINDOW_MS = 8_000L
    private const val MIN_GLOBAL_SPEED_FOR_SLOW_CHECK = 300_000L // 300 Ko/s
    private const val SLOW_WORKER_THRESHOLD_BPS = 20_000L // 20 Ko/s

    private val mergingEpisodes = ConcurrentHashMap.newKeySet<String>()

    fun isMerging(episodeKey: String): Boolean = mergingEpisodes.contains(episodeKey)

    private fun markMerging(episodeKey: String, merging: Boolean) {
        if (merging) mergingEpisodes.add(episodeKey) else mergingEpisodes.remove(episodeKey)
    }

    fun getCompletedFileIfExists(context: Context, episodeKey: String): File? =
        DirectDownloader.getCompletedFileIfExists(context, episodeKey)

    fun deleteFiles(context: Context, episodeKey: String) {
        markMerging(episodeKey, false)
        DirectDownloader.deleteFiles(context, episodeKey)
    }

    private fun tempDirFor(context: Context, episodeKey: String): File =
        File(DirectDownloader.downloadsDir(context), "hls_${DirectDownloader.safeKey(episodeKey)}").apply {
            if (!exists()) mkdirs()
        }

    private fun resolveUri(baseUrl: String, relativeOrAbsolute: String): String {
        val clean = relativeOrAbsolute.trim()
        if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) return clean
        return runCatching { URI(baseUrl).resolve(clean).toString() }.getOrDefault(clean)
    }

    private fun fetchText(
        context: Context,
        episodeKey: String,
        url: String,
        headers: VideoHttpHeaders
    ): String {
        val call = Http.newTrackedCall(
            context = context,
            episodeKey = episodeKey,
            url = url,
            headers = headers
        )
        return try {
            call.execute().use { response ->
                val code = response.code
                val ct = response.header("Content-Type")?.lowercase().orEmpty()
                if (code in listOf(401, 403, 404, 410)) {
                    throw HttpStatusException(code, "Playlist HTTP $code")
                }
                if (ct.contains("text/html")) {
                    throw HttpStatusException(403, "Playlist protégée ou expirée (HTML reçu)")
                }
                if (code !in 200..299) {
                    throw IOException("Playlist HTTP $code")
                }
                val text = response.body?.string().orEmpty()
                if (text.contains("<html", ignoreCase = true) && !text.contains("#EXTM3U", ignoreCase = true)) {
                    throw HttpStatusException(403, "Page HTML reçue au lieu du flux M3U8")
                }
                if (!text.contains("#EXTM3U", ignoreCase = true)) {
                    throw IOException("Playlist M3U8 invalide")
                }
                text
            }
        } finally {
            Http.unregisterCall(episodeKey, call)
        }
    }

    private fun parseMasterVariants(masterText: String, masterUrl: String): List<HlsVariant> {
        val lines = masterText.lineSequence().map { it.trim() }.toList()
        val variants = mutableListOf<HlsVariant>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true)) {
                val bwMatch = Regex("BANDWIDTH=(\\d+)", RegexOption.IGNORE_CASE).find(line)
                val avgBwMatch = Regex("AVERAGE-BANDWIDTH=(\\d+)", RegexOption.IGNORE_CASE).find(line)
                val resMatch = Regex("RESOLUTION=\\d+x(\\d+)", RegexOption.IGNORE_CASE).find(line)

                val bandwidth = (bwMatch?.groupValues?.getOrNull(1)?.toLongOrNull()
                    ?: avgBwMatch?.groupValues?.getOrNull(1)?.toLongOrNull()
                    ?: 0L)
                val height = resMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0

                var j = i + 1
                while (j < lines.size && (lines[j].isEmpty() || lines[j].startsWith("#"))) {
                    j++
                }
                if (j < lines.size) {
                    variants.add(
                        HlsVariant(
                            url = resolveUri(masterUrl, lines[j]),
                            height = height,
                            bandwidth = bandwidth
                        )
                    )
                    i = j
                }
            }
            i++
        }
        return variants
    }

    private fun selectBestVariant(variants: List<HlsVariant>, targetQuality: DownloadQuality): HlsVariant? {
        if (variants.isEmpty()) return null
        if (targetQuality == DownloadQuality.AUTO || targetQuality.maxHeight == Int.MAX_VALUE) {
            return variants.maxWithOrNull(compareBy<HlsVariant>({ it.height }, { it.bandwidth }))
        }
        val maxH = targetQuality.maxHeight
        val underOrEqual = variants.filter { it.height in 1..maxH }
        if (underOrEqual.isNotEmpty()) {
            return underOrEqual.maxWithOrNull(compareBy<HlsVariant>({ it.height }, { it.bandwidth }))
        }
        val withHeight = variants.filter { it.height > 0 }
        if (withHeight.isNotEmpty()) {
            return withHeight.minWithOrNull(compareBy<HlsVariant>({ it.height }, { -it.bandwidth }))
        }
        return variants.maxByOrNull { it.bandwidth }
    }

    private fun parseByteRange(rawSpec: String, lastEndOffset: Long?): HlsByteRange? {
        val clean = rawSpec.trim().removeSurrounding("\"")
        val parts = clean.split("@")
        val length = parts.getOrNull(0)?.trim()?.toLongOrNull() ?: return null
        val explicitOffset = parts.getOrNull(1)?.trim()?.toLongOrNull()
        val offset = explicitOffset ?: (lastEndOffset ?: 0L)
        return HlsByteRange(length = length, offset = offset)
    }

    private fun parseHexIv(raw: String): ByteArray? {
        val hex = raw.trim().removePrefix("0x").removePrefix("0X")
        if (hex.isEmpty() || hex.length > 32) return null
        val padded = hex.padStart(32, '0')
        return ByteArray(16) { idx ->
            padded.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
    }

    private fun sequenceIv(mediaSeq: Long): ByteArray {
        val buf = ByteBuffer.allocate(16)
        buf.putLong(0L)
        buf.putLong(mediaSeq)
        return buf.array()
    }

    private fun parseMediaPlaylist(mediaText: String, mediaUrl: String): HlsMediaPlaylist {
        val lines = mediaText.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        var mediaSequenceBase = 0L
        var initMap: HlsInitMap? = null
        var currentKey: HlsKeySpec? = null
        var pendingByteRange: HlsByteRange? = null
        var lastSegmentRangeEnd: Long? = null
        val segments = mutableListOf<HlsSegment>()

        for (line in lines) {
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:", ignoreCase = true) -> {
                    mediaSequenceBase = line.substringAfter(":").trim().toLongOrNull() ?: 0L
                }
                line.startsWith("#EXT-X-MAP:", ignoreCase = true) -> {
                    val uriMatch = Regex("URI=\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(line)
                    val brMatch = Regex("BYTERANGE=\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(line)
                    val mapUri = uriMatch?.groupValues?.getOrNull(1)
                    if (!mapUri.isNullOrBlank()) {
                        val mapRange = brMatch?.groupValues?.getOrNull(1)?.let { parseByteRange(it, null) }
                        initMap = HlsInitMap(
                            url = resolveUri(mediaUrl, mapUri),
                            byteRange = mapRange
                        )
                    }
                }
                line.startsWith("#EXT-X-KEY:", ignoreCase = true) -> {
                    val method = Regex("METHOD=([^,]+)", RegexOption.IGNORE_CASE)
                        .find(line)?.groupValues?.getOrNull(1)?.trim()?.uppercase().orEmpty()
                    if (method == "NONE" || method.isEmpty()) {
                        currentKey = null
                    } else if (method == "AES-128") {
                        val keyUri = Regex("URI=\"([^\"]+)\"", RegexOption.IGNORE_CASE)
                            .find(line)?.groupValues?.getOrNull(1).orEmpty()
                        val ivRaw = Regex("IV=(0x[0-9a-fA-F]+)", RegexOption.IGNORE_CASE)
                            .find(line)?.groupValues?.getOrNull(1)
                        if (keyUri.isNotBlank()) {
                            currentKey = HlsKeySpec(
                                method = method,
                                keyUrl = resolveUri(mediaUrl, keyUri),
                                explicitIv = ivRaw?.let(::parseHexIv)
                            )
                        }
                    } else {
                        throw IOException("Chiffrement HLS non supporté ($method)")
                    }
                }
                line.startsWith("#EXT-X-BYTERANGE:", ignoreCase = true) -> {
                    val parsed = parseByteRange(line.substringAfter(":"), lastSegmentRangeEnd)
                    if (parsed != null) {
                        pendingByteRange = parsed
                        lastSegmentRangeEnd = parsed.offset + parsed.length
                    }
                }
                line.startsWith("#") -> Unit
                else -> {
                    val idx = segments.size
                    segments.add(
                        HlsSegment(
                            index = idx,
                            mediaSequence = mediaSequenceBase + idx,
                            url = resolveUri(mediaUrl, line),
                            byteRange = pendingByteRange,
                            keySpec = currentKey
                        )
                    )
                    pendingByteRange = null
                }
            }
        }

        val firstSegUrl = segments.firstOrNull()?.url?.lowercase().orEmpty()
        val isFmp4 = initMap != null || firstSegUrl.contains(".m4s") || firstSegUrl.contains(".mp4")
        return HlsMediaPlaylist(
            mediaUrl = mediaUrl,
            initMap = initMap,
            segments = segments,
            isFmp4 = isFmp4
        )
    }

    private fun resolveMediaPlaylist(
        context: Context,
        episodeKey: String,
        m3u8Url: String,
        headers: VideoHttpHeaders,
        targetQuality: DownloadQuality
    ): HlsMediaPlaylist {
        var currentUrl = m3u8Url
        var currentText = fetchText(context, episodeKey, currentUrl, headers)

        // Jusqu'à 2 niveaux de master playlist imbriqués
        repeat(2) {
            if (!currentText.contains("#EXT-X-STREAM-INF", ignoreCase = true)) {
                return@repeat
            }
            val variants = parseMasterVariants(currentText, currentUrl)
            val chosen = selectBestVariant(variants, targetQuality) ?: return@repeat
            currentUrl = chosen.url
            currentText = fetchText(context, episodeKey, currentUrl, headers)
        }

        return parseMediaPlaylist(currentText, currentUrl)
    }

    private fun fetchKeyBytes(
        context: Context,
        episodeKey: String,
        keyUrl: String,
        headers: VideoHttpHeaders,
        cache: ConcurrentHashMap<String, ByteArray>
    ): ByteArray {
        cache[keyUrl]?.let { return it }
        val call = Http.newTrackedCall(
            context = context,
            episodeKey = episodeKey,
            url = keyUrl,
            headers = headers
        )
        return try {
            call.execute().use { response ->
                val code = response.code
                if (code in listOf(401, 403, 404, 410)) {
                    throw HttpStatusException(code, "Clé HLS HTTP $code")
                }
                if (code !in 200..299) {
                    throw IOException("Clé HLS HTTP $code")
                }
                val bytes = response.body?.bytes() ?: throw IOException("Clé AES HLS vide")
                if (bytes.size != 16) {
                    throw IOException("Taille de clé AES invalide (${bytes.size} octets)")
                }
                cache[keyUrl] = bytes
                bytes
            }
        } finally {
            Http.unregisterCall(episodeKey, call)
        }
    }

    private fun downloadInitSegment(
        context: Context,
        episodeKey: String,
        initMap: HlsInitMap,
        headers: VideoHttpHeaders,
        destFile: File
    ): Long {
        if (destFile.exists() && destFile.length() > 0L) return destFile.length()
        val range = initMap.byteRange?.let { "bytes=${it.offset}-${it.offset + it.length - 1L}" }
        val call = Http.newTrackedCall(
            context = context,
            episodeKey = episodeKey,
            url = initMap.url,
            headers = headers,
            rangeHeader = range
        )
        return try {
            call.execute().use { response ->
                val code = response.code
                if (code in listOf(401, 403, 404, 410)) {
                    throw HttpStatusException(code, "Segment init fMP4 HTTP $code")
                }
                if (code !in 200..299 && code != 206) {
                    throw IOException("Segment init fMP4 HTTP $code")
                }
                val tmp = File(destFile.parentFile, "${destFile.name}.part")
                val buf = ByteArray(BUF)
                response.body?.byteStream()?.use { input ->
                    tmp.outputStream().buffered(BUF).use { out ->
                        while (true) {
                            val r = input.read(buf)
                            if (r == -1) break
                            if (r > 0) out.write(buf, 0, r)
                        }
                    }
                } ?: throw IOException("Segment init fMP4 vide")
                if (!tmp.renameTo(destFile)) {
                    tmp.copyTo(destFile, overwrite = true)
                    tmp.delete()
                }
                destFile.length()
            }
        } finally {
            Http.unregisterCall(episodeKey, call)
        }
    }

    suspend fun download(
        context: Context,
        episodeKey: String,
        m3u8Url: String,
        headers: VideoHttpHeaders,
        targetQuality: DownloadQuality,
        onPhaseMerging: suspend () -> Unit,
        onProgress: suspend (percent: Int, downloadedBytes: Long, estimatedTotalBytes: Long, speedBps: Long) -> Unit
    ): HlsDownloadResult = coroutineScope {
        val scope = this

        getCompletedFileIfExists(context, episodeKey)?.let { existing ->
            return@coroutineScope HlsDownloadResult(existing, existing.length())
        }

        val playlist = resolveMediaPlaylist(context, episodeKey, m3u8Url, headers, targetQuality)
        val totalSegments = playlist.segments.size
        if (totalSegments == 0) {
            throw IOException("Aucun segment trouvé dans la playlist HLS")
        }

        val tempDir = tempDirFor(context, episodeKey)
        val initFile = File(tempDir, "init.seg")
        var initBytes = 0L
        if (playlist.initMap != null) {
            initBytes = downloadInitSegment(context, episodeKey, playlist.initMap, headers, initFile)
        }

        val keyCache = ConcurrentHashMap<String, ByteArray>()
        val done: MutableSet<Int> = ConcurrentHashMap.newKeySet()
        var initialBytes = initBytes

        fun segmentFile(idx: Int): File =
            File(tempDir, "seg_${idx.toString().padStart(6, '0')}.bin")

        for (i in 0 until totalSegments) {
            val f = segmentFile(i)
            if (f.exists() && f.length() > 0L) {
                done.add(i)
                initialBytes += f.length()
            }
        }

        val downloaded = AtomicLong(initialBytes)
        val globalSpeedBps = AtomicLong(0L)
        val queue = ConcurrentLinkedQueue<Int>((0 until totalSegments).filter { it !in done })
        val segFailures = AtomicIntegerArray(totalSegments)

        if (queue.isNotEmpty()) {
            val n = minOf(WORKERS, maxOf(1, queue.size))
            val workers = Array(n) { WorkerState() }
            val workerLimit = AtomicInteger(n)
            val successStreak = AtomicInteger(0)

            val monitorJob = launch(Dispatchers.IO) {
                var lastReportAt = System.currentTimeMillis()
                var lastReportBytes = downloaded.get()
                while (isActive) {
                    delay(500L)
                    val now = System.currentTimeMillis()
                    val currentBytes = downloaded.get()
                    val elapsed = (now - lastReportAt).coerceAtLeast(1L)
                    val delta = (currentBytes - lastReportBytes).coerceAtLeast(0L)
                    val bps = (delta * 1000L) / elapsed
                    globalSpeedBps.set(bps)
                    lastReportAt = now
                    lastReportBytes = currentBytes

                    val doneCount = done.size
                    val estimatedTotal = if (doneCount > 0) {
                        ((currentBytes.toDouble() / doneCount.toDouble()) * totalSegments.toDouble()).toLong()
                    } else {
                        currentBytes
                    }
                    val pct = ((doneCount * 98) / totalSegments).coerceIn(0, 98)

                    try {
                        onProgress(pct, currentBytes, estimatedTotal.coerceAtLeast(currentBytes), bps)
                    } catch (ce: CancellationException) {
                        scope.cancel(ce)
                        throw ce
                    }

                    // Watchdog : uniquement couper le socket figé (call.cancel()), sans réduire workerLimit
                    for (ws in workers) {
                        if (ws.activeBlockIdx < 0 || ws.stalledByWatchdog) continue
                        val idleTooLong = now - ws.lastProgressAt >= STALL_IDLE_MS
                        val slowWorker =
                            bps >= MIN_GLOBAL_SPEED_FOR_SLOW_CHECK &&
                                (now - ws.windowStartMs >= STALL_SLOW_WINDOW_MS) &&
                                ws.currentSpeedBps < SLOW_WORKER_THRESHOLD_BPS
                        if (idleTooLong || slowWorker) {
                            ws.stalledByWatchdog = true
                            runCatching { ws.activeCall?.cancel() }
                        }
                    }
                }
            }

            try {
                (0 until n).map { workerIdx ->
                    val ws = workers[workerIdx]
                    async(Dispatchers.IO) {
                        while (true) {
                            ensureActive()
                            while (workerIdx >= workerLimit.get() && !queue.isEmpty()) {
                                delay(250L)
                                ensureActive()
                            }
                            val segIdx = queue.poll() ?: break
                            val seg = playlist.segments[segIdx]
                            try {
                                fetchSegmentWithLocalRetries(
                                    context = context,
                                    episodeKey = episodeKey,
                                    seg = seg,
                                    destFile = segmentFile(segIdx),
                                    headers = headers,
                                    keyCache = keyCache,
                                    downloaded = downloaded,
                                    ws = ws,
                                    workerLimit = workerLimit,
                                    successStreak = successStreak,
                                    isActive = { scope.isActive }
                                )
                                done.add(segIdx)
                                if (successStreak.incrementAndGet() >= 4) {
                                    successStreak.set(0)
                                    workerLimit.updateAndGet { cur -> minOf(n, cur + 1) }
                                }
                            } catch (te: ThrottledBlockException) {
                                val fails = segFailures.incrementAndGet(segIdx)
                                if (fails > 12) {
                                    throw IOException("Serveur HLS saturé (HTTP 429/503 sur segment $segIdx)", te)
                                }
                                queue.offer(segIdx)
                                delay(350L)
                            } catch (re: RequeueBlockException) {
                                val fails = segFailures.incrementAndGet(segIdx)
                                if (fails > 9) {
                                    throw IOException("Échec répété sur le segment HLS $segIdx", re)
                                }
                                queue.offer(segIdx)
                                delay(180L)
                            }
                        }
                    }
                }.awaitAll()
            } finally {
                monitorJob.cancel()
                Http.cancelEpisodeCalls(episodeKey)
                workers.forEach { ws -> runCatching { ws.activeCall?.cancel() } }
            }
        }

        ensureActive()

        // Phase de fusion locale : libérer le slot réseau pour lancer l'épisode suivant immédiatement
        val ext = if (playlist.isFmp4) "mp4" else "ts"
        val finalOut = File(DirectDownloader.downloadsDir(context), "${DirectDownloader.safeKey(episodeKey)}.$ext")
        val finalTmp = File(finalOut.parentFile, "${finalOut.name}.tmp")
        val completeMarker = DirectDownloader.getCompleteMarker(context, episodeKey)

        markMerging(episodeKey, true)
        try {
            onProgress(99, downloaded.get(), downloaded.get(), 0L)
            onPhaseMerging()

            val mergeBuf = ByteArray(MERGE_BUF)
            finalTmp.outputStream().buffered(MERGE_BUF).use { output ->
                if (initFile.exists() && initFile.length() > 0L) {
                    initFile.inputStream().use { input ->
                        while (true) {
                            ensureActive()
                            val r = input.read(mergeBuf)
                            if (r == -1) break
                            if (r > 0) output.write(mergeBuf, 0, r)
                        }
                    }
                }
                for (i in 0 until totalSegments) {
                    ensureActive()
                    val segFile = segmentFile(i)
                    if (!segFile.exists()) {
                        throw IOException("Segment HLS manquant lors de la fusion ($i)")
                    }
                    segFile.inputStream().use { input ->
                        while (true) {
                            ensureActive()
                            val r = input.read(mergeBuf)
                            if (r == -1) break
                            if (r > 0) output.write(mergeBuf, 0, r)
                        }
                    }
                }
            }

            if (finalOut.exists()) finalOut.delete()
            if (!finalTmp.renameTo(finalOut)) {
                finalTmp.copyTo(finalOut, overwrite = true)
                finalTmp.delete()
            }

            val totalBytes = finalOut.length()
            completeMarker.writeText("file=${finalOut.name}\ntotal=$totalBytes")
            runCatching { tempDir.deleteRecursively() }
            onProgress(100, totalBytes, totalBytes, 0L)
            return@coroutineScope HlsDownloadResult(finalOut, totalBytes)
        } finally {
            markMerging(episodeKey, false)
            runCatching { if (finalTmp.exists()) finalTmp.delete() }
        }
    }

    private suspend fun fetchSegmentWithLocalRetries(
        context: Context,
        episodeKey: String,
        seg: HlsSegment,
        destFile: File,
        headers: VideoHttpHeaders,
        keyCache: ConcurrentHashMap<String, ByteArray>,
        downloaded: AtomicLong,
        ws: WorkerState,
        workerLimit: AtomicInteger,
        successStreak: AtomicInteger,
        isActive: () -> Boolean
    ) {
        var localFailures = 0
        while (true) {
            if (!isActive()) throw CancellationException("Download cancelled")
            try {
                fetchSegment(
                    context = context,
                    episodeKey = episodeKey,
                    seg = seg,
                    destFile = destFile,
                    headers = headers,
                    keyCache = keyCache,
                    downloaded = downloaded,
                    ws = ws,
                    workerLimit = workerLimit,
                    successStreak = successStreak,
                    isActive = isActive
                )
                return
            } catch (re: RequeueBlockException) {
                localFailures++
                if (localFailures >= 3) throw re
                delay(140L)
            }
        }
    }

    private fun fetchSegment(
        context: Context,
        episodeKey: String,
        seg: HlsSegment,
        destFile: File,
        headers: VideoHttpHeaders,
        keyCache: ConcurrentHashMap<String, ByteArray>,
        downloaded: AtomicLong,
        ws: WorkerState,
        workerLimit: AtomicInteger,
        successStreak: AtomicInteger,
        isActive: () -> Boolean
    ) {
        if (destFile.exists() && destFile.length() > 0L) return

        val keyBytes = seg.keySpec?.let { spec ->
            fetchKeyBytes(context, episodeKey, spec.keyUrl, headers, keyCache)
        }

        val now0 = System.currentTimeMillis()
        ws.activeBlockIdx = seg.index
        ws.stalledByWatchdog = false
        ws.lastProgressAt = now0
        ws.windowStartMs = now0
        ws.windowBytes = 0L
        ws.currentSpeedBps = 0L

        val rangeHeader = seg.byteRange?.let { "bytes=${it.offset}-${it.offset + it.length - 1L}" }
        val call = Http.newTrackedCall(
            context = context,
            episodeKey = episodeKey,
            url = seg.url,
            headers = headers,
            rangeHeader = rangeHeader
        )
        ws.activeCall = call

        val partFile = File(destFile.parentFile, "${destFile.name}.part")
        var segBytesWritten = 0L

        try {
            call.execute().use { response ->
                val code = response.code
                val ct = response.header("Content-Type")?.lowercase().orEmpty()
                if (code in listOf(401, 403, 404, 410) || ct.contains("text/html")) {
                    throw HttpStatusException(code, "Segment HLS expiré ou bloqué (HTTP $code)")
                }
                if (code == 429 || code == 503) {
                    successStreak.set(0)
                    workerLimit.updateAndGet { cur -> maxOf(1, cur / 2) }
                    throw ThrottledBlockException("Throttled HTTP $code on segment ${seg.index}")
                }
                if (code !in 200..299 && code != 206) {
                    throw RequeueBlockException("Unexpected HTTP $code on segment ${seg.index}")
                }

                val body = response.body ?: throw RequeueBlockException("Empty segment ${seg.index}")
                val rawStream = body.byteStream()
                val readStream = if (keyBytes != null) {
                    val iv = seg.keySpec?.explicitIv ?: sequenceIv(seg.mediaSequence)
                    val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
                        init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(iv))
                    }
                    CipherInputStream(rawStream, cipher)
                } else {
                    rawStream
                }

                val buf = ByteArray(BUF)
                readStream.use { input ->
                    partFile.outputStream().buffered(BUF).use { output ->
                        while (true) {
                            if (!isActive()) throw CancellationException("Download cancelled")
                            if (ws.stalledByWatchdog) {
                                throw RequeueBlockException("Watchdog stalled/slow on segment ${seg.index}")
                            }
                            val read = input.read(buf)
                            if (read == -1) break
                            if (read == 0) continue

                            output.write(buf, 0, read)
                            segBytesWritten += read
                            downloaded.addAndGet(read.toLong())

                            val now = System.currentTimeMillis()
                            ws.lastProgressAt = now
                            ws.windowBytes += read.toLong()
                            val winElapsed = now - ws.windowStartMs
                            if (winElapsed >= 1_000L) {
                                ws.currentSpeedBps = (ws.windowBytes * 1000L) / winElapsed.coerceAtLeast(1L)
                                if (winElapsed >= 4_000L) {
                                    ws.windowStartMs = now
                                    ws.windowBytes = 0L
                                }
                            }
                        }
                    }
                }
            }

            if (partFile.length() <= 0L) {
                throw RequeueBlockException("Segment ${seg.index} vide")
            }

            if (!partFile.renameTo(destFile)) {
                partFile.copyTo(destFile, overwrite = true)
                partFile.delete()
            }
        } catch (ce: CancellationException) {
            if (segBytesWritten > 0L) downloaded.addAndGet(-segBytesWritten)
            runCatching { partFile.delete() }
            throw ce
        } catch (hse: HttpStatusException) {
            if (segBytesWritten > 0L) downloaded.addAndGet(-segBytesWritten)
            runCatching { partFile.delete() }
            throw hse
        } catch (te: ThrottledBlockException) {
            if (segBytesWritten > 0L) downloaded.addAndGet(-segBytesWritten)
            runCatching { partFile.delete() }
            throw te
        } catch (re: RequeueBlockException) {
            if (segBytesWritten > 0L) downloaded.addAndGet(-segBytesWritten)
            runCatching { partFile.delete() }
            throw re
        } catch (io: IOException) {
            if (segBytesWritten > 0L) downloaded.addAndGet(-segBytesWritten)
            runCatching { partFile.delete() }
            if (!isActive()) throw CancellationException("Download cancelled", io)
            throw RequeueBlockException("IO stall on segment ${seg.index}: ${io.message}")
        } finally {
            ws.activeBlockIdx = -1
            ws.activeCall = null
            ws.stalledByWatchdog = false
            Http.unregisterCall(episodeKey, call)
        }
    }
}
