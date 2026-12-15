package com.cineflow.app.worker

import android.content.Context
import com.cineflow.app.data.model.DownloadQuality
import java.net.URI
import java.util.Locale

data class HlsMasterVariant(
    val url: String,
    val width: Int = 0,
    val height: Int = 0,
    val label: String = "",
    val bandwidth: Long = 0L,
    val name: String = ""
)

data class HlsByteRange(
    val length: Long,
    val offset: Long
)

data class HlsKeySpec(
    val method: String,
    val keyUrl: String,
    val explicitIv: ByteArray?
)

data class HlsInitMap(
    val url: String,
    val byteRange: HlsByteRange?
)

data class HlsSegment(
    val index: Int,
    val mediaSequence: Long,
    val url: String,
    val durationSeconds: Double,
    val byteRange: HlsByteRange?,
    val keySpec: HlsKeySpec?
)

data class HlsMediaPlaylist(
    val mediaUrl: String,
    val mediaSequence: Long,
    val initMap: HlsInitMap?,
    val segments: List<HlsSegment>,
    val totalDurationSeconds: Double,
    val isFmp4: Boolean
)

data class DetectedQualityInfo(
    val label: String,
    val height: Int,
    val estimatedSizeBytes: Long = 0L,
    val sizeLabel: String = ""
)

/**
 * Parseur HLS (.m3u8) natif sans Media3 DownloadHelper :
 * - Extrait toutes les variantes d'une playlist maître (#EXT-X-STREAM-INF) triées de la plus haute à la plus basse
 * - Parse les playlists média (segments, EXT-X-MEDIA-SEQUENCE, EXT-X-MAP fMP4, AES-128, durée totale)
 * - Estime la taille approximative de chaque variante via (BANDWIDTH / 8.0) * totalDuration
 */
object HlsParser {

    private val resolutionRegex = Regex("RESOLUTION=(\\d+)x(\\d+)", RegexOption.IGNORE_CASE)
    private val bandwidthRegex = Regex("(?:^|,)BANDWIDTH=(\\d+)", RegexOption.IGNORE_CASE)
    private val avgBandwidthRegex = Regex("AVERAGE-BANDWIDTH=(\\d+)", RegexOption.IGNORE_CASE)
    private val nameRegex = Regex("NAME=\"([^\"]+)\"", RegexOption.IGNORE_CASE)
    private val heightHintRegex = Regex("(2160|1440|1080|720|480|360|240)p?", RegexOption.IGNORE_CASE)

    fun resolveUri(baseUrl: String, relativeOrAbsolute: String): String {
        val clean = relativeOrAbsolute.trim()
        if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) return clean
        return runCatching { URI(baseUrl).resolve(clean).toString() }.getOrDefault(clean)
    }

    fun isMasterPlaylist(text: String): Boolean =
        text.contains("#EXT-X-STREAM-INF", ignoreCase = true)

    fun mapHeightToLabel(height: Int): String = when {
        height >= 900 -> "1080p"
        height >= 600 -> "720p"
        height >= 420 -> "480p"
        height >= 300 -> "360p"
        else -> "240p"
    }

    fun parseHeightFromText(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val explicit = heightHintRegex.find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (explicit != null) return explicit
        val voeMatch = Regex("""_(n|h|l|m|s)(?:/index|-v\d|\.m3u8)""", RegexOption.IGNORE_CASE).find(raw)
        return when (voeMatch?.groupValues?.getOrNull(1)?.lowercase()) {
            "n" -> 1080
            "h" -> 720
            "l" -> 480
            "m", "s" -> 360
            else -> null
        }
    }

    fun sortQualityLabels(labels: Iterable<String>): List<String> {
        val order = mapOf("1080p" to 0, "720p" to 1, "480p" to 2, "360p" to 3, "240p" to 4)
        return labels.distinct().sortedBy { order[it] ?: 99 }
    }

    fun mergeQualityDetails(items: Iterable<DetectedQualityInfo>): List<DetectedQualityInfo> {
        val order = mapOf("1080p" to 0, "720p" to 1, "480p" to 2, "360p" to 3, "240p" to 4)
        val byLabel = linkedMapOf<String, DetectedQualityInfo>()
        for (item in items) {
            if (item.label.isBlank()) continue
            val existing = byLabel[item.label]
            if (existing == null || item.estimatedSizeBytes > existing.estimatedSizeBytes) {
                byLabel[item.label] = item
            }
        }
        return byLabel.values.sortedWith(
            compareBy<DetectedQualityInfo>(
                { order[it.label] ?: 99 },
                { -it.height },
                { -it.estimatedSizeBytes }
            )
        )
    }

    fun parseMaster(masterText: String, masterUrl: String): List<HlsMasterVariant> {
        val lines = masterText.lineSequence().map { it.trim() }.toList()
        val variants = mutableListOf<HlsMasterVariant>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true)) {
                val resMatch = resolutionRegex.find(line)
                val bwMatch = bandwidthRegex.find(line)
                val avgBwMatch = avgBandwidthRegex.find(line)
                val name = nameRegex.find(line)?.groupValues?.getOrNull(1).orEmpty()

                val width = resMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                var height = resMatch?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
                val bandwidth = avgBwMatch?.groupValues?.getOrNull(1)?.toLongOrNull()
                    ?: bwMatch?.groupValues?.getOrNull(1)?.toLongOrNull()
                    ?: 0L

                var j = i + 1
                while (j < lines.size && (lines[j].isEmpty() || lines[j].startsWith("#"))) {
                    j++
                }
                if (j < lines.size) {
                    val resolvedUrl = resolveUri(masterUrl, lines[j])
                    if (height <= 0) {
                        height = parseHeightFromText(name) ?: parseHeightFromText(resolvedUrl) ?: 0
                    }
                    val label = if (height > 0) mapHeightToLabel(height) else ""
                    variants.add(
                        HlsMasterVariant(
                            url = resolvedUrl,
                            width = width,
                            height = height,
                            label = label,
                            bandwidth = bandwidth,
                            name = name
                        )
                    )
                    i = j
                }
            }
            i++
        }
        return variants.sortedWith(
            compareByDescending<HlsMasterVariant> { it.height }
                .thenByDescending { it.bandwidth }
        )
    }

    fun selectBestVariant(
        variants: List<HlsMasterVariant>,
        targetQuality: DownloadQuality
    ): HlsMasterVariant? {
        if (variants.isEmpty()) return null
        if (targetQuality == DownloadQuality.AUTO || targetQuality.maxHeight == Int.MAX_VALUE) {
            return variants.maxWithOrNull(compareBy<HlsMasterVariant>({ it.height }, { it.bandwidth }))
        }
        val maxH = targetQuality.maxHeight
        val underOrEqual = variants.filter { it.height in 1..maxH }
        if (underOrEqual.isNotEmpty()) {
            return underOrEqual.maxWithOrNull(compareBy<HlsMasterVariant>({ it.height }, { it.bandwidth }))
        }
        val withHeight = variants.filter { it.height > 0 }
        if (withHeight.isNotEmpty()) {
            return withHeight.minWithOrNull(compareBy<HlsMasterVariant>({ it.height }, { -it.bandwidth }))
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

    fun parseMedia(mediaText: String, mediaUrl: String): HlsMediaPlaylist {
        val lines = mediaText.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        var mediaSequenceBase = 0L
        var initMap: HlsInitMap? = null
        var currentKey: HlsKeySpec? = null
        var pendingByteRange: HlsByteRange? = null
        var pendingDuration = 0.0
        var totalDuration = 0.0
        var lastSegmentRangeEnd: Long? = null
        val segments = mutableListOf<HlsSegment>()

        for (line in lines) {
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:", ignoreCase = true) -> {
                    mediaSequenceBase = line.substringAfter(":").trim().toLongOrNull() ?: 0L
                }
                line.startsWith("#EXTINF:", ignoreCase = true) -> {
                    val durRaw = line.substringAfter(":").substringBefore(",").trim()
                    pendingDuration = durRaw.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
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
                        throw java.io.IOException("Chiffrement HLS non supporté ($method)")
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
                    totalDuration += pendingDuration
                    segments.add(
                        HlsSegment(
                            index = idx,
                            mediaSequence = mediaSequenceBase + idx,
                            url = resolveUri(mediaUrl, line),
                            durationSeconds = pendingDuration,
                            byteRange = pendingByteRange,
                            keySpec = currentKey
                        )
                    )
                    pendingByteRange = null
                    pendingDuration = 0.0
                }
            }
        }

        val firstSegUrl = segments.firstOrNull()?.url?.lowercase().orEmpty()
        val isFmp4 = initMap != null || firstSegUrl.contains(".m4s") || firstSegUrl.contains(".mp4")
        return HlsMediaPlaylist(
            mediaUrl = mediaUrl,
            mediaSequence = mediaSequenceBase,
            initMap = initMap,
            segments = segments,
            totalDurationSeconds = totalDuration,
            isFmp4 = isFmp4
        )
    }

    fun estimateVariantSizeBytes(bandwidthBps: Long, totalDurationSeconds: Double): Long {
        if (bandwidthBps <= 0L || totalDurationSeconds <= 0.0) return 0L
        return ((bandwidthBps.toDouble() / 8.0) * totalDurationSeconds).toLong().coerceAtLeast(0L)
    }

    fun formatEstimatedSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            String.format(Locale.US, "~%.1f Go", mb / 1024.0)
        } else {
            "~${mb.toInt().coerceAtLeast(1)} Mo"
        }
    }

    private fun fetchPlaylistText(
        context: Context,
        url: String,
        headers: VideoHttpHeaders
    ): String? {
        return runCatching {
            val req = Http.buildRequest(context, url, headers)
            Http.client.newCall(req).execute().use { resp ->
                if (resp.code !in 200..299) return@use null
                val text = resp.body?.string()?.take(250_000).orEmpty()
                if (text.contains("#EXTM3U", ignoreCase = true)) text else null
            }
        }.getOrNull()
    }

    /**
     * Analyse une URL .m3u8 via Http.client :
     * - Si playlist maître : remonte toutes les variantes (1080p, 720p, 480p...) triées décroissant
     * - Estime la taille de chaque variante via la durée totale d'une playlist média
     */
    fun inspectMasterWithSizes(
        context: Context,
        m3u8Url: String,
        headers: VideoHttpHeaders
    ): List<DetectedQualityInfo> {
        val text = fetchPlaylistText(context, m3u8Url, headers) ?: return emptyList()
        if (!isMasterPlaylist(text)) {
            return emptyList()
        }

        val variants = parseMaster(text, m3u8Url)
        if (variants.isEmpty()) return emptyList()

        // Obtenir la durée totale de l'épisode à partir de la première variante média disponible
        var totalDurationSeconds = 0.0
        val probeVariant = variants.firstOrNull()
        if (probeVariant != null) {
            val mediaText = fetchPlaylistText(context, probeVariant.url, headers)
            if (mediaText != null) {
                if (isMasterPlaylist(mediaText)) {
                    val sub = parseMaster(mediaText, probeVariant.url).firstOrNull()
                    if (sub != null) {
                        val subText = fetchPlaylistText(context, sub.url, headers)
                        if (subText != null && !isMasterPlaylist(subText)) {
                            totalDurationSeconds = runCatching {
                                parseMedia(subText, sub.url).totalDurationSeconds
                            }.getOrDefault(0.0)
                        }
                    }
                } else {
                    totalDurationSeconds = runCatching {
                        parseMedia(mediaText, probeVariant.url).totalDurationSeconds
                    }.getOrDefault(0.0)
                }
            }
        }

        val rawDetails = variants.mapNotNull { v ->
            val h = when {
                v.height > 0 -> v.height
                else -> parseHeightFromText(v.name) ?: parseHeightFromText(v.url) ?: 0
            }
            if (h <= 0) return@mapNotNull null
            val label = mapHeightToLabel(h)
            val estBytes = estimateVariantSizeBytes(v.bandwidth, totalDurationSeconds)
            DetectedQualityInfo(
                label = label,
                height = h,
                estimatedSizeBytes = estBytes,
                sizeLabel = formatEstimatedSize(estBytes)
            )
        }
        return mergeQualityDetails(rawDetails)
    }

    private fun probeRemoteFileSizeBytes(
        context: Context,
        url: String,
        headers: VideoHttpHeaders
    ): Long {
        return runCatching {
            val baseReq = Http.buildRequest(context, url, headers)
            val rangeReq = baseReq.newBuilder()
                .header("Range", "bytes=0-0")
                .build()
            Http.client.newCall(rangeReq).execute().use { resp ->
                if (resp.code !in 200..299 && resp.code != 206) return@use 0L
                val cr = resp.header("Content-Range").orEmpty()
                val totalFromRange = cr.substringAfterLast('/', "").toLongOrNull() ?: 0L
                if (totalFromRange > 0L) return@use totalFromRange
                val cl = resp.header("Content-Length")?.toLongOrNull() ?: 0L
                if (cl > 1L) cl else 0L
            }
        }.getOrDefault(0L)
    }

    fun estimateDirectFileSize(
        context: Context,
        fileUrl: String,
        headers: VideoHttpHeaders
    ): Long = probeRemoteFileSizeBytes(context, fileUrl, headers)

    fun inspectPlaylistQualityWithSize(
        context: Context,
        m3u8Url: String,
        headers: VideoHttpHeaders
    ): List<DetectedQualityInfo> {
        val text = fetchPlaylistText(context, m3u8Url, headers) ?: return emptyList()
        if (isMasterPlaylist(text)) {
            val variants = parseMaster(text, m3u8Url)
            if (variants.isEmpty()) return emptyList()

            var totalDurationSeconds = 0.0
            val probeVariant = variants.firstOrNull()
            if (probeVariant != null) {
                val mediaText = fetchPlaylistText(context, probeVariant.url, headers)
                if (mediaText != null) {
                    if (isMasterPlaylist(mediaText)) {
                        val sub = parseMaster(mediaText, probeVariant.url).firstOrNull()
                        if (sub != null) {
                            val subText = fetchPlaylistText(context, sub.url, headers)
                            if (subText != null && !isMasterPlaylist(subText)) {
                                totalDurationSeconds = runCatching {
                                    parseMedia(subText, sub.url).totalDurationSeconds
                                }.getOrDefault(0.0)
                            }
                        }
                    } else {
                        totalDurationSeconds = runCatching {
                            parseMedia(mediaText, probeVariant.url).totalDurationSeconds
                        }.getOrDefault(0.0)
                    }
                }
            }

            val rawDetails = variants.mapNotNull { v ->
                val h = when {
                    v.height > 0 -> v.height
                    else -> parseHeightFromText(v.name) ?: parseHeightFromText(v.url) ?: 0
                }
                if (h <= 0) return@mapNotNull null
                val label = mapHeightToLabel(h)
                val estBytes = estimateVariantSizeBytes(v.bandwidth, totalDurationSeconds)
                DetectedQualityInfo(
                    label = label,
                    height = h,
                    estimatedSizeBytes = estBytes,
                    sizeLabel = formatEstimatedSize(estBytes)
                )
            }
            return mergeQualityDetails(rawDetails)
        }

        val height = parseHeightFromText(m3u8Url) ?: return emptyList()
        if (height <= 0) return emptyList()
        val media = runCatching { parseMedia(text, m3u8Url) }.getOrNull()
        val firstSegUrl = media?.segments?.firstOrNull()?.url
        val segCount = media?.segments?.size ?: 0
        val estBytes = if (!firstSegUrl.isNullOrBlank() && segCount > 0) {
            val segSize = probeRemoteFileSizeBytes(context, firstSegUrl, headers)
            if (segSize > 0L) segSize * segCount.toLong() else 0L
        } else 0L

        return listOf(
            DetectedQualityInfo(
                label = mapHeightToLabel(height),
                height = height,
                estimatedSizeBytes = estBytes,
                sizeLabel = formatEstimatedSize(estBytes)
            )
        )
    }
}
