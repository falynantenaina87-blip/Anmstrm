package com.cineflow.app.worker

import android.content.Context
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
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray

class RequeueBlockException(message: String) : RuntimeException(message)

class ThrottledBlockException(message: String) : RuntimeException(message)

class FallbackToSingleStreamException(message: String) : RuntimeException(message)

class HttpStatusException(val code: Int, message: String) : IOException(message)

class WorkerState {
    @Volatile var activeBlockIdx: Int = -1
    @Volatile var lastProgressAt: Long = System.currentTimeMillis()
    @Volatile var windowStartMs: Long = System.currentTimeMillis()
    @Volatile var windowBytes: Long = 0L
    @Volatile var currentSpeedBps: Long = 0L
    @Volatile var stalledByWatchdog: Boolean = false
    @Volatile var activeCall: Call? = null
}

data class DirectVideoSource(
    val streamUrl: String,
    val referer: String = "",
    val userAgent: String = "",
    val origin: String = "",
    val cookie: String = ""
) {
    fun toHeaders(): VideoHttpHeaders = VideoHttpHeaders(
        referer = referer,
        userAgent = userAgent,
        origin = origin,
        cookie = cookie
    )
}

data class DirectDownloadResult(
    val outputFile: File,
    val totalBytes: Long
)

object DirectDownloader {
    private const val BLOCK: Long = 3L * 1024L * 1024L
    private const val WORKERS = 8
    private const val BUF = 128 * 1024
    private const val STALL_IDLE_MS = 25_000L
    private const val STALL_SLOW_WINDOW_MS = 16_000L
    private const val MIN_GLOBAL_SPEED_FOR_SLOW_CHECK = 800_000L // 800 Ko/s
    private const val SLOW_WORKER_THRESHOLD_BPS = 8_000L // 8 Ko/s
    private const val CHECKPOINT_INTERVAL_MS = 1_500L

    fun isAdaptiveStream(url: String): Boolean {
        val lower = url.lowercase()
        return isHlsStream(lower) || isDashStream(lower)
    }

    fun isHlsStream(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains(".m3u8") ||
            lower.contains("master.txt") ||
            lower.contains("playlist.txt")
    }

    fun isDashStream(url: String): Boolean = url.lowercase().contains(".mpd")

    fun safeKey(episodeKey: String): String =
        episodeKey.replace(Regex("[^a-zA-Z0-9._-]"), "_")

    fun downloadsDir(context: Context): File =
        File(context.applicationContext.filesDir, "direct_downloads").apply {
            if (!exists()) mkdirs()
        }

    fun getTargetFile(context: Context, episodeKey: String): File =
        File(downloadsDir(context), "${safeKey(episodeKey)}.mp4")

    private fun getDoneFile(context: Context, episodeKey: String): File =
        File(downloadsDir(context), "${safeKey(episodeKey)}.done")

    private fun getSingleMetaFile(context: Context, episodeKey: String): File =
        File(downloadsDir(context), "${safeKey(episodeKey)}.single.meta")

    fun getCompleteMarker(context: Context, episodeKey: String): File =
        File(downloadsDir(context), "${safeKey(episodeKey)}.complete")

    fun getCompletedFileIfExists(context: Context, episodeKey: String): File? {
        val dir = downloadsDir(context)
        val dirCanonical = runCatching { dir.canonicalPath }.getOrNull() ?: return null
        val marker = getCompleteMarker(context, episodeKey)
        if (!marker.exists()) return null
        val declaredName = runCatching {
            marker.readLines()
                .firstOrNull { it.startsWith("file=") }
                ?.removePrefix("file=")
                ?.trim()
                ?.let { File(it).name }
                ?.takeIf { it.isNotBlank() && !it.startsWith(".") }
        }.getOrNull()
        val candidates = buildList {
            if (!declaredName.isNullOrBlank()) add(File(dir, declaredName))
            add(getTargetFile(context, episodeKey))
            add(File(dir, "${safeKey(episodeKey)}.ts"))
        }
        return candidates.firstOrNull { candidate ->
            runCatching {
                val canonical = candidate.canonicalFile
                canonical.path.startsWith(dirCanonical + File.separator) &&
                    canonical.exists() &&
                    canonical.length() > 0L
            }.getOrDefault(false)
        }
    }

    fun deleteFiles(context: Context, episodeKey: String) {
        val safe = safeKey(episodeKey)
        val dir = downloadsDir(context)
        runCatching { File(dir, "$safe.mp4").delete() }
        runCatching { File(dir, "$safe.mp4.tmp").delete() }
        runCatching { File(dir, "$safe.ts").delete() }
        runCatching { File(dir, "$safe.ts.tmp").delete() }
        runCatching { getDoneFile(context, episodeKey).delete() }
        runCatching { File(dir, "$safe.done.tmp").delete() }
        runCatching { getSingleMetaFile(context, episodeKey).delete() }
        runCatching { getCompleteMarker(context, episodeKey).delete() }
        runCatching { File(dir, "hls_$safe").deleteRecursively() }
    }

    private data class ProbeResult(
        val total: Long,
        val supportsRange: Boolean
    )

    private fun probeSource(context: Context, taskId: String, video: DirectVideoSource): ProbeResult {
        val call = Http.newTrackedCall(
            context = context,
            episodeKey = taskId,
            url = video.streamUrl,
            headers = video.toHeaders(),
            rangeHeader = "bytes=0-0"
        )
        return try {
            call.execute().use { response ->
                val code = response.code
                val ct = response.header("Content-Type")?.lowercase().orEmpty()
                if (code in listOf(401, 403, 404, 410) || ct.contains("text/html")) {
                    throw HttpStatusException(code, "HTTP $code ($ct)")
                }
                if (code !in 200..299 && code != 206) {
                    throw HttpStatusException(code, "HTTP $code")
                }

                val contentRange = response.header("Content-Range").orEmpty()
                val acceptRanges = response.header("Accept-Ranges").orEmpty().lowercase()
                val contentLength = response.header("Content-Length")?.toLongOrNull() ?: (response.body?.contentLength() ?: -1L)

                val totalFromRange = Regex("/(\\d+)\\s*$")
                    .find(contentRange)
                    ?.groupValues
                    ?.getOrNull(1)
                    ?.toLongOrNull() ?: 0L

                val total = if (totalFromRange > 0L) totalFromRange else contentLength.coerceAtLeast(0L)
                val supportsRange = (code == 206 || acceptRanges.contains("bytes")) && totalFromRange > 0L
                ProbeResult(total = total, supportsRange = supportsRange)
            }
        } finally {
            Http.unregisterCall(taskId, call)
        }
    }

    private fun loadCheckpoint(
        doneFile: File,
        outFile: File,
        expectedTotal: Long,
        blocks: Int,
        done: MutableSet<Int>,
        blockWritten: AtomicLongArray
    ) {
        if (!doneFile.exists() || !outFile.exists() || outFile.length() == 0L) {
            doneFile.delete()
            return
        }
        runCatching {
            val lines = doneFile.readLines()
            val header = lines.firstOrNull().orEmpty()
            if (header != "total=$expectedTotal") {
                doneFile.delete()
                return
            }
            for (i in 1 until lines.size) {
                val line = lines[i].trim()
                if (line.isEmpty()) continue
                if (line.startsWith("P:")) {
                    val parts = line.split(":")
                    val idx = parts.getOrNull(1)?.toIntOrNull() ?: continue
                    val written = parts.getOrNull(2)?.toLongOrNull() ?: continue
                    if (idx in 0 until blocks) {
                        val maxLen = blockLength(idx, expectedTotal)
                        val clamped = written.coerceIn(0L, maxLen)
                        if (clamped >= maxLen) {
                            done.add(idx)
                            blockWritten.set(idx, maxLen)
                        } else if (clamped > 0L && idx !in done) {
                            blockWritten.set(idx, clamped)
                        }
                    }
                } else {
                    val idx = line.toIntOrNull() ?: continue
                    if (idx in 0 until blocks) {
                        done.add(idx)
                        blockWritten.set(idx, blockLength(idx, expectedTotal))
                    }
                }
            }
        }
    }

    private fun flushCheckpoint(
        doneFile: File,
        expectedTotal: Long,
        blocks: Int,
        done: Set<Int>,
        blockWritten: AtomicLongArray,
        lock: Any
    ) {
        synchronized(lock) {
            runCatching {
                val sb = StringBuilder()
                sb.append("total=").append(expectedTotal).append('\n')
                for (i in 0 until blocks) {
                    if (i in done) {
                        sb.append(i).append('\n')
                    } else {
                        val partial = blockWritten.get(i)
                        if (partial > 0L) {
                            sb.append("P:").append(i).append(':').append(partial).append('\n')
                        }
                    }
                }
                val tmp = File(doneFile.parentFile, "${doneFile.name}.tmp")
                tmp.writeText(sb.toString())
                if (!tmp.renameTo(doneFile)) {
                    doneFile.writeText(sb.toString())
                    tmp.delete()
                }
            }
        }
    }

    private fun blockLength(idx: Int, total: Long): Long {
        val start = idx.toLong() * BLOCK
        val end = minOf(total - 1L, (idx.toLong() + 1L) * BLOCK - 1L)
        return (end - start + 1L).coerceAtLeast(0L)
    }

    suspend fun parallel(
        context: Context,
        taskId: String,
        video: DirectVideoSource,
        isSuperSpeed: Boolean = false,
        onProgress: suspend (percent: Int, downloadedBytes: Long, totalBytes: Long, speedBps: Long) -> Unit
    ): DirectDownloadResult = coroutineScope {
        val scope = this
        val out = getTargetFile(context, taskId)
        val doneFile = getDoneFile(context, taskId)
        val singleMetaFile = getSingleMetaFile(context, taskId)
        val completeMarker = getCompleteMarker(context, taskId)

        getCompletedFileIfExists(context, taskId)?.let { existing ->
            return@coroutineScope DirectDownloadResult(existing, existing.length())
        }

        completeMarker.delete()

        if (singleMetaFile.exists() && !doneFile.exists() && out.exists() && out.length() > 0L) {
            return@coroutineScope downloadSingleStreamFallback(
                context = context,
                taskId = taskId,
                video = video,
                out = out,
                singleMetaFile = singleMetaFile,
                completeMarker = completeMarker,
                isSuperSpeed = isSuperSpeed,
                onProgress = onProgress,
                isActive = { scope.isActive }
            )
        }

        val probe = probeSource(context, taskId, video)
        val total = probe.total

        if (!probe.supportsRange || total <= 0L) {
            return@coroutineScope downloadSingleStreamFallback(
                context = context,
                taskId = taskId,
                video = video,
                out = out,
                singleMetaFile = singleMetaFile,
                completeMarker = completeMarker,
                isSuperSpeed = isSuperSpeed,
                onProgress = onProgress,
                isActive = { scope.isActive }
            )
        }

        val blocks = ((total + BLOCK - 1L) / BLOCK).toInt().coerceAtLeast(1)
        val done: MutableSet<Int> = ConcurrentHashMap.newKeySet()
        val blockWritten = AtomicLongArray(blocks)
        val blockTotalFailures = AtomicIntegerArray(blocks)
        val checkpointLock = Any()
        val dirtyCheckpoint = AtomicBoolean(false)

        loadCheckpoint(doneFile, out, total, blocks, done, blockWritten)

        var initialBytes = 0L
        for (i in 0 until blocks) {
            initialBytes += blockWritten.get(i)
        }
        val downloaded = AtomicLong(initialBytes)
        val globalSpeedBps = AtomicLong(0L)

        val queue = ConcurrentLinkedQueue<Int>((0 until blocks).filter { it !in done })
        if (queue.isEmpty()) {
            completeMarker.writeText("file=${out.name}\ntotal=$total")
            doneFile.delete()
            onProgress(100, total, total, 0L)
            return@coroutineScope DirectDownloadResult(out, total)
        }

        var fallbackTriggered = false

        try {
            RandomAccessFile(out, "rw").use { raf ->
                if (raf.length() != total) raf.setLength(total)
                val channel: FileChannel = raf.channel

                val n: Int = minOf(WORKERS, maxOf(1, queue.size))
                val workers = Array(n) { WorkerState() }
                val workerLimit = AtomicInteger(n)
                val successStreak = AtomicInteger(0)

                val monitorJob = launch(Dispatchers.IO) {
                    var lastReportAt = System.currentTimeMillis()
                    var lastReportBytes = downloaded.get()
                    var lastCheckpointAt = lastReportAt
                    var lastLockRefreshAt = lastReportAt

                    while (isActive) {
                        delay(500L)
                        val now = System.currentTimeMillis()
                        if (now - lastLockRefreshAt >= 60_000L) {
                            lastLockRefreshAt = now
                            DownloadPowerLocks.refresh(context)
                        }
                        val currentBytes = downloaded.get()
                        val elapsed = (now - lastReportAt).coerceAtLeast(1L)
                        val delta = (currentBytes - lastReportBytes).coerceAtLeast(0L)
                        val bps = (delta * 1000L) / elapsed
                        globalSpeedBps.set(bps)
                        lastReportAt = now
                        lastReportBytes = currentBytes

                        val pct = ((currentBytes * 100L) / total).toInt().coerceIn(0, 99)
                        try {
                            onProgress(pct, currentBytes, total, bps)
                        } catch (ce: CancellationException) {
                            scope.cancel(ce)
                            throw ce
                        }

                        if (now - lastCheckpointAt >= CHECKPOINT_INTERVAL_MS && dirtyCheckpoint.compareAndSet(true, false)) {
                            lastCheckpointAt = now
                            flushCheckpoint(doneFile, total, blocks, done, blockWritten, checkpointLock)
                        }

                        // Watchdog : uniquement couper le socket figé (call.cancel()), sans réduire workerLimit
                        val liveSuperSpeed = com.cineflow.app.data.local.DownloadPreferences.isSuperSpeed(context)
                        for (ws in workers) {
                            if (ws.activeBlockIdx < 0 || ws.stalledByWatchdog) continue
                            val idleTooLong = now - ws.lastProgressAt >= STALL_IDLE_MS
                            val slowWorker = liveSuperSpeed &&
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
                                val idx: Int = queue.poll() ?: break
                                try {
                                    fetchBlockWithLocalRetries(
                                        context = context,
                                        taskId = taskId,
                                        video = video,
                                        channel = channel,
                                        idx = idx,
                                        total = total,
                                        blocks = blocks,
                                        blockWritten = blockWritten,
                                        downloaded = downloaded,
                                        dirtyCheckpoint = dirtyCheckpoint,
                                        ws = ws,
                                        workerLimit = workerLimit,
                                        successStreak = successStreak,
                                        isSuperSpeed = isSuperSpeed,
                                        isActive = { scope.isActive }
                                    )
                                    done.add(idx)
                                    dirtyCheckpoint.set(true)
                                    if (successStreak.incrementAndGet() >= 4) {
                                        successStreak.set(0)
                                        workerLimit.updateAndGet { cur -> minOf(n, cur + 1) }
                                    }
                                } catch (te: ThrottledBlockException) {
                                    // 429/503 : workerLimit déjà réduit dans fetchBlockWithLocalRetries (8->4->2->1)
                                    val fails = blockTotalFailures.incrementAndGet(idx)
                                    if (fails > 12) {
                                        throw IOException("Serveur saturé (HTTP 429/503 répétés sur bloc $idx)", te)
                                    }
                                    queue.offer(idx)
                                    delay(350L)
                                } catch (re: RequeueBlockException) {
                                    val fails = blockTotalFailures.incrementAndGet(idx)
                                    if (fails > 9) {
                                        throw IOException("Connexion instable : échecs répétés sur bloc $idx", re)
                                    }
                                    // Remet le bloc restant en file (reprise exacte à blockWritten[idx])
                                    queue.offer(idx)
                                    delay(180L)
                                }
                            }
                        }
                    }.awaitAll()
                } finally {
                    monitorJob.cancel()
                    Http.cancelEpisodeCalls(taskId)
                    workers.forEach { ws -> runCatching { ws.activeCall?.cancel() } }
                }
            }
        } catch (fb: FallbackToSingleStreamException) {
            fallbackTriggered = true
        } finally {
            if (!fallbackTriggered && done.size < blocks && out.exists()) {
                flushCheckpoint(doneFile, total, blocks, done, blockWritten, checkpointLock)
            }
        }

        if (fallbackTriggered) {
            var contiguousPrefixBytes = 0L
            for (i in 0 until blocks) {
                if (i in done) {
                    contiguousPrefixBytes += blockLength(i, total)
                } else {
                    contiguousPrefixBytes += blockWritten.get(i).coerceIn(0L, blockLength(i, total))
                    break
                }
            }
            doneFile.delete()
            if (contiguousPrefixBytes > 0L && out.exists()) {
                runCatching {
                    RandomAccessFile(out, "rw").use { it.setLength(contiguousPrefixBytes) }
                    singleMetaFile.writeText("total=$total")
                }.onFailure {
                    out.delete()
                    singleMetaFile.delete()
                }
            } else {
                out.delete()
                singleMetaFile.delete()
            }
            return@coroutineScope downloadSingleStreamFallback(
                context = context,
                taskId = taskId,
                video = video,
                out = out,
                singleMetaFile = singleMetaFile,
                completeMarker = completeMarker,
                isSuperSpeed = isSuperSpeed,
                onProgress = onProgress,
                isActive = { scope.isActive }
            )
        }

        completeMarker.writeText("file=${out.name}\ntotal=$total")
        doneFile.delete()
        singleMetaFile.delete()
        onProgress(100, total, total, 0L)
        DirectDownloadResult(out, total)
    }

    private suspend fun fetchBlockWithLocalRetries(
        context: Context,
        taskId: String,
        video: DirectVideoSource,
        channel: FileChannel,
        idx: Int,
        total: Long,
        blocks: Int,
        blockWritten: AtomicLongArray,
        downloaded: AtomicLong,
        dirtyCheckpoint: AtomicBoolean,
        ws: WorkerState,
        workerLimit: AtomicInteger,
        successStreak: AtomicInteger,
        isSuperSpeed: Boolean,
        isActive: () -> Boolean
    ) {
        var localFailures = 0
        while (true) {
            if (!isActive()) throw CancellationException("Download cancelled")
            try {
                fetchBlock(
                    context = context,
                    taskId = taskId,
                    video = video,
                    channel = channel,
                    idx = idx,
                    total = total,
                    blocks = blocks,
                    blockWritten = blockWritten,
                    downloaded = downloaded,
                    dirtyCheckpoint = dirtyCheckpoint,
                    ws = ws,
                    workerLimit = workerLimit,
                    successStreak = successStreak,
                    isSuperSpeed = isSuperSpeed,
                    isActive = isActive
                )
                return
            } catch (re: RequeueBlockException) {
                localFailures++
                if (localFailures >= 3) {
                    throw re
                }
                delay(140L)
            }
        }
    }

    private suspend fun fetchBlock(
        context: Context,
        taskId: String,
        video: DirectVideoSource,
        channel: FileChannel,
        idx: Int,
        total: Long,
        blocks: Int,
        blockWritten: AtomicLongArray,
        downloaded: AtomicLong,
        dirtyCheckpoint: AtomicBoolean,
        ws: WorkerState,
        workerLimit: AtomicInteger,
        successStreak: AtomicInteger,
        isSuperSpeed: Boolean,
        isActive: () -> Boolean
    ) {
        val blockStart = idx.toLong() * BLOCK
        val blockEnd = minOf(total - 1L, (idx.toLong() + 1L) * BLOCK - 1L)
        val expectedLen = (blockEnd - blockStart + 1L).coerceAtLeast(1L)

        var blockReceived = blockWritten.get(idx).coerceIn(0L, expectedLen)
        if (blockReceived >= expectedLen) return

        val resumePos = blockStart + blockReceived

        val now0 = System.currentTimeMillis()
        ws.activeBlockIdx = idx
        ws.stalledByWatchdog = false
        ws.lastProgressAt = now0
        ws.windowStartMs = now0
        ws.windowBytes = 0L
        ws.currentSpeedBps = 0L

        val call = Http.newTrackedCall(
            context = context,
            episodeKey = taskId,
            url = video.streamUrl,
            headers = video.toHeaders(),
            rangeHeader = "bytes=$resumePos-$blockEnd"
        )
        ws.activeCall = call

        try {
            call.execute().use { response ->
                val code = response.code
                val ct = response.header("Content-Type")?.lowercase().orEmpty()
                if (code in listOf(401, 403, 404, 410) || ct.contains("text/html")) {
                    throw HttpStatusException(code, "Lien expiré ou bloqué (HTTP $code)")
                }
                if (code == 429 || code == 503) {
                    successStreak.set(0)
                    workerLimit.updateAndGet { cur -> maxOf(1, cur / 2) }
                    throw ThrottledBlockException("Throttled HTTP $code on block $idx")
                }

                // Vérifier la cohérence des plages Range; repli flux unique si le serveur casse Range en cours de route
                if (code == 200 && (blocks > 1 || resumePos > 0L)) {
                    throw FallbackToSingleStreamException("Le serveur a ignoré Range (HTTP 200) sur bloc $idx")
                }
                if (code == 206) {
                    val cr = response.header("Content-Range").orEmpty()
                    val match = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)", RegexOption.IGNORE_CASE).find(cr)
                    if (match != null) {
                        val crStart = match.groupValues[1].toLongOrNull()
                        val crTotal = match.groupValues[3].toLongOrNull()
                        if (crStart != resumePos || (crTotal != null && crTotal != total)) {
                            throw FallbackToSingleStreamException("Content-Range incohérent ($cr vs bytes=$resumePos-$blockEnd/$total)")
                        }
                    } else if (cr.isNotBlank()) {
                        throw FallbackToSingleStreamException("Content-Range invalide: $cr")
                    }
                } else if (code !in 200..299) {
                    throw RequeueBlockException("Unexpected HTTP $code on block $idx")
                }

                val body = response.body ?: throw RequeueBlockException("Empty response body on block $idx")
                val buf = ByteArray(BUF)

                body.byteStream().use { input ->
                    var paceWindowStartNs = System.nanoTime()
                    while (blockReceived < expectedLen) {
                        if (!isActive()) throw CancellationException("Download cancelled")
                        if (ws.stalledByWatchdog) {
                            throw RequeueBlockException("Watchdog stalled/slow on block $idx at offset $blockReceived")
                        }

                        val toRead = minOf(BUF.toLong(), expectedLen - blockReceived).toInt()
                        val read = input.read(buf, 0, toRead)
                        if (read == -1) break
                        if (read == 0) continue

                        var writePos = blockStart + blockReceived
                        val bb = ByteBuffer.wrap(buf, 0, read)
                        while (bb.hasRemaining()) {
                            val written = channel.write(bb, writePos)
                            writePos += written
                        }

                        blockReceived += read
                        blockWritten.set(idx, blockReceived)
                        downloaded.addAndGet(read.toLong())
                        dirtyCheckpoint.set(true)

                        if (!com.cineflow.app.data.local.DownloadPreferences.isSuperSpeed(context)) {
                            val activeMs = (System.nanoTime() - paceWindowStartNs) / 1_000_000L
                            if (activeMs >= 55L) {
                                val pauseMs = (activeMs * 0.45).toLong().coerceIn(8L, 45L)
                                delay(pauseMs)
                                paceWindowStartNs = System.nanoTime()
                            }
                        } else {
                            paceWindowStartNs = System.nanoTime()
                        }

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

            if (blockReceived < expectedLen) {
                throw RequeueBlockException("Incomplete block $idx ($blockReceived/$expectedLen)")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (hse: HttpStatusException) {
            throw hse
        } catch (fb: FallbackToSingleStreamException) {
            throw fb
        } catch (te: ThrottledBlockException) {
            throw te
        } catch (re: RequeueBlockException) {
            throw re
        } catch (io: IOException) {
            if (!isActive()) throw CancellationException("Download cancelled", io)
            throw RequeueBlockException("IO stall on block $idx at $blockReceived/$expectedLen: ${io.message}")
        } finally {
            ws.activeBlockIdx = -1
            ws.activeCall = null
            ws.stalledByWatchdog = false
            Http.unregisterCall(taskId, call)
        }
    }

    private suspend fun downloadSingleStreamFallback(
        context: Context,
        taskId: String,
        video: DirectVideoSource,
        out: File,
        singleMetaFile: File,
        completeMarker: File,
        isSuperSpeed: Boolean = false,
        onProgress: suspend (percent: Int, downloadedBytes: Long, totalBytes: Long, speedBps: Long) -> Unit,
        isActive: () -> Boolean
    ): DirectDownloadResult {
        val existingLen = if (singleMetaFile.exists() && out.exists() && out.length() > 0L) out.length() else 0L
        val metaTotal = if (singleMetaFile.exists()) {
            runCatching {
                singleMetaFile.readLines()
                    .firstOrNull { it.startsWith("total=") }
                    ?.removePrefix("total=")
                    ?.trim()
                    ?.toLongOrNull() ?: 0L
            }.getOrDefault(0L)
        } else 0L

        if (existingLen > 0L && metaTotal > 0L && existingLen >= metaTotal) {
            completeMarker.writeText("file=${out.name}\ntotal=$existingLen")
            singleMetaFile.delete()
            onProgress(100, existingLen, existingLen, 0L)
            return DirectDownloadResult(out, existingLen)
        }

        var received = 0L
        var totalExpected = metaTotal
        val requestRange = if (existingLen > 0L) "bytes=$existingLen-" else null
        val call = Http.newTrackedCall(
            context = context,
            episodeKey = taskId,
            url = video.streamUrl,
            headers = video.toHeaders(),
            rangeHeader = requestRange
        )
        try {
            call.execute().use { response ->
                val code = response.code
                val ct = response.header("Content-Type")?.lowercase().orEmpty()
                if (code in listOf(401, 403, 404, 410) || ct.contains("text/html")) {
                    throw HttpStatusException(code, "Lien expiré ou bloqué (HTTP $code)")
                }
                if (code == 416 && existingLen > 0L) {
                    if (metaTotal in 1L..existingLen) {
                        completeMarker.writeText("file=${out.name}\ntotal=$existingLen")
                        singleMetaFile.delete()
                        onProgress(100, existingLen, existingLen, 0L)
                        return DirectDownloadResult(out, existingLen)
                    }
                    singleMetaFile.delete()
                    out.delete()
                    throw IOException("Plage HTTP 416 invalide, reprise nécessaire")
                }
                if (code !in 200..299 && code != 206) {
                    throw IOException("HTTP $code")
                }

                val respContentLen = (response.header("Content-Length")?.toLongOrNull()
                    ?: response.body?.contentLength()
                    ?: 0L).coerceAtLeast(0L)

                var appendMode = false
                if (code == 206 && existingLen > 0L) {
                    val cr = response.header("Content-Range").orEmpty()
                    val match = Regex("bytes\\s+(\\d+)-(\\d+|\\*)/(\\d+|\\*)", RegexOption.IGNORE_CASE).find(cr)
                    val crStart = match?.groupValues?.getOrNull(1)?.toLongOrNull()
                    val crTotal = match?.groupValues?.getOrNull(3)?.toLongOrNull()
                    val totalMatches = metaTotal <= 0L || crTotal == null || crTotal == metaTotal
                    if (crStart == existingLen && totalMatches) {
                        appendMode = true
                        received = existingLen
                        totalExpected = crTotal ?: (if (respContentLen > 0L) existingLen + respContentLen else metaTotal)
                    }
                }

                if (!appendMode) {
                    received = 0L
                    totalExpected = respContentLen
                }

                runCatching { singleMetaFile.writeText("total=$totalExpected") }

                val body = response.body ?: throw IOException("Corps de réponse vide")
                val buf = ByteArray(BUF)
                var lastReportAt = System.currentTimeMillis()
                var lastReportBytes = received
                var lastLockRefreshAt = lastReportAt

                val rawOut = FileOutputStream(out, appendMode)
                rawOut.buffered(BUF).use { output ->
                    try {
                        body.byteStream().use { input ->
                            var paceWindowStartNs = System.nanoTime()
                            while (true) {
                                if (!isActive()) throw CancellationException("Download cancelled")
                                val read = input.read(buf)
                                if (read == -1) break
                                if (read == 0) continue
                                output.write(buf, 0, read)
                                received += read

                                if (!com.cineflow.app.data.local.DownloadPreferences.isSuperSpeed(context)) {
                                    val activeMs = (System.nanoTime() - paceWindowStartNs) / 1_000_000L
                                    if (activeMs >= 55L) {
                                        val pauseMs = (activeMs * 0.45).toLong().coerceIn(8L, 45L)
                                        delay(pauseMs)
                                        paceWindowStartNs = System.nanoTime()
                                    }
                                } else {
                                    paceWindowStartNs = System.nanoTime()
                                }

                                val now = System.currentTimeMillis()
                                if (now - lastLockRefreshAt >= 60_000L) {
                                    lastLockRefreshAt = now
                                    DownloadPowerLocks.refresh(context)
                                }
                                val elapsed = now - lastReportAt
                                if (elapsed >= 450L) {
                                    val bps = ((received - lastReportBytes) * 1000L) / elapsed.coerceAtLeast(1L)
                                    val pct = if (totalExpected > 0L) {
                                        ((received * 100L) / totalExpected).toInt().coerceIn(0, 99)
                                    } else 0
                                    lastReportAt = now
                                    lastReportBytes = received
                                    onProgress(pct, received, totalExpected.coerceAtLeast(received), bps)
                                }
                            }
                        }
                    } finally {
                        runCatching { output.flush() }
                    }
                }
            }
        } finally {
            Http.unregisterCall(taskId, call)
        }

        val finalSize = if (received > 0L) received else totalExpected
        completeMarker.writeText("file=${out.name}\ntotal=$finalSize")
        singleMetaFile.delete()
        onProgress(100, finalSize, finalSize, 0L)
        return DirectDownloadResult(out, finalSize)
    }
}
