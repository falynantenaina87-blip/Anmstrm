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
    val name: String = "",
    val isAverageBandwidth: Boolean = false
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
    val sizeLabel: String = "",
    val isVerified: Boolean = false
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
    private val resolutionTextRegex = Regex("\\b\\d{3,4}x(2160|1440|1080|900|720|540|480|360|240|144)\\b", RegexOption.IGNORE_CASE)
    private val explicitPRegex = Regex("(?:^|[^0-9])(2160|1440|1080|900|720|540|480|360|240|144)p(?![a-zA-Z0-9])", RegexOption.IGNORE_CASE)
    private val boundedHintRegex = Regex("(?:^|[_\\-/=?&#:\\s])(2160|1440|1080|720|480|360|240)(?:[_\\-./?&#:\\s]|$)", RegexOption.IGNORE_CASE)
    private val nonQualityKeySuffixRegex = Regex(
        "(?:^|[?&#;/\\s])(id|ep|episode|season|time|ts|page|token|hash|sig|exp|expires|num|vid|file_id|user|uid|chapter|part)[=\\-_/]?$",
        RegexOption.IGNORE_CASE
    )
    private val voeHeightRegex = Regex("""_(n|h|l|m|s)(?:/index|-v\d|\.m3u8)""", RegexOption.IGNORE_CASE)

    private val qualityOrder = mapOf(
        "2160p" to 0,
        "1440p" to 1,
        "1080p" to 2,
        "900p" to 3,
        "720p" to 4,
        "540p" to 5,
        "480p" to 6,
        "360p" to 7,
        "240p" to 8,
        "144p" to 9
    )

    private fun isPrecededByNonQualityKey(raw: String, matchStart: Int): Boolean {
        if (matchStart <= 0) return false
        val endIdx = (matchStart + 1).coerceAtMost(raw.length)
        val before = raw.substring(0, endIdx)
        return nonQualityKeySuffixRegex.containsMatchIn(before)
    }

    fun resolveUri(baseUrl: String, relativeOrAbsolute: String): String {
        val clean = relativeOrAbsolute.trim()
        if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) return clean
        return runCatching { URI(baseUrl).resolve(clean).toString() }.getOrDefault(clean)
    }

    fun isMasterPlaylist(text: String): Boolean =
        text.contains("#EXT-X-STREAM-INF", ignoreCase = true)

    fun mapHeightToLabel(height: Int, width: Int = 0): String = when {
        height >= 1900 || width >= 3600 -> "2160p"
        height >= 1300 || width >= 2400 -> "1440p"
        height >= 1000 || width >= 1800 -> "1080p"
        height >= 850 -> "900p"
        height >= 660 || width >= 1200 -> "720p"
        height >= 520 -> "540p"
        height >= 440 || width >= 800 -> "480p"
        height >= 320 || width >= 560 -> "360p"
        height >= 200 -> "240p"
        else -> "144p"
    }

    fun parseAllHeightsFromText(raw: String?): List<Int> {
        if (raw.isNullOrBlank()) return emptyList()
        val results = linkedSetOf<Int>()

        // 1. Priorité aux dimensions explicites (ex: 1920x1080)
        resolutionTextRegex.findAll(raw).forEach { m ->
            m.groupValues.getOrNull(1)?.toIntOrNull()?.let { results.add(it) }
        }
        // 2. Priorité aux mentions explicites avec suffixe "p" (ex: 1080p, 720p)
        explicitPRegex.findAll(raw).forEach { m ->
            m.groupValues.getOrNull(1)?.toIntOrNull()?.let { results.add(it) }
        }
        if (results.isNotEmpty()) {
            return results.sortedDescending()
        }

        // 3. Repli strict sur nombre borné par séparateurs (hors IDs / numéros d'épisode)
        boundedHintRegex.findAll(raw).forEach { m ->
            if (!isPrecededByNonQualityKey(raw, m.range.first)) {
                m.groupValues.getOrNull(1)?.toIntOrNull()?.let { results.add(it) }
            }
        }
        if (results.isNotEmpty()) {
            return results.sortedDescending()
        }

        // 4. Codes internes VOE (_n, _h, _l, _m, _s)
        val voeMatch = voeHeightRegex.find(raw)
        when (voeMatch?.groupValues?.getOrNull(1)?.lowercase()) {
            "n" -> results.add(1080)
            "h" -> results.add(720)
            "l" -> results.add(480)
            "m", "s" -> results.add(360)
        }
        return results.sortedDescending()
    }

    fun parseHeightFromText(raw: String?): Int? =
        parseAllHeightsFromText(raw).firstOrNull()

    fun sortQualityLabels(labels: Iterable<String>): List<String> {
        return labels.distinct().sortedBy { qualityOrder[it] ?: 99 }
    }

    fun mergeQualityDetails(items: Iterable<DetectedQualityInfo>): List<DetectedQualityInfo> {
        val byLabel = linkedMapOf<String, DetectedQualityInfo>()
        for (item in items) {
            if (item.label.isBlank()) continue
            val existing = byLabel[item.label]
            if (existing == null) {
                byLabel[item.label] = item
                continue
            }
            val shouldReplace = when {
                item.isVerified && !existing.isVerified -> true
                !item.isVerified && existing.isVerified -> false
                item.estimatedSizeBytes > 0L && existing.estimatedSizeBytes <= 0L -> true
                item.estimatedSizeBytes <= 0L && existing.estimatedSizeBytes > 0L -> false
                item.estimatedSizeBytes > 0L && existing.estimatedSizeBytes > 0L -> {
                    // Éviter de retenir systématiquement l'estimation la plus gonflée (bitrate de pointe)
                    val itemRealistic = item.estimatedSizeBytes >= 1_000_000L
                    val existingRealistic = existing.estimatedSizeBytes >= 1_000_000L
                    when {
                        itemRealistic && !existingRealistic -> true
                        !itemRealistic && existingRealistic -> false
                        else -> item.estimatedSizeBytes < existing.estimatedSizeBytes
                    }
                }
                else -> item.height > existing.height
            }
            if (shouldReplace) {
                byLabel[item.label] = item
            }
        }
        return byLabel.values.sortedWith(
            compareBy<DetectedQualityInfo>(
                { qualityOrder[it.label] ?: 99 },
                { -it.height },
                { if (it.estimatedSizeBytes > 0L) it.estimatedSizeBytes else Long.MAX_VALUE }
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
                val avgBw = avgBwMatch?.groupValues?.getOrNull(1)?.toLongOrNull()
                val peakBw = bwMatch?.groupValues?.getOrNull(1)?.toLongOrNull()
                val isAvgBw = avgBw != null && avgBw > 0L
                val bandwidth = avgBw?.takeIf { it > 0L } ?: peakBw ?: 0L

                var j = i + 1
                while (j < lines.size && (lines[j].isEmpty() || lines[j].startsWith("#"))) {
                    j++
                }
                if (j < lines.size) {
                    val resolvedUrl = resolveUri(masterUrl, lines[j])
                    if (height <= 0) {
                        height = parseHeightFromText(name) ?: parseHeightFromText(resolvedUrl) ?: 0
                    }
                    val label = if (height > 0 || width > 0) mapHeightToLabel(height, width) else ""
                    variants.add(
                        HlsMasterVariant(
                            url = resolvedUrl,
                            width = width,
                            height = height,
                            label = label,
                            bandwidth = bandwidth,
                            name = name,
                            isAverageBandwidth = isAvgBw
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

    fun estimateVariantSizeBytes(
        bandwidthBps: Long,
        totalDurationSeconds: Double,
        isAverageBandwidth: Boolean = true
    ): Long {
        if (bandwidthBps <= 0L || totalDurationSeconds <= 0.0) return 0L
        // Le champ BANDWIDTH seul représente un débit de pointe : pondération ~0.72 pour les flux VBR anime
        val effectiveBps = if (isAverageBandwidth) bandwidthBps.toDouble() else bandwidthBps.toDouble() * 0.72
        return ((effectiveBps / 8.0) * totalDurationSeconds).toLong().coerceAtLeast(0L)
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

    private fun buildMasterQualityDetails(
        context: Context,
        variants: List<HlsMasterVariant>,
        headers: VideoHttpHeaders
    ): List<DetectedQualityInfo> {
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
            if (h <= 0 && v.width <= 0) return@mapNotNull null
            val label = mapHeightToLabel(h, v.width)
            val estBytes = estimateVariantSizeBytes(v.bandwidth, totalDurationSeconds, v.isAverageBandwidth)
            DetectedQualityInfo(
                label = label,
                height = h,
                estimatedSizeBytes = estBytes,
                sizeLabel = formatEstimatedSize(estBytes),
                isVerified = true
            )
        }
        return mergeQualityDetails(rawDetails)
    }

    /**
     * Analyse une URL .m3u8 via Http.client :
     * - Si playlist maître : remonte toutes les variantes (2160p, 1440p, 1080p, 720p, 480p...) triées décroissant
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
        return buildMasterQualityDetails(context, variants, headers)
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
            return buildMasterQualityDetails(context, variants, headers)
        }

        val height = parseHeightFromText(m3u8Url) ?: return emptyList()
        if (height <= 0) return emptyList()
        val media = runCatching { parseMedia(text, m3u8Url) }.getOrNull()
        val segCount = media?.segments?.size ?: 0
        // Sonder le segment central plutôt que le premier (souvent un écran noir ou un jingle)
        val probeSegUrl = if (segCount > 0) media?.segments?.get(segCount / 2)?.url else null
        val estBytes = if (!probeSegUrl.isNullOrBlank() && segCount > 0) {
            val segSize = probeRemoteFileSizeBytes(context, probeSegUrl, headers)
            if (segSize > 0L) segSize * segCount.toLong() else 0L
        } else 0L

        return listOf(
            DetectedQualityInfo(
                label = mapHeightToLabel(height),
                height = height,
                estimatedSizeBytes = estBytes,
                sizeLabel = formatEstimatedSize(estBytes),
                isVerified = true
            )
        )
    }
}
