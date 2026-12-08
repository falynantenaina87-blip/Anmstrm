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
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class RequeueBlockException(message: String) : RuntimeException(message)

class HttpStatusException(val code: Int, message: String) : IOException(message)

class WorkerState {
    @Volatile var activeBlockIdx: Int = -1
    @Volatile var lastProgressAt: Long = System.currentTimeMillis()
    @Volatile var windowStartMs: Long = System.currentTimeMillis()
    @Volatile var windowBytes: Long = 0L
    @Volatile var currentSpeedBps: Long = 0L
    @Volatile var stalledByWatchdog: Boolean = false
    @Volatile var activeConnection: HttpURLConnection? = null
}

data class DirectVideoSource(
    val streamUrl: String,
    val referer: String = "",
    val userAgent: String = "",
    val origin: String = "",
    val cookie: String = ""
)

data class DirectDownloadResult(
    val outputFile: File,
    val totalBytes: Long
)

object DirectDownloader {
    private const val BLOCK: Long = 3L * 1024L * 1024L
    private const val WORKERS = 8
    private const val BUF = 128 * 1024
    private const val STALL_IDLE_MS = 15_000L
    private const val STALL_SLOW_WINDOW_MS = 8_000L
    private const val MIN_GLOBAL_SPEED_FOR_SLOW_CHECK = 300_000L // 300 Ko/s
    private const val SLOW_WORKER_THRESHOLD_BPS = 20_000L // 20 Ko/s

    private const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    fun isAdaptiveStream(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains(".m3u8") || lower.contains(".mpd")
    }

    private fun safeKey(episodeKey: String): String =
        episodeKey.replace(Regex("[^a-zA-Z0-9._-]"), "_")

    private fun downloadsDir(context: Context): File =
        File(context.applicationContext.filesDir, "direct_downloads").apply {
            if (!exists()) mkdirs()
        }

    fun getTargetFile(context: Context, episodeKey: String): File =
        File(downloadsDir(context), "${safeKey(episodeKey)}.mp4")

    private fun getDoneFile(context: Context, episodeKey: String): File =
        File(downloadsDir(context), "${safeKey(episodeKey)}.done")

    private fun getCompleteMarker(context: Context, episodeKey: String): File =
        File(downloadsDir(context), "${safeKey(episodeKey)}.complete")

    fun getCompletedFileIfExists(context: Context, episodeKey: String): File? {
        val out = getTargetFile(context, episodeKey)
        val marker = getCompleteMarker(context, episodeKey)
        return if (marker.exists() && out.exists() && out.length() > 0L) out else null
    }

    fun deleteFiles(context: Context, episodeKey: String) {
        runCatching { getTargetFile(context, episodeKey).delete() }
        runCatching { getDoneFile(context, episodeKey).delete() }
        runCatching { getCompleteMarker(context, episodeKey).delete() }
    }

    private fun applyHeaders(conn: HttpURLConnection, context: Context, video: DirectVideoSource) {
        val cfCookie = CloudflareSessionStore.getCookie(context, video.streamUrl)
        val cfUa = CloudflareSessionStore.getUserAgent(context, video.streamUrl)
        val effectiveUa = video.userAgent.ifBlank { cfUa }.ifBlank { DEFAULT_UA }
        val effectiveCookie = listOf(video.cookie, cfCookie)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString("; ")

        conn.connectTimeout = 15_000
        conn.readTimeout = STALL_IDLE_MS.toInt()
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", effectiveUa)
        conn.setRequestProperty("Accept-Language", "fr-FR,fr;q=0.9,en-US;q=0.8,en;q=0.7")
        conn.setRequestProperty("Connection", "keep-alive")
        if (video.referer.isNotBlank()) conn.setRequestProperty("Referer", video.referer)
        if (video.origin.isNotBlank()) conn.setRequestProperty("Origin", video.origin)
        if (effectiveCookie.isNotBlank()) conn.setRequestProperty("Cookie", effectiveCookie)
    }

    private data class ProbeResult(
        val total: Long,
        val supportsRange: Boolean
    )

    private fun probeSource(context: Context, video: DirectVideoSource): ProbeResult {
        val conn = (URL(video.streamUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Range", "bytes=0-0")
            applyHeaders(this, context, video)
        }
        return try {
            val code = conn.responseCode
            val ct = conn.contentType?.lowercase().orEmpty()
            if (code in listOf(401, 403, 404, 410) || ct.contains("text/html")) {
                throw HttpStatusException(code, "HTTP $code ($ct)")
            }
            if (code !in 200..299 && code != 206) {
                throw HttpStatusException(code, "HTTP $code")
            }

            val contentRange = conn.getHeaderField("Content-Range").orEmpty()
            val acceptRanges = conn.getHeaderField("Accept-Ranges").orEmpty().lowercase()
            val contentLength = conn.contentLengthLong

            val totalFromRange = Regex("/(\\d+)\\s*$")
                .find(contentRange)
                ?.groupValues
                ?.getOrNull(1)
                ?.toLongOrNull() ?: 0L

            val total = if (totalFromRange > 0L) totalFromRange else contentLength.coerceAtLeast(0L)
            val supportsRange = (code == 206 || acceptRanges.contains("bytes")) && totalFromRange > 0L
            ProbeResult(total = total, supportsRange = supportsRange)
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun loadDoneBlocks(doneFile: File, expectedTotal: Long, blocks: Int): MutableSet<Int> {
        val done: MutableSet<Int> = ConcurrentHashMap.newKeySet()
        if (!doneFile.exists()) return done
        runCatching {
            val lines = doneFile.readLines()
            val header = lines.firstOrNull().orEmpty()
            if (header != "total=$expectedTotal") {
                doneFile.delete()
                return done
            }
            for (i in 1 until lines.size) {
                val idx = lines[i].trim().toIntOrNull() ?: continue
                if (idx in 0 until blocks) done.add(idx)
            }
        }
        return done
    }

    private fun persistDoneBlock(doneFile: File, expectedTotal: Long, idx: Int, lock: Any) {
        synchronized(lock) {
            runCatching {
                if (!doneFile.exists()) {
                    doneFile.writeText("total=$expectedTotal\n$idx\n")
                } else {
                    doneFile.appendText("$idx\n")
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
        onProgress: suspend (percent: Int, downloadedBytes: Long, totalBytes: Long, speedBps: Long) -> Unit
    ): DirectDownloadResult = coroutineScope {
        val scope = this
        val out = getTargetFile(context, taskId)
        val doneFile = getDoneFile(context, taskId)
        val completeMarker = getCompleteMarker(context, taskId)

        getCompletedFileIfExists(context, taskId)?.let { existing ->
            return@coroutineScope DirectDownloadResult(existing, existing.length())
        }

        completeMarker.delete()

        val probe = probeSource(context, video)
        val total = probe.total

        if (!probe.supportsRange || total <= 0L) {
            return@coroutineScope downloadSingleStreamFallback(
                context = context,
                video = video,
                out = out,
                completeMarker = completeMarker,
                onProgress = onProgress,
                isActive = { scope.isActive }
            )
        }

        val blocks = ((total + BLOCK - 1L) / BLOCK).toInt().coerceAtLeast(1)
        val done = loadDoneBlocks(doneFile, total, blocks)
        val doneLock = Any()

        val initialBytes = done.sumOf { blockLength(it, total) }
        val downloaded = AtomicLong(initialBytes)
        val globalSpeedBps = AtomicLong(0L)

        val queue = ConcurrentLinkedQueue<Int>((0 until blocks).filter { it !in done })
        if (queue.isEmpty()) {
            completeMarker.writeText("total=$total")
            doneFile.delete()
            onProgress(100, total, total, 0L)
            return@coroutineScope DirectDownloadResult(out, total)
        }

        RandomAccessFile(out, "rw").use { raf ->
            if (raf.length() != total) raf.setLength(total)
            val channel: FileChannel = raf.channel

            val n: Int = minOf(WORKERS, maxOf(1, queue.size))
            val workers = Array(n) { WorkerState() }
            val workerLimit = AtomicInteger(n)
            val consecutiveRequeues = AtomicInteger(0)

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

                    val pct = ((currentBytes * 100L) / total).toInt().coerceIn(0, 99)
                    try {
                        onProgress(pct, currentBytes, total, bps)
                    } catch (ce: CancellationException) {
                        scope.cancel(ce)
                        throw ce
                    }

                    val gSpeed = bps
                    for (ws in workers) {
                        if (ws.activeBlockIdx < 0 || ws.stalledByWatchdog) continue
                        val idleTooLong = now - ws.lastProgressAt >= STALL_IDLE_MS
                        val slowWorker =
                            gSpeed >= MIN_GLOBAL_SPEED_FOR_SLOW_CHECK &&
                                (now - ws.windowStartMs >= STALL_SLOW_WINDOW_MS) &&
                                ws.currentSpeedBps < SLOW_WORKER_THRESHOLD_BPS
                        if (idleTooLong || slowWorker) {
                            ws.stalledByWatchdog = true
                            workerLimit.updateAndGet { cur -> if (cur > 2) cur - 1 else cur }
                            runCatching { ws.activeConnection?.disconnect() }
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
                                fetchBlock(
                                    context = context,
                                    video = video,
                                    channel = channel,
                                    idx = idx,
                                    total = total,
                                    downloaded = downloaded,
                                    ws = ws,
                                    workerLimit = workerLimit,
                                    maxWorkers = n
                                ) { scope.isActive }
                                done.add(idx)
                                consecutiveRequeues.set(0)
                                persistDoneBlock(doneFile, total, idx, doneLock)
                            } catch (re: RequeueBlockException) {
                                val requeues = consecutiveRequeues.incrementAndGet()
                                if (requeues > maxOf(24, blocks * 3)) {
                                    throw IOException("Connexion instable : trop de réallocations de blocs ($requeues)", re)
                                }
                                queue.offer(idx) // remet le bloc bloqué pour qu'un worker rapide le prenne
                                delay(180L)
                            }
                        }
                    }
                }.awaitAll()
            } finally {
                monitorJob.cancel()
                workers.forEach { ws -> runCatching { ws.activeConnection?.disconnect() } }
            }
        }

        completeMarker.writeText("total=$total")
        doneFile.delete()
        onProgress(100, total, total, 0L)
        DirectDownloadResult(out, total)
    }

    private fun fetchBlock(
        context: Context,
        video: DirectVideoSource,
        channel: FileChannel,
        idx: Int,
        total: Long,
        downloaded: AtomicLong,
        ws: WorkerState,
        workerLimit: AtomicInteger,
        maxWorkers: Int,
        isActive: () -> Boolean
    ) {
        val blockStart = idx.toLong() * BLOCK
        val blockEnd = minOf(total - 1L, (idx.toLong() + 1L) * BLOCK - 1L)
        val expectedLen = (blockEnd - blockStart + 1L).coerceAtLeast(1L)

        val now0 = System.currentTimeMillis()
        ws.activeBlockIdx = idx
        ws.stalledByWatchdog = false
        ws.lastProgressAt = now0
        ws.windowStartMs = now0
        ws.windowBytes = 0L
        ws.currentSpeedBps = 0L

        var blockReceived = 0L
        var conn: HttpURLConnection? = null

        try {
            conn = (URL(video.streamUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Range", "bytes=$blockStart-$blockEnd")
                applyHeaders(this, context, video)
            }
            ws.activeConnection = conn

            val code = conn.responseCode
            val ct = conn.contentType?.lowercase().orEmpty()
            if (code in listOf(401, 403, 404, 410) || ct.contains("text/html")) {
                throw HttpStatusException(code, "Lien expiré ou bloqué (HTTP $code)")
            }
            if (code == 429 || code == 503) {
                workerLimit.updateAndGet { cur -> maxOf(1, cur / 2) }
                throw RequeueBlockException("Throttled HTTP $code on block $idx")
            }
            if (code !in 200..299 && code != 206) {
                throw RequeueBlockException("Unexpected HTTP $code on block $idx")
            }

            val buf = ByteArray(BUF)
            conn.inputStream.use { input ->
                while (blockReceived < expectedLen) {
                    if (!isActive()) throw CancellationException("Download cancelled")
                    if (ws.stalledByWatchdog) {
                        throw RequeueBlockException("Worker stalled/slow on block $idx")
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

            if (blockReceived < expectedLen) {
                throw RequeueBlockException("Incomplete block $idx ($blockReceived/$expectedLen)")
            }

            if (ws.currentSpeedBps >= SLOW_WORKER_THRESHOLD_BPS * 2L) {
                workerLimit.updateAndGet { cur -> minOf(maxWorkers, cur + 1) }
            }
        } catch (ce: CancellationException) {
            if (blockReceived > 0L) downloaded.addAndGet(-blockReceived)
            throw ce
        } catch (hse: HttpStatusException) {
            if (blockReceived > 0L) downloaded.addAndGet(-blockReceived)
            throw hse
        } catch (re: RequeueBlockException) {
            if (blockReceived > 0L) downloaded.addAndGet(-blockReceived)
            throw re
        } catch (io: IOException) {
            if (blockReceived > 0L) downloaded.addAndGet(-blockReceived)
            if (!isActive()) throw CancellationException("Download cancelled", io)
            throw RequeueBlockException("IO stall on block $idx: ${io.message}")
        } finally {
            ws.activeBlockIdx = -1
            ws.activeConnection = null
            ws.stalledByWatchdog = false
            runCatching { conn?.disconnect() }
        }
    }

    private suspend fun downloadSingleStreamFallback(
        context: Context,
        video: DirectVideoSource,
        out: File,
        completeMarker: File,
        onProgress: suspend (percent: Int, downloadedBytes: Long, totalBytes: Long, speedBps: Long) -> Unit,
        isActive: () -> Boolean
    ): DirectDownloadResult {
        var received = 0L
        var totalExpected = 0L
        val conn = (URL(video.streamUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            applyHeaders(this, context, video)
        }
        try {
            val code = conn.responseCode
            val ct = conn.contentType?.lowercase().orEmpty()
            if (code in listOf(401, 403, 404, 410) || ct.contains("text/html")) {
                throw HttpStatusException(code, "Lien expiré ou bloqué (HTTP $code)")
            }
            if (code !in 200..299 && code != 206) {
                throw IOException("HTTP $code")
            }

            totalExpected = conn.contentLengthLong.coerceAtLeast(0L)
            val buf = ByteArray(BUF)
            var lastReportAt = System.currentTimeMillis()
            var lastReportBytes = 0L

            out.outputStream().buffered(BUF).use { output ->
                conn.inputStream.use { input ->
                    while (true) {
                        if (!isActive()) throw CancellationException("Download cancelled")
                        val read = input.read(buf)
                        if (read == -1) break
                        if (read == 0) continue
                        output.write(buf, 0, read)
                        received += read

                        val now = System.currentTimeMillis()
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
            }
        } finally {
            runCatching { conn.disconnect() }
        }

        val finalSize = if (received > 0L) received else totalExpected
        completeMarker.writeText("total=$finalSize")
        onProgress(100, finalSize, finalSize, 0L)
        return DirectDownloadResult(out, finalSize)
    }
}
