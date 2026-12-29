package com.cineflow.app.extractor

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.util.Base64
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.os.HandlerCompat
import com.cineflow.app.data.model.DownloadQuality
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.LangueCode
import com.cineflow.app.data.model.ResolvedLecteur
import com.cineflow.app.data.model.StatutLecteur
import com.cineflow.app.data.repository.SupabaseCatalogRepository
import com.cineflow.app.worker.CachedStreamEntry
import com.cineflow.app.worker.CloudflareSessionStore
import com.cineflow.app.worker.DetectedQualityInfo
import com.cineflow.app.worker.HlsParser
import com.cineflow.app.worker.Http
import com.cineflow.app.worker.StreamFreshnessStore
import com.cineflow.app.worker.VideoHttpHeaders
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.SequenceInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.random.Random

data class StreamResult(
    val streamUrl: String,
    val referer: String,
    val userAgent: String,
    val origin: String,
    val cookie: String = "",
    val usedLecteur: ResolvedLecteur,
    val detectedQualities: List<String> = emptyList(),
    val qualityDetails: List<DetectedQualityInfo> = emptyList(),
    val alternateStreamUrls: List<String> = emptyList()
)

data class DetectedEpisodeQualities(
    val qualities: List<String>,
    val qualityDetails: List<DetectedQualityInfo> = emptyList(),
    val bestStream: StreamResult? = null
)

private data class DiscoveredCandidate(
    val url: String,
    val qualityHeight: Int? = null,
    val headers: Map<String, String> = emptyMap(),
    val pageUrl: String = ""
)

/**
 * Extracteur haute résilience anti-crash, anti-pub & compatible Cloudflare :
 * 1) Jusqu'à 12 robots HTTP parallèles (avec cookies Cloudflare persistés, décompression packer/base64,
 *    extracteurs Streamtape/Doodstream/Mixdrop/VOE, filtrage VAST/publicités et vérification taille réelle).
 * 2) Repli WebView furtif plafonné globalement à 2 instances simultanées (Semaphore(2)) avec :
 *    - Injection furtive (navigator.webdriver = false, window.chrome) & blocage popups/pubs
 *    - Balises <video> mises en sourdine (muted)
 *    - Sniffing réseau sur Content-Type & magic bytes (#EXTM3U, ftyp, EBML) + XHR/fetch/DOM
 *    - Clic tactile réel Android MotionEvent (ACTION_DOWN / ACTION_UP avec 2-3 tentatives) sur Play / <video> / iframe
 *    - Aucune détection de « lien mort » : laisse toujours le lecteur tenter Play jusqu'au timeout normal
 */
class WebViewStreamExtractor(private val context: Context) {

    companion object {
        // Empêche le crash natif Chromium (OOM / SIGSEGV) lorsque plusieurs téléchargements et pré-détections tournent
        private val webViewPoolSemaphore = Semaphore(2)
        private const val MIN_REAL_VIDEO_BYTES = 150_000L
    }

    private val adDomains = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "popads.net", "popcash.net", "adsterra.com", "exoclick.com",
        "propellerads.com", "juicyads.com", "adnxs.com", "trafficjunky.net",
        "mc.yandex.ru", "yandex.ru", "onclickalgo.com", "acscdn.com", "histats.com",
        "tsyndicate.com", "highperformanceformat.com", "realsrv.com",
        "clickadu.com", "hilltopads.net", "admaven.com", "ad-maven.com", "monetag.com",
        "googletagmanager.com", "google-analytics.com", "facebook.net",
        "clarity.ms", "cloudflareinsights.com", "disqus.com", "onesignal.com",
        "mgid.com", "taboola.com", "outbrain.com", "adskeeper.com",
        "vidazoo.com", "imasdk.googleapis.com", "pubfuture.com", "revenuehits.com",
        "criteo.com", "pubmatic.com", "rubiconproject.com", "openx.net",
        "hotjar.com", "scorecardresearch.com", "quantserve.com", "rtmark.net",
        "betterbannerscloud.com", "profitabledisplaycontent.com", "effectivegatecpm.com",
        "adspyglass.com", "pushance.com", "propush.me", "a-ads.com", "coinzilla.com",
        "popunder.net", "ero-advertising.com", "plugrush.com", "chaturbate.com"
    )

    private val decoyKeywords = listOf(
        "vast", "vmap", "preroll", "postroll", "midroll", "doubleclick",
        "googlesyndication", "googleadservices", "imasdk", "blank.mp4",
        "empty.mp4", "1x1.", "/ads/", "/ad/", "ad_video", "adserver",
        "adservice", "popads", "popcash", "popunder", "adsterra", "exoclick",
        "juicyads", "propellerads", "hilltopads", "admaven", "monetag",
        "clickadu", "favicon"
    )

    private val blockedAssetExtensions = listOf(
        ".png", ".jpg", ".jpeg", ".webp", ".gif", ".svg",
        ".woff", ".woff2", ".ttf", ".otf", ".ico", ".css", ".map"
    )

    private val defaultMobileUserAgent =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val htmlStreamRegex = Regex(
        """(https?:\\?/\\?/[^"'\s<>\\]+\.(?:m3u8|mpd|mp4|webm|m4v)(?:[^"'\s<>\\]*)?)""",
        RegexOption.IGNORE_CASE
    )

    private val protocolRelativeStreamRegex = Regex(
        """["'](//[^"'\s<>\\]+\.(?:m3u8|mpd|mp4|webm|m4v)(?:[^"'\s<>\\]*)?)["']""",
        RegexOption.IGNORE_CASE
    )

    private val relativeStreamRegex = Regex(
        """(?:file|src|source|hls|mp4|url)\s*[:=]\s*["'](/[^"'\s<>\\]+\.(?:m3u8|mpd|mp4|webm|m4v)(?:[^"'\s<>\\]*)?)["']""",
        RegexOption.IGNORE_CASE
    )

    private val atobRegex = Regex(
        """atob\(\s*['"]([A-Za-z0-9+/=]{16,})['"]\s*\)"""
    )

    private val nestedIframeRegex = Regex(
        """<iframe[^>]+src=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE
    )

    fun normalizeUrl(raw: String): String {
        val clean = raw.trim()
        return when {
            clean.startsWith("//") -> "https:$clean"
            else -> clean
        }
    }

    fun isDirectMediaUrl(rawUrl: String): Boolean {
        val lower = rawUrl.trim().lowercase()
        if (lower.isBlank()) return false
        return lower.contains(".m3u8") ||
            lower.contains(".mpd") ||
            lower.contains(".mp4") ||
            lower.contains(".webm") ||
            lower.contains(".m4v") ||
            lower.contains(".mkv") ||
            lower.contains(".mov") ||
            lower.contains("googlevideo.com/videoplayback") ||
            lower.contains("mime=video") ||
            lower.contains("/get_video")
    }

    private fun isLikelyStreamUrl(rawUrl: String): Boolean {
        val lower = rawUrl.trim().lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        if (lower.startsWith("blob:") || lower.startsWith("data:")) return false
        if (decoyKeywords.any { lower.contains(it) }) return false

        val host = runCatching { Uri.parse(rawUrl).host.orEmpty().lowercase() }.getOrDefault("")
        if (adDomains.any { host.contains(it) }) return false

        val pathPart = lower.substringBefore('?').substringBefore('#')
        if (pathPart.endsWith(".js") || pathPart.endsWith(".css") || pathPart.endsWith(".png") ||
            pathPart.endsWith(".jpg") || pathPart.endsWith(".jpeg") || pathPart.endsWith(".webp") ||
            pathPart.endsWith(".woff2") || pathPart.endsWith(".woff") || pathPart.endsWith(".svg") ||
            pathPart.endsWith(".vtt") || pathPart.endsWith(".srt") || pathPart.endsWith(".ico") ||
            pathPart.endsWith(".gif") || pathPart.endsWith(".ts") || pathPart.endsWith(".m4s")
        ) {
            return false
        }

        return lower.contains(".m3u8") ||
            lower.contains(".mpd") ||
            lower.contains(".mp4") ||
            lower.contains(".webm") ||
            lower.contains(".m4v") ||
            lower.contains(".mkv") ||
            lower.contains(".mov") ||
            lower.contains("master.txt") ||
            lower.contains("playlist.txt") ||
            lower.contains("/get_video") ||
            lower.contains("googlevideo.com/videoplayback") ||
            lower.contains("mime=video") ||
            lower.contains("type=mp4") ||
            lower.contains("format=mp4")
    }

    private fun parseQualityHeight(labelOrUrl: String?): Int? =
        HlsParser.parseHeightFromText(labelOrUrl)

    private fun extractQualityLabelsFromText(text: String?): List<String> {
        if (text.isNullOrBlank()) return emptyList()
        val found = linkedSetOf<String>()
        HlsParser.parseAllHeightsFromText(text).forEach { h ->
            found.add(HlsParser.mapHeightToLabel(h))
        }
        // Mots-clés qualité explicites en mots entiers uniquement (évite les faux positifs dans les URLs)
        if (found.isEmpty()) {
            val upper = text.uppercase()
            when {
                Regex("\\b(4K|UHD)\\b").containsMatchIn(upper) -> found.add("2160p")
                Regex("\\bQHD\\b").containsMatchIn(upper) -> found.add("1440p")
                Regex("\\b(FHD|FULL[\\s_-]?HD)\\b").containsMatchIn(upper) -> found.add("1080p")
                Regex("\\bHD\\b").containsMatchIn(upper) -> found.add("720p")
                Regex("\\bSD\\b").containsMatchIn(upper) -> found.add("480p")
            }
        }
        return HlsParser.sortQualityLabels(found)
    }

    private fun extractQualityDetailsFromCandidates(candidates: List<DiscoveredCandidate>): List<DetectedQualityInfo> {
        val list = mutableListOf<DetectedQualityInfo>()
        candidates.forEach { c ->
            val h = c.qualityHeight ?: parseQualityHeight(c.url)
            if (h != null && h > 0) {
                list.add(
                    DetectedQualityInfo(
                        label = HlsParser.mapHeightToLabel(h),
                        height = h
                    )
                )
            }
        }
        return HlsParser.mergeQualityDetails(list)
    }

    private fun getEffectiveHeadersForUrl(url: String, referer: String): Pair<String, String> {
        val cfUa = CloudflareSessionStore.getUserAgent(context, url).ifBlank {
            if (referer.isNotBlank()) CloudflareSessionStore.getUserAgent(context, referer) else ""
        }
        val cfCookie = listOf(
            CloudflareSessionStore.getCookie(context, url),
            if (referer.isNotBlank()) CloudflareSessionStore.getCookie(context, referer) else "",
            runCatching { CookieManager.getInstance().getCookie(url).orEmpty() }.getOrDefault("")
        ).filter { it.isNotBlank() }.distinct().joinToString("; ")
        return cfUa.ifBlank { defaultMobileUserAgent } to cfCookie
    }

    private suspend fun inspectQualitiesForStream(
        streamUrl: String,
        headers: VideoHttpHeaders,
        fallbackHint: String = ""
    ): List<DetectedQualityInfo> = withContext(Dispatchers.IO) {
        if (isAdaptivePlaylist(streamUrl)) {
            val parsed = runCatching {
                HlsParser.inspectPlaylistQualityWithSize(context, streamUrl, headers)
            }.getOrDefault(emptyList())
            if (parsed.isNotEmpty()) return@withContext parsed
        }
        val fallbackLabels = extractQualityLabelsFromText("$fallbackHint $streamUrl")
        val estBytes = if (!isAdaptivePlaylist(streamUrl) && fallbackLabels.size == 1) {
            runCatching { HlsParser.estimateDirectFileSize(context, streamUrl, headers) }.getOrDefault(0L)
        } else 0L
        val estSizeLabel = if (estBytes > 0L) HlsParser.formatEstimatedSize(estBytes) else ""
        HlsParser.mergeQualityDetails(
            fallbackLabels.mapNotNull { lbl ->
                val h = parseQualityHeight(lbl) ?: return@mapNotNull null
                DetectedQualityInfo(
                    label = lbl,
                    height = h,
                    estimatedSizeBytes = estBytes,
                    sizeLabel = estSizeLabel,
                    isVerified = false
                )
            }
        )
    }

    private suspend fun enrichStreamResult(
        result: StreamResult,
        extraDetails: List<DetectedQualityInfo> = emptyList()
    ): StreamResult = coroutineScope {
        val headers = VideoHttpHeaders(
            referer = result.referer,
            userAgent = result.userAgent,
            origin = result.origin,
            cookie = result.cookie
        )
        val urlsToInspect = (listOf(result.streamUrl) + result.alternateStreamUrls)
            .map { normalizeUrl(it) }
            .filter { it.isNotBlank() && (isAdaptivePlaylist(it) || parseQualityHeight(it) != null) }
            .distinct()
            .take(4)

        val inspectedLists = urlsToInspect.mapIndexed { idx, url ->
            async(Dispatchers.IO) {
                inspectQualitiesForStream(
                    streamUrl = url,
                    headers = headers,
                    fallbackHint = if (idx == 0) result.usedLecteur.qualite else ""
                )
            }
        }.flatMap { it.await() }

        val allDetails = inspectedLists + extraDetails + result.qualityDetails
        val verifiedOnly = allDetails.filter { it.isVerified }
        // Si de vraies variantes vérifiées ont été lues (HLS/playlist), ne jamais les polluer avec des devinettes texte
        val mergedDetails = if (verifiedOnly.isNotEmpty()) {
            HlsParser.mergeQualityDetails(verifiedOnly)
        } else {
            HlsParser.mergeQualityDetails(allDetails)
        }
        val mergedLabels = if (verifiedOnly.isNotEmpty()) {
            HlsParser.sortQualityLabels(mergedDetails.map { it.label })
        } else {
            HlsParser.sortQualityLabels(mergedDetails.map { it.label } + result.detectedQualities)
        }
        result.copy(
            detectedQualities = mergedLabels,
            qualityDetails = mergedDetails
        )
    }

    private fun isAdaptivePlaylist(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains(".m3u8") || lower.contains(".mpd") ||
            lower.contains("master.txt") || lower.contains("playlist.txt")
    }

    private fun isMasterPlaylist(url: String): Boolean {
        val lower = url.lowercase()
        return isAdaptivePlaylist(lower) &&
            !lower.contains("index-") &&
            !lower.contains("chunklist") &&
            !lower.contains("seg-")
    }

    private fun chooseBestCandidate(
        candidates: List<DiscoveredCandidate>,
        targetQuality: DownloadQuality
    ): DiscoveredCandidate? {
        if (candidates.isEmpty()) return null

        val masterAdaptive = candidates.firstOrNull { isMasterPlaylist(it.url) }
        if (targetQuality != DownloadQuality.AUTO && masterAdaptive != null) {
            return masterAdaptive
        }

        val withHeights = candidates.map { c ->
            c to (c.qualityHeight ?: parseQualityHeight(c.url))
        }

        if (targetQuality == DownloadQuality.AUTO) {
            val highestDirect = withHeights
                .filter { it.second != null }
                .maxByOrNull { it.second ?: 0 }
                ?.first
            return masterAdaptive ?: highestDirect ?: candidates.first()
        }

        val targetH = targetQuality.maxHeight
        val fitting = withHeights
            .filter { (_, h) -> h != null && h <= targetH }
            .maxByOrNull { it.second ?: 0 }
            ?.first
        if (fitting != null) return fitting

        val lowestKnown = withHeights
            .filter { (_, h) -> h != null }
            .minByOrNull { it.second ?: Int.MAX_VALUE }
            ?.first
        return lowestKnown ?: masterAdaptive ?: candidates.first()
    }

    private fun readJsQuotedString(text: String, openQuoteIdx: Int): Pair<String, Int>? {
        if (openQuoteIdx >= text.length) return null
        val quote = text[openQuoteIdx]
        if (quote != '\'' && quote != '"') return null
        val sb = StringBuilder()
        var i = openQuoteIdx + 1
        while (i < text.length) {
            val ch = text[i]
            if (ch == '\\' && i + 1 < text.length) {
                val next = text[i + 1]
                when (next) {
                    '\\', '\'', '"' -> sb.append(next)
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    '/' -> sb.append('/')
                    else -> sb.append(next)
                }
                i += 2
            } else if (ch == quote) {
                return sb.toString() to (i + 1)
            } else {
                sb.append(ch)
                i++
            }
        }
        return null
    }

    private fun decodeRadixToken(token: String, radix: Int): Int? {
        if (token.isEmpty() || radix !in 2..62) return null
        var acc = 0L
        for (ch in token) {
            val digit = when (ch) {
                in '0'..'9' -> ch - '0'
                in 'a'..'z' -> 10 + (ch - 'a')
                in 'A'..'Z' -> 36 + (ch - 'A')
                else -> return null
            }
            if (digit >= radix) return null
            acc = acc * radix + digit
            if (acc > 100_000L) return null
        }
        return acc.toInt()
    }

    private fun unpackDeanEdwardsBlocks(html: String, depth: Int = 0): List<String> {
        if (depth > 2) return emptyList()
        val unpacked = mutableListOf<String>()
        var searchFrom = 0
        var iterations = 0
        while (iterations < 8) {
            iterations++
            val evalIdx = html.indexOf("eval(function(p,a,c,k,e,", searchFrom)
            if (evalIdx < 0) break
            val argsIdx = html.indexOf("}(", evalIdx)
            if (argsIdx < 0) {
                searchFrom = evalIdx + 20
                continue
            }
            var cursor = argsIdx + 2
            while (cursor < html.length && html[cursor].isWhitespace()) cursor++
            val payloadPair = readJsQuotedString(html, cursor)
            if (payloadPair == null) {
                searchFrom = argsIdx + 2
                continue
            }
            val (payload, afterPayload) = payloadPair
            cursor = afterPayload
            while (cursor < html.length && (html[cursor] == ',' || html[cursor].isWhitespace())) cursor++
            val radixStart = cursor
            while (cursor < html.length && html[cursor].isDigit()) cursor++
            val radix = html.substring(radixStart, cursor).toIntOrNull() ?: 36

            while (cursor < html.length && (html[cursor] == ',' || html[cursor].isWhitespace())) cursor++
            while (cursor < html.length && html[cursor].isDigit()) cursor++
            while (cursor < html.length && (html[cursor] == ',' || html[cursor].isWhitespace())) cursor++

            val dictPair = readJsQuotedString(html, cursor)
            if (dictPair == null) {
                searchFrom = afterPayload
                continue
            }
            val (dictRaw, afterDict) = dictPair
            val dict = dictRaw.split('|')
            val decoded = Regex("\\b[0-9a-zA-Z]+\\b").replace(payload) { m ->
                val idx = decodeRadixToken(m.value, radix)
                if (idx != null && idx in dict.indices && dict[idx].isNotEmpty()) dict[idx] else m.value
            }
            unpacked.add(decoded)
            if (decoded.contains("eval(function(p,a,c,k,e,")) {
                unpacked.addAll(unpackDeanEdwardsBlocks(decoded, depth + 1))
            }
            searchFrom = afterDict
        }
        return unpacked
    }

    private fun stripAdvertisingBlocks(html: String): String {
        return html
            .replace(Regex(""""advertising"\s*:\s*\{[\s\S]*?\}""", RegexOption.IGNORE_CASE), "\"advertising\":{}")
            .replace(Regex("""'advertising'\s*:\s*\{[\s\S]*?\}""", RegexOption.IGNORE_CASE), "'advertising':{}")
            .replace(Regex("""vastUrl\s*[:=]\s*["'][^"']+["']""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""preroll\s*[:=]\s*["'][^"']+["']""", RegexOption.IGNORE_CASE), "")
    }

    private fun extractProviderSpecificUrls(text: String, pageUrl: String): List<String> {
        val found = mutableListOf<String>()
        val lowerPage = pageUrl.lowercase()

        if (lowerPage.includesAny("streamtape", "stape") || text.contains("robotlink")) {
            val tapeRegex = Regex(
                """getElementById\(['"](?:robot|norobot|ideo)link['"]\)\.innerHTML\s*=\s*["']([^"']+)["']\s*\+\s*\(?['"]([^"']+)['"]\)?\.substring\((\d+)\)(?:\.substring\((\d+)\))?""",
                RegexOption.IGNORE_CASE
            )
            tapeRegex.findAll(text).forEach { m ->
                val prefix = m.groupValues[1]
                val s1 = m.groupValues[3].toIntOrNull() ?: 0
                val s2 = m.groupValues[4].toIntOrNull() ?: 0
                var suffix = m.groupValues[2].drop(s1)
                if (s2 > 0) suffix = suffix.drop(s2)
                var combined = "$prefix$suffix"
                if (combined.startsWith("//")) combined = "https:$combined"
                if (combined.startsWith("/get_video")) combined = "https://streamtape.com$combined"
                if (combined.contains("get_video")) found.add(combined)
            }
        }

        Regex("""MDCore\.wurl\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.getOrNull(1)?.let { wurl ->
                found.add(normalizeUrl(wurl))
            }

        Regex("""["'](?:file|source|hls|mp4|url)["']\s*:\s*["']((?:https?:|//)[^"']+)["']""", RegexOption.IGNORE_CASE)
            .findAll(text).forEach { m ->
                val candidate = normalizeUrl(m.groupValues[1])
                if (isLikelyStreamUrl(candidate)) found.add(candidate)
            }

        return found
    }

    private fun String.includesAny(vararg needles: String): Boolean =
        needles.any { this.contains(it) }

    private fun extractNestedIframes(html: String, pageOrigin: String): List<String> {
        if (html.isBlank()) return emptyList()
        val found = LinkedHashSet<String>()
        nestedIframeRegex.findAll(html).forEach { m ->
            var src = normalizeUrl(m.groupValues[1])
            if (src.startsWith("/") && pageOrigin.isNotBlank()) src = "$pageOrigin$src"
            val host = runCatching { Uri.parse(src).host.orEmpty().lowercase() }.getOrDefault("")
            if (src.startsWith("http") &&
                decoyKeywords.none { src.contains(it, ignoreCase = true) } &&
                adDomains.none { host.contains(it) }
            ) {
                found.add(src)
            }
        }
        return found.take(4)
    }

    private fun extractCandidateUrlsFromText(text: String, pageOrigin: String, pageUrl: String): List<String> {
        if (text.isBlank()) return emptyList()
        val cleaned = stripAdvertisingBlocks(text)
        val normalized = cleaned
            .replace("\\/", "/")
            .replace("\\u002F", "/", ignoreCase = true)
            .replace("\\x2F", "/", ignoreCase = true)
            .replace("&amp;", "&")

        val collected = LinkedHashSet<String>()

        fun scanChunk(chunk: String) {
            extractProviderSpecificUrls(chunk, pageUrl).forEach { url ->
                if (isLikelyStreamUrl(url)) collected.add(url)
            }
            htmlStreamRegex.findAll(chunk).forEach { m ->
                val url = normalizeUrl(m.groupValues[1])
                if (isLikelyStreamUrl(url)) collected.add(url)
            }
            protocolRelativeStreamRegex.findAll(chunk).forEach { m ->
                val url = normalizeUrl(m.groupValues[1])
                if (isLikelyStreamUrl(url)) collected.add(url)
            }
            if (pageOrigin.isNotBlank()) {
                relativeStreamRegex.findAll(chunk).forEach { m ->
                    val rel = m.groupValues[1]
                    val full = "$pageOrigin$rel"
                    if (isLikelyStreamUrl(full)) collected.add(full)
                }
            }
        }

        scanChunk(normalized)
        unpackDeanEdwardsBlocks(normalized).forEach(::scanChunk)
        atobRegex.findAll(normalized).take(8).forEach { m ->
            val decoded = runCatching {
                String(Base64.decode(m.groupValues[1], Base64.DEFAULT), Charsets.UTF_8)
            }.getOrNull()
            if (!decoded.isNullOrBlank()) scanChunk(decoded)
        }

        return collected.take(12)
    }

    private suspend fun resolveDoodstreamIfPresent(
        html: String,
        origin: String,
        referer: String,
        userAgent: String,
        cookie: String
    ): String? = withContext(Dispatchers.IO) {
        val passMatch = Regex("""(/pass_md5/[^'"\s]+)""", RegexOption.IGNORE_CASE).find(html)
            ?: return@withContext null
        val tokenMatch = Regex("""token=([a-zA-Z0-9_-]+)""").find(html)
        val token = tokenMatch?.groupValues?.getOrNull(1).orEmpty()
        val passUrl = "$origin${passMatch.groupValues[1]}"
        runCatching {
            val conn = (URL(passUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2_400
                readTimeout = 2_400
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Referer", referer)
                if (cookie.isNotBlank()) setRequestProperty("Cookie", cookie)
            }
            val code = conn.responseCode
            val base = if (code in 200..299) {
                conn.inputStream?.bufferedReader()?.use { it.readText().trim() }.orEmpty()
            } else ""
            conn.disconnect()
            if (!base.startsWith("http")) return@runCatching null
            val pool = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
            val rand = (1..10).map { pool.random() }.joinToString("")
            "$base$rand?token=$token&expiry=${System.currentTimeMillis()}"
        }.getOrNull()
    }

    private suspend fun probeStreamReachable(
        streamUrl: String,
        referer: String,
        userAgent: String,
        cookie: String = ""
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2_400
                readTimeout = 2_600
                instanceFollowRedirects = true
                setRequestProperty("Range", "bytes=0-1023")
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept-Language", "fr-FR,fr;q=0.9,en;q=0.8")
                if (referer.isNotBlank()) setRequestProperty("Referer", referer)
                if (cookie.isNotBlank()) setRequestProperty("Cookie", cookie)
            }
            val code = conn.responseCode
            val ct = conn.contentType?.lowercase().orEmpty()
            val contentRange = conn.getHeaderField("Content-Range").orEmpty()
            var totalBytes = contentRange.substringAfterLast('/', "").toLongOrNull() ?: 0L
            if (totalBytes <= 0L && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                totalBytes = conn.contentLengthLong.coerceAtLeast(0L)
            }
            conn.disconnect()

            val ok = (code in 200..299 || code == 206) && !ct.contains("text/html")
            val isTooSmallDecoy = !isAdaptivePlaylist(streamUrl) &&
                totalBytes in 1L until MIN_REAL_VIDEO_BYTES
            ok && !isTooSmallDecoy
        }.getOrDefault(false)
    }

    /**
     * Pré-détection HTTP parallèle avec support cookies Cloudflare, décodage avancé
     * et récursion 2-niveaux sur iframes imbriquées.
     */
    private suspend fun tryFastHttpSniff(
        iframeUrl: String,
        lecteur: ResolvedLecteur,
        targetQuality: DownloadQuality,
        depth: Int = 0
    ): StreamResult? = withContext(Dispatchers.IO) {
        val uri = runCatching { Uri.parse(iframeUrl) }.getOrNull() ?: return@withContext null
        val baseOrigin = if (uri.host != null) "${uri.scheme ?: "https"}://${uri.host}" else ""
        val (effectiveUa, effectiveCookie) = getEffectiveHeadersForUrl(iframeUrl, baseOrigin)

        val htmlOrResult = runCatching {
            val conn = (URL(iframeUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2_600
                readTimeout = 3_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", effectiveUa)
                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                setRequestProperty("Accept-Language", "fr-FR,fr;q=0.9,en-US;q=0.8,en;q=0.7")
                if (baseOrigin.isNotBlank()) setRequestProperty("Referer", baseOrigin)
                if (effectiveCookie.isNotBlank()) setRequestProperty("Cookie", effectiveCookie)
            }
            val code = conn.responseCode
            val finalUrl = conn.url?.toString()?.trim().orEmpty().ifBlank { iframeUrl }
            val ct = conn.contentType?.lowercase().orEmpty()
            val cfMitigated = conn.getHeaderField("cf-mitigated").orEmpty()

            if (code !in 200..299 || cfMitigated.equals("challenge", ignoreCase = true)) {
                conn.disconnect()
                return@runCatching null
            }

            if (ct.startsWith("video/") || ct.contains("mpegurl") || ct.contains("dash+xml") || ct.contains("octet-stream")) {
                conn.disconnect()
                val finalUri = runCatching { Uri.parse(finalUrl) }.getOrNull()
                val finalOrigin = if (finalUri?.host != null) "${finalUri.scheme ?: "https"}://${finalUri.host}" else baseOrigin
                val headers = VideoHttpHeaders(
                    referer = finalUrl,
                    userAgent = effectiveUa,
                    origin = finalOrigin,
                    cookie = effectiveCookie
                )
                val qDetails = inspectQualitiesForStream(finalUrl, headers, lecteur.qualite)
                return@runCatching StreamResult(
                    streamUrl = finalUrl,
                    referer = finalUrl,
                    userAgent = effectiveUa,
                    origin = finalOrigin,
                    cookie = effectiveCookie,
                    usedLecteur = lecteur,
                    detectedQualities = qDetails.map { it.label }.ifEmpty {
                        extractQualityLabelsFromText("${lecteur.qualite} $finalUrl")
                    },
                    qualityDetails = qDetails
                ) to ""
            }

            if (!ct.contains("html") && !ct.contains("text/") && !ct.contains("json") && !ct.contains("javascript")) {
                conn.disconnect()
                return@runCatching null
            }

            val htmlContent = conn.inputStream?.bufferedReader()?.use { reader ->
                val sb = StringBuilder(32_768)
                val buf = CharArray(8_192)
                while (sb.length < 400_000) {
                    val n = reader.read(buf)
                    if (n <= 0) break
                    sb.append(buf, 0, n)
                }
                sb.toString()
            }.orEmpty()
            conn.disconnect()

            if (htmlContent.contains("Just a moment...", ignoreCase = true) ||
                htmlContent.contains("/cdn-cgi/challenge-platform", ignoreCase = true)
            ) {
                return@runCatching null
            }

            val finalUri = runCatching { Uri.parse(finalUrl) }.getOrNull()
            val finalOrigin = if (finalUri?.host != null) "${finalUri.scheme ?: "https"}://${finalUri.host}" else baseOrigin

            val doodDirect = resolveDoodstreamIfPresent(
                html = htmlContent,
                origin = finalOrigin,
                referer = finalUrl,
                userAgent = effectiveUa,
                cookie = effectiveCookie
            )

            val discovered = (listOfNotNull(doodDirect) + extractCandidateUrlsFromText(htmlContent, finalOrigin, finalUrl))
                .distinct()
                .map { url ->
                    DiscoveredCandidate(
                        url = url,
                        qualityHeight = parseQualityHeight(url),
                        pageUrl = finalUrl
                    )
                }

            val best = chooseBestCandidate(discovered, targetQuality)
            if (best != null) {
                val headers = VideoHttpHeaders(
                    referer = finalUrl,
                    userAgent = effectiveUa,
                    origin = finalOrigin,
                    cookie = effectiveCookie
                )
                val directMultiDetails = extractQualityDetailsFromCandidates(discovered)
                val inspectedDetails = inspectQualitiesForStream(best.url, headers, lecteur.qualite)
                val hasVerifiedInspected = inspectedDetails.any { it.isVerified }
                val mergedDetails = if (hasVerifiedInspected) {
                    HlsParser.mergeQualityDetails(inspectedDetails.filter { it.isVerified })
                } else {
                    HlsParser.mergeQualityDetails(inspectedDetails + directMultiDetails)
                }
                val qLabels = HlsParser.sortQualityLabels(
                    mergedDetails.map { it.label }.ifEmpty {
                        extractQualityLabelsFromText("${lecteur.qualite} ${best.url}")
                    }
                )
                StreamResult(
                    streamUrl = best.url,
                    referer = finalUrl,
                    userAgent = effectiveUa,
                    origin = finalOrigin,
                    cookie = effectiveCookie,
                    usedLecteur = lecteur,
                    detectedQualities = qLabels,
                    qualityDetails = mergedDetails
                ) to ""
            } else {
                null to (finalOrigin + "|" + htmlContent)
            }
        }.getOrNull()

        val immediate = htmlOrResult?.first
        if (immediate != null && probeStreamReachable(immediate.streamUrl, immediate.referer, immediate.userAgent, immediate.cookie)) {
            return@withContext immediate
        }

        val rawPayload = htmlOrResult?.second.orEmpty()
        if (depth < 2 && rawPayload.isNotBlank()) {
            val sep = rawPayload.indexOf('|')
            val origin = if (sep >= 0) rawPayload.substring(0, sep) else baseOrigin
            val html = if (sep >= 0) rawPayload.substring(sep + 1) else rawPayload
            val nestedIframes = extractNestedIframes(html, origin)
            if (nestedIframes.isNotEmpty()) {
                val nestedWinner = coroutineScope {
                    val winner = CompletableDeferred<StreamResult?>()
                    val remaining = AtomicInteger(nestedIframes.size)
                    val jobs = nestedIframes.map { nestedUrl ->
                        launch {
                            val r = runCatching {
                                tryFastHttpSniff(nestedUrl, lecteur, targetQuality, depth + 1)
                            }.getOrNull()
                            if (r != null) {
                                winner.complete(r)
                            } else if (remaining.decrementAndGet() == 0) {
                                winner.complete(null)
                            }
                        }
                    }
                    val resolved = winner.await()
                    jobs.forEach { it.cancel() }
                    resolved
                }
                if (nestedWinner != null) return@withContext nestedWinner
            }
        }
        null
    }

    private fun cacheCapturedStream(episodeKey: String, languageFilter: LangueCode?, result: StreamResult) {
        val langLabel = languageFilter?.toDownloadLanguageOrNull()?.label
            ?: result.usedLecteur.langue.toDownloadLanguageOrNull()?.label
        StreamFreshnessStore.saveCachedStream(
            context = context,
            episodeKey = episodeKey,
            languageLabel = langLabel,
            entry = CachedStreamEntry(
                streamUrl = result.streamUrl,
                referer = result.referer,
                userAgent = result.userAgent,
                origin = result.origin,
                cookie = result.cookie,
                lecteurId = result.usedLecteur.id,
                language = langLabel ?: result.usedLecteur.langue.label,
                detectedQualities = result.detectedQualities,
                qualityDetails = result.qualityDetails,
                timestampMs = System.currentTimeMillis()
            )
        )
    }

    suspend fun detectAvailableQualities(
        episode: GroupedEpisode,
        maxRobots: Int = 12,
        languageFilter: LangueCode? = null,
        preferredLecteurId: String? = null,
        forcePlayProbe: Boolean = false
    ): DetectedEpisodeQualities = withContext(Dispatchers.IO) {
        val strictLang: LangueCode? = languageFilter?.toDownloadLanguageOrNull() ?: languageFilter
        val langScoped = if (strictLang != null) {
            episode.lecteurs.filter { it.langue.matchesDownloadLanguage(strictLang) }
        } else {
            episode.lecteurs
        }
        // Conserver strictement l'ordre naturel des lecteurs : le 1er lecteur reste toujours en position 0
        val basePool = langScoped
            .filter { it.statut == StatutLecteur.ACTIF && it.urlIframe.isNotBlank() }
            .ifEmpty { langScoped.filter { it.urlIframe.isNotBlank() } }

        val candidates = if (!preferredLecteurId.isNullOrBlank()) {
            val preferred = basePool.firstOrNull { it.id == preferredLecteurId }
            if (preferred != null) {
                (listOf(preferred) + basePool.filter { it.id != preferred.id }).take(maxRobots)
            } else {
                basePool.take(maxRobots)
            }
        } else {
            basePool.take(maxRobots)
        }

        if (candidates.isEmpty()) {
            return@withContext DetectedEpisodeQualities(emptyList(), emptyList(), null)
        }

        val firstLecteur = candidates.first()
        val backupCandidates = candidates.drop(1).take(4)

        // Réutiliser le cache du 1er lecteur uniquement s'il est frais et contient de vraies qualités vérifiées
        val cachedFirstResult: StreamResult? = if (!forcePlayProbe) {
            StreamFreshnessStore.getFreshCachedStream(context, episode.key, strictLang?.label)?.let { cached ->
                if (cached.lecteurId == firstLecteur.id &&
                    (cached.qualityDetails.any { it.isVerified } || cached.qualityDetails.size >= 2 || isMasterPlaylist(cached.streamUrl))
                ) {
                    val cachedResult = StreamResult(
                        streamUrl = cached.streamUrl,
                        referer = cached.referer,
                        userAgent = cached.userAgent.ifBlank { defaultMobileUserAgent },
                        origin = cached.origin,
                        cookie = cached.cookie,
                        usedLecteur = firstLecteur,
                        detectedQualities = cached.detectedQualities,
                        qualityDetails = cached.qualityDetails
                    )
                    val enriched = if (cachedResult.qualityDetails.isEmpty() && isAdaptivePlaylist(cachedResult.streamUrl)) {
                        enrichStreamResult(cachedResult)
                    } else {
                        cachedResult
                    }
                    enriched.takeIf { it.qualityDetails.isNotEmpty() || it.detectedQualities.isNotEmpty() }
                } else null
            }
        } else null

        suspend fun probeLecteurFastOnly(lecteur: ResolvedLecteur): StreamResult? {
            val cleanUrl = normalizeUrl(lecteur.urlIframe)
            if (cleanUrl.isBlank()) return null
            if (isDirectMediaUrl(cleanUrl) && !cleanUrl.contains(".html", ignoreCase = true)) {
                val (ua, ck) = getEffectiveHeadersForUrl(cleanUrl, cleanUrl)
                val uri = runCatching { Uri.parse(cleanUrl) }.getOrNull()
                val origin = if (uri?.host != null) "${uri.scheme ?: "https"}://${uri.host}" else ""
                val baseRes = StreamResult(
                    streamUrl = cleanUrl,
                    referer = cleanUrl,
                    userAgent = ua,
                    origin = origin,
                    cookie = ck,
                    usedLecteur = lecteur,
                    detectedQualities = extractQualityLabelsFromText("${lecteur.qualite} $cleanUrl")
                )
                return enrichStreamResult(baseRes)
            }
            return withTimeoutOrNull(3_000L) {
                runCatching {
                    tryFastHttpSniff(cleanUrl, lecteur, DownloadQuality.AUTO)
                }.getOrNull()
            }
        }

        suspend fun probeLecteurWithPlay(
            lecteur: ResolvedLecteur,
            precomputedFastSniff: StreamResult? = null
        ): StreamResult? {
            val cleanUrl = normalizeUrl(lecteur.urlIframe)
            if (isDirectMediaUrl(cleanUrl) && !cleanUrl.contains(".html", ignoreCase = true)) {
                return precomputedFastSniff ?: probeLecteurFastOnly(lecteur)
            }

            // 1. Sniff HTTP rapide sur ce lecteur
            val fastSniff = precomputedFastSniff ?: withTimeoutOrNull(3_200L) {
                runCatching {
                    tryFastHttpSniff(cleanUrl, lecteur, DownloadQuality.AUTO)
                }.getOrNull()
            }

            val hasCompleteMaster = fastSniff != null &&
                (fastSniff.qualityDetails.count { it.isVerified } >= 2 ||
                    (fastSniff.qualityDetails.any { it.isVerified } && isMasterPlaylist(fastSniff.streamUrl)))

            if (hasCompleteMaster && !forcePlayProbe) {
                return fastSniff
            }

            // 2. Exécuter une vraie requête de bouton Play dans WebView sur ce lecteur
            val captured = webViewPoolSemaphore.withPermit {
                withTimeoutOrNull(12_000L) {
                    extractSingleServer(
                        lecteur = lecteur.copy(urlIframe = cleanUrl),
                        targetQuality = DownloadQuality.AUTO
                    )
                }
            }

            return if (captured != null) {
                enrichStreamResult(captured, fastSniff?.qualityDetails.orEmpty())
            } else {
                fastSniff
            }
        }

        // Sonder le 1er lecteur en priorité stricte ET les serveurs secondaires en parallèle (HTTP léger uniquement)
        val (primaryResult, backupFastResults) = coroutineScope {
            val primaryDeferred = async(Dispatchers.IO) {
                cachedFirstResult ?: probeLecteurWithPlay(firstLecteur)
            }
            val backupDeferreds = backupCandidates.map { backup ->
                async(Dispatchers.IO) {
                    probeLecteurFastOnly(backup)
                }
            }
            val primary = primaryDeferred.await()
            val backups = backupDeferreds.mapNotNull { it.await() }
            primary to backups
        }

        // Le 1er lecteur reste strictement prioritaire comme bestStream ;
        // repli vers les secondaires uniquement si le 1er lecteur n'a rien renvoyé
        var winningResult: StreamResult? = primaryResult ?: backupFastResults.firstOrNull {
            it.qualityDetails.any { d -> d.isVerified }
        } ?: backupFastResults.firstOrNull()

        if (winningResult == null) {
            for (fallbackCand in backupCandidates.take(3)) {
                winningResult = probeLecteurWithPlay(fallbackCand)
                if (winningResult != null) break
            }
        }

        if (winningResult != null) {
            // Fusionner toutes les qualités trouvées sur le 1er lecteur + les lecteurs secondaires répondants
            val allCollectedDetails = winningResult.qualityDetails + backupFastResults.flatMap { it.qualityDetails }
            val verifiedDetails = allCollectedDetails.filter { it.isVerified }
            val mergedDetails = if (verifiedDetails.isNotEmpty()) {
                HlsParser.mergeQualityDetails(verifiedDetails)
            } else {
                HlsParser.mergeQualityDetails(allCollectedDetails)
            }
            val combinedLabels = if (verifiedDetails.isNotEmpty()) {
                HlsParser.sortQualityLabels(mergedDetails.map { it.label })
            } else {
                HlsParser.sortQualityLabels(
                    mergedDetails.map { it.label }.ifEmpty {
                        winningResult.detectedQualities + backupFastResults.flatMap { it.detectedQualities }
                    }
                )
            }
            val mergedWinning = winningResult.copy(
                detectedQualities = combinedLabels,
                qualityDetails = mergedDetails
            )
            cacheCapturedStream(episode.key, strictLang, mergedWinning)
            return@withContext DetectedEpisodeQualities(
                qualities = combinedLabels,
                qualityDetails = mergedDetails,
                bestStream = mergedWinning
            )
        }

        val fallbackOnly = HlsParser.sortQualityLabels(
            extractQualityLabelsFromText("${firstLecteur.qualite} ${firstLecteur.nomServeur}")
        )
        DetectedEpisodeQualities(
            qualities = fallbackOnly,
            qualityDetails = emptyList(),
            bestStream = null
        )
    }

    suspend fun extractWithFallback(
        episode: GroupedEpisode,
        primaryLecteur: ResolvedLecteur,
        targetQuality: DownloadQuality = DownloadQuality.AUTO,
        timeoutPerServerMs: Long = 11_000L,
        maxCandidates: Int = 12,
        excludeLecteurIds: Set<String> = emptySet(),
        preferredLecteurId: String = "",
        strictLanguage: LangueCode? = null,
        onAttempt: ((index: Int, total: Int, serverName: String) -> Unit)? = null
    ): StreamResult? {
        val resolvedStrictLang: LangueCode? = strictLanguage?.toDownloadLanguageOrNull() ?: strictLanguage
        val primaryNormalized = primaryLecteur.copy(urlIframe = normalizeUrl(primaryLecteur.urlIframe))

        val activeOthers = episode.lecteurs
            .filter {
                it.id != primaryNormalized.id &&
                    !excludeLecteurIds.contains(it.id) &&
                    it.urlIframe.isNotBlank() &&
                    (resolvedStrictLang == null || it.langue.matchesDownloadLanguage(resolvedStrictLang))
            }
            .filter { it.statut == StatutLecteur.ACTIF }

        val sameLanguage = activeOthers
            .filter {
                if (resolvedStrictLang != null) it.langue.matchesDownloadLanguage(resolvedStrictLang)
                else it.langue == primaryNormalized.langue
            }
        val otherLanguages = if (resolvedStrictLang == null) {
            activeOthers.filter { it.langue != primaryNormalized.langue }
        } else {
            emptyList()
        }

        val primaryAllowed = resolvedStrictLang == null || primaryNormalized.langue.matchesDownloadLanguage(resolvedStrictLang)

        // Le 1er lecteur (primaryNormalized) est toujours #1, jamais relégué en 2e position
        val orderedCandidates = buildList {
            if (primaryAllowed &&
                primaryNormalized.urlIframe.isNotBlank() &&
                !excludeLecteurIds.contains(primaryNormalized.id)
            ) {
                add(primaryNormalized)
            }
            if (preferredLecteurId.isNotBlank()) {
                activeOthers.firstOrNull { it.id == preferredLecteurId }?.let { pref ->
                    if (none { it.id == pref.id || it.urlIframe == pref.urlIframe }) add(pref)
                }
            }
            sameLanguage.forEach { cand ->
                if (none { it.id == cand.id || it.urlIframe == cand.urlIframe }) add(cand)
            }
            otherLanguages.forEach { cand ->
                if (none { it.id == cand.id || it.urlIframe == cand.urlIframe }) add(cand)
            }
        }.take(maxCandidates)

        if (orderedCandidates.isEmpty()) return null

        // 1. Vérification instantanée si le 1er lecteur est déjà un flux direct
        val firstCand = orderedCandidates.first()
        val firstCleanUrl = normalizeUrl(firstCand.urlIframe)
        if (isDirectMediaUrl(firstCleanUrl) && !firstCleanUrl.contains(".html", ignoreCase = true)) {
            onAttempt?.invoke(1, orderedCandidates.size, firstCand.nomServeur)
            val uri = runCatching { Uri.parse(firstCleanUrl) }.getOrNull()
            val origin = if (uri?.host != null) "${uri.scheme ?: "https"}://${uri.host}" else ""
            val (ua, ck) = getEffectiveHeadersForUrl(firstCleanUrl, firstCleanUrl)
            if (probeStreamReachable(firstCleanUrl, firstCleanUrl, ua, ck)) {
                val enriched = enrichStreamResult(
                    StreamResult(
                        streamUrl = firstCleanUrl,
                        referer = firstCleanUrl,
                        userAgent = ua,
                        origin = origin,
                        cookie = ck,
                        usedLecteur = firstCand
                    )
                )
                cacheCapturedStream(episode.key, resolvedStrictLang, enriched)
                return enriched
            }
        } else {
            // 2a. Exécuter d'abord sur le 1er lecteur (sniff HTTP puis Play réel en WebView)
            onAttempt?.invoke(1, orderedCandidates.size, firstCand.nomServeur)
            val firstSniff = withTimeoutOrNull(3_000L) {
                runCatching {
                    tryFastHttpSniff(firstCleanUrl, firstCand, targetQuality)
                }.getOrNull()
            }
            if (firstSniff != null && (firstSniff.qualityDetails.size >= 2 || isMasterPlaylist(firstSniff.streamUrl) || targetQuality == DownloadQuality.AUTO)) {
                cacheCapturedStream(episode.key, resolvedStrictLang, firstSniff)
                return firstSniff
            }

            val firstWebCaptured = webViewPoolSemaphore.withPermit {
                withTimeoutOrNull(timeoutPerServerMs) {
                    extractSingleServer(
                        lecteur = firstCand.copy(urlIframe = firstCleanUrl),
                        targetQuality = targetQuality
                    )
                }
            }
            if (firstWebCaptured != null) {
                val enriched = enrichStreamResult(firstWebCaptured, firstSniff?.qualityDetails.orEmpty())
                cacheCapturedStream(episode.key, resolvedStrictLang, enriched)
                return enriched
            }
            if (firstSniff != null) {
                cacheCapturedStream(episode.key, resolvedStrictLang, firstSniff)
                return firstSniff
            }
        }

        val fallbackCandidates = orderedCandidates.drop(1)
        if (fallbackCandidates.isEmpty()) return null

        // 2b. Vérification directe sur les lecteurs de repli
        for ((idx, candidate) in fallbackCandidates.withIndex()) {
            val cleanUrl = normalizeUrl(candidate.urlIframe)
            if (isDirectMediaUrl(cleanUrl) && !cleanUrl.contains(".html", ignoreCase = true)) {
                onAttempt?.invoke(idx + 2, orderedCandidates.size, candidate.nomServeur)
                val uri = runCatching { Uri.parse(cleanUrl) }.getOrNull()
                val origin = if (uri?.host != null) "${uri.scheme ?: "https"}://${uri.host}" else ""
                val (ua, ck) = getEffectiveHeadersForUrl(cleanUrl, cleanUrl)
                if (probeStreamReachable(cleanUrl, cleanUrl, ua, ck)) {
                    val enriched = enrichStreamResult(
                        StreamResult(
                            streamUrl = cleanUrl,
                            referer = cleanUrl,
                            userAgent = ua,
                            origin = origin,
                            cookie = ck,
                            usedLecteur = candidate
                        )
                    )
                    cacheCapturedStream(episode.key, resolvedStrictLang, enriched)
                    return enriched
                }
            }
        }

        // 3. Pré-détection HTTP parallèle sur les lecteurs de repli
        onAttempt?.invoke(2, orderedCandidates.size, fallbackCandidates.first().nomServeur)
        val parallelFastSniff = withTimeoutOrNull(4_500L) {
            coroutineScope {
                val winner = CompletableDeferred<StreamResult?>()
                val remaining = AtomicInteger(fallbackCandidates.size)
                val jobs = fallbackCandidates.map { candidate ->
                    launch {
                        val res = runCatching {
                            tryFastHttpSniff(normalizeUrl(candidate.urlIframe), candidate, targetQuality)
                        }.getOrNull()
                        if (res != null) {
                            winner.complete(res)
                        } else if (remaining.decrementAndGet() == 0) {
                            winner.complete(null)
                        }
                    }
                }
                val resolved = winner.await()
                jobs.forEach { it.cancel() }
                resolved
            }
        }
        if (parallelFastSniff != null) {
            cacheCapturedStream(episode.key, resolvedStrictLang, parallelFastSniff)
            return parallelFastSniff
        }

        // 4. Repli WebView avec clic Play sur les lecteurs restants
        for (batch in fallbackCandidates.chunked(2)) {
            onAttempt?.invoke(2, orderedCandidates.size, batch.joinToString(" / ") { it.nomServeur })
            val batchWinner = coroutineScope {
                val winner = CompletableDeferred<StreamResult?>()
                val remaining = AtomicInteger(batch.size)
                val jobs = batch.map { candidate ->
                    launch {
                        val cleanUrl = normalizeUrl(candidate.urlIframe)
                        val captured = webViewPoolSemaphore.withPermit {
                            withTimeoutOrNull(timeoutPerServerMs) {
                                extractSingleServer(
                                    lecteur = candidate.copy(urlIframe = cleanUrl),
                                    targetQuality = targetQuality
                                )
                            }
                        }
                        if (captured != null) {
                            winner.complete(captured)
                        } else if (remaining.decrementAndGet() == 0) {
                            winner.complete(null)
                        }
                    }
                }
                val resolved = winner.await()
                jobs.forEach { it.cancel() }
                resolved
            }
            if (batchWinner != null) {
                val enriched = enrichStreamResult(batchWinner)
                cacheCapturedStream(episode.key, resolvedStrictLang, enriched)
                return enriched
            }
        }
        return null
    }

    private fun mightBeExtensionlessMediaRequest(request: WebResourceRequest): Boolean {
        if (!request.method.equals("GET", ignoreCase = true)) return false
        val url = request.url.toString()
        val lower = url.lowercase()
        val path = lower.substringBefore('?').substringBefore('#')
        if (blockedAssetExtensions.any { path.endsWith(it) } ||
            path.endsWith(".js") || path.endsWith(".css") || path.endsWith(".html") ||
            path.endsWith(".htm") || path.endsWith(".vtt") || path.endsWith(".srt") ||
            path.endsWith(".ts") || path.endsWith(".m4s")
        ) {
            return false
        }
        if (request.requestHeaders.keys.any { it.equals("Range", ignoreCase = true) }) return true
        val accept = request.requestHeaders["Accept"]?.lowercase().orEmpty()
        if (accept.contains("video") || accept.contains("mpegurl") || accept.contains("dash")) return true
        if (!request.isForMainFrame && (
                lower.contains("stream") || lower.contains("video") || lower.contains("hls") ||
                    lower.contains("master") || lower.contains("playlist") || lower.contains("manifest") ||
                    lower.contains("media") || lower.contains("chunk") || lower.contains("vid")
                )
        ) {
            return true
        }
        return false
    }

    private fun looksLikeMagicBytes(prefix: ByteArray, length: Int): String? {
        if (length <= 0) return null
        val headText = runCatching { String(prefix, 0, minOf(length, 16), Charsets.US_ASCII) }.getOrDefault("")
        if (headText.trimStart().startsWith("#EXTM3U", ignoreCase = true)) {
            return "application/vnd.apple.mpegurl"
        }
        if (length >= 8 &&
            prefix[4] == 'f'.code.toByte() &&
            prefix[5] == 't'.code.toByte() &&
            prefix[6] == 'y'.code.toByte() &&
            prefix[7] == 'p'.code.toByte()
        ) {
            return "video/mp4"
        }
        if (length >= 4 &&
            prefix[0] == 0x1A.toByte() &&
            prefix[1] == 0x45.toByte() &&
            prefix[2] == 0xDF.toByte() &&
            prefix[3] == 0xA3.toByte()
        ) {
            return "video/webm"
        }
        return null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun extractSingleServer(
        lecteur: ResolvedLecteur,
        targetQuality: DownloadQuality
    ): StreamResult? =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                val mainHandler = Handler(Looper.getMainLooper())
                val iframeUrl = normalizeUrl(lecteur.urlIframe)
                val iframeUri = runCatching { Uri.parse(iframeUrl) }.getOrNull()
                val iframeScheme = iframeUri?.scheme?.lowercase().orEmpty()
                if (iframeScheme != "http" && iframeScheme != "https") {
                    if (continuation.isActive) continuation.resume(null)
                    return@suspendCancellableCoroutine
                }
                val originHost = iframeUri?.host.orEmpty()
                val baseOrigin = if (originHost.isNotBlank()) "$iframeScheme://$originHost" else ""

                val webView = runCatching {
                    WebView(context.applicationContext).apply {
                        alpha = 0f
                        isClickable = true
                        isFocusable = true
                        isFocusableInTouchMode = true
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            @Suppress("DEPRECATION")
                            allowFileAccessFromFileURLs = false
                            @Suppress("DEPRECATION")
                            allowUniversalAccessFromFileURLs = false
                            @Suppress("DEPRECATION")
                            setGeolocationEnabled(false)
                            @Suppress("DEPRECATION")
                            saveFormData = false
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                safeBrowsingEnabled = true
                            }
                            mediaPlaybackRequiresUserGesture = false
                            loadsImagesAutomatically = false
                            blockNetworkImage = true
                            setSupportMultipleWindows(false)
                            javaScriptCanOpenWindowsAutomatically = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            val rawUa = userAgentString.orEmpty()
                            if (rawUa.isNotBlank()) {
                                userAgentString = rawUa.replace("; wv)", ")").replace("Version/4.0 ", "")
                            }
                        }
                    }
                }.getOrNull()

                if (webView == null) {
                    if (continuation.isActive) continuation.resume(null)
                    return@suspendCancellableCoroutine
                }

                runCatching {
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
                }

                webView.measure(
                    View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)
                )
                webView.layout(0, 0, 1280, 720)

                val defaultUserAgent = webView.settings.userAgentString ?: defaultMobileUserAgent
                val resolved = AtomicBoolean(false)
                val destroyed = AtomicBoolean(false)
                val firstDiscoveredAtMs = AtomicLong(0L)
                val pendingFinalizeRunnable = AtomicReference<Runnable?>(null)
                val lastTouchTapAt = AtomicLong(0L)
                val discovered = CopyOnWriteArrayList<DiscoveredCandidate>()
                val handlerToken = Any()
                var currentPageUrl = iframeUrl

                fun destroySafe() {
                    if (!destroyed.compareAndSet(false, true)) return
                    mainHandler.removeCallbacksAndMessages(handlerToken)
                    mainHandler.post {
                        runCatching {
                            (webView.parent as? ViewGroup)?.removeView(webView)
                            webView.stopLoading()
                            webView.loadUrl("about:blank")
                            webView.clearHistory()
                            webView.webChromeClient = null
                            webView.webViewClient = WebViewClient()
                            webView.removeAllViews()
                        }
                        mainHandler.postDelayed({
                            runCatching { webView.destroy() }
                        }, 120L)
                    }
                }

                fun persistCloudflareCookiesIfAny(targetUrl: String) {
                    runCatching {
                        val c1 = CookieManager.getInstance().getCookie(targetUrl).orEmpty()
                        val c2 = CookieManager.getInstance().getCookie(currentPageUrl).orEmpty()
                        val combined = listOf(c1, c2).filter { it.isNotBlank() }.distinct().joinToString("; ")
                        if (combined.contains("cf_clearance") || combined.isNotBlank()) {
                            CloudflareSessionStore.saveSession(context, targetUrl, combined, defaultUserAgent)
                            CloudflareSessionStore.saveSession(context, currentPageUrl, combined, defaultUserAgent)
                            CookieManager.getInstance().flush()
                        }
                    }
                }

                fun finalizeBestCandidate() {
                    if (!resolved.compareAndSet(false, true)) return
                    mainHandler.post {
                        val candidatesSnapshot = discovered.toList()
                        val best = chooseBestCandidate(candidatesSnapshot, targetQuality)
                        if (best == null) {
                            destroySafe()
                            if (continuation.isActive) continuation.resume(null)
                            return@post
                        }
                        val pageRef = best.pageUrl.ifBlank { currentPageUrl }.ifBlank { iframeUrl }
                        val cookieStr = runCatching {
                            val c1 = CookieManager.getInstance().getCookie(best.url).orEmpty()
                            val c2 = CookieManager.getInstance().getCookie(pageRef).orEmpty()
                            listOf(c1, c2).filter { it.isNotBlank() }.distinct().joinToString("; ")
                        }.getOrDefault("")

                        if (cookieStr.isNotBlank()) {
                            CloudflareSessionStore.saveSession(context, best.url, cookieStr, defaultUserAgent)
                            CloudflareSessionStore.saveSession(context, pageRef, cookieStr, defaultUserAgent)
                        }

                        val result = StreamResult(
                            streamUrl = best.url.trim(),
                            referer = best.headers["Referer"] ?: pageRef,
                            userAgent = best.headers["User-Agent"] ?: defaultUserAgent,
                            origin = best.headers["Origin"] ?: baseOrigin,
                            cookie = cookieStr,
                            usedLecteur = lecteur,
                            qualityDetails = extractQualityDetailsFromCandidates(candidatesSnapshot),
                            alternateStreamUrls = candidatesSnapshot.map { it.url }.distinct().take(6)
                        )
                        destroySafe()
                        if (continuation.isActive) {
                            continuation.resume(result)
                        }
                    }
                }

                fun scheduleGraceFinalize(delayMs: Long) {
                    if (resolved.get() || destroyed.get()) return
                    val now = SystemClock.uptimeMillis()
                    val firstAt = firstDiscoveredAtMs.get().takeIf { it > 0L } ?: now
                    val maxTotalGraceMs = 3_500L
                    val remainingCap = (firstAt + maxTotalGraceMs - now).coerceAtLeast(150L)
                    val effectiveDelay = minOf(delayMs, remainingCap)

                    mainHandler.post {
                        if (resolved.get() || destroyed.get()) return@post
                        pendingFinalizeRunnable.getAndSet(null)?.let { mainHandler.removeCallbacks(it) }
                        val r = Runnable { finalizeBestCandidate() }
                        pendingFinalizeRunnable.set(r)
                        HandlerCompat.postDelayed(mainHandler, r, handlerToken, effectiveDelay)
                    }
                }

                fun recordCandidate(
                    streamUrl: String,
                    qualityLabel: String? = null,
                    headers: Map<String, String> = emptyMap(),
                    forceAccept: Boolean = false
                ) {
                    val clean = normalizeUrl(streamUrl)
                    if (!forceAccept && !isLikelyStreamUrl(clean)) return
                    if (decoyKeywords.any { clean.contains(it, ignoreCase = true) }) return
                    if (resolved.get()) return

                    val qh = parseQualityHeight(qualityLabel) ?: parseQualityHeight(clean)
                    val isNew = discovered.none { it.url == clean }
                    if (isNew) {
                        discovered.add(
                            DiscoveredCandidate(
                                url = clean,
                                qualityHeight = qh,
                                headers = headers,
                                pageUrl = currentPageUrl
                            )
                        )
                    }

                    // Synthèse des variantes sœurs VOE (_n = 1080p, _l = 480p, _h = 720p)
                    val voeNMatch = Regex("""_n(/index-v\d|\.m3u8)""", RegexOption.IGNORE_CASE).find(clean)
                    val voeLMatch = Regex("""_l(/index-v\d|\.m3u8)""", RegexOption.IGNORE_CASE).find(clean)
                    val voeHMatch = Regex("""_h(/index-v\d|\.m3u8)""", RegexOption.IGNORE_CASE).find(clean)

                    if (voeNMatch != null) {
                        val sisterL = clean.replace(voeNMatch.value, "_l" + voeNMatch.groupValues[1])
                        if (discovered.none { it.url == sisterL }) {
                            discovered.add(DiscoveredCandidate(url = sisterL, qualityHeight = 480, headers = headers, pageUrl = currentPageUrl))
                        }
                    } else if (voeLMatch != null) {
                        val sisterN = clean.replace(voeLMatch.value, "_n" + voeLMatch.groupValues[1])
                        if (discovered.none { it.url == sisterN }) {
                            discovered.add(DiscoveredCandidate(url = sisterN, qualityHeight = 1080, headers = headers, pageUrl = currentPageUrl))
                        }
                    } else if (voeHMatch != null) {
                        val sisterN = clean.replace(voeHMatch.value, "_n" + voeHMatch.groupValues[1])
                        val sisterL = clean.replace(voeHMatch.value, "_l" + voeHMatch.groupValues[1])
                        if (discovered.none { it.url == sisterN }) {
                            discovered.add(DiscoveredCandidate(url = sisterN, qualityHeight = 1080, headers = headers, pageUrl = currentPageUrl))
                        }
                        if (discovered.none { it.url == sisterL }) {
                            discovered.add(DiscoveredCandidate(url = sisterL, qualityHeight = 480, headers = headers, pageUrl = currentPageUrl))
                        }
                    }

                    val wasFirst = firstDiscoveredAtMs.compareAndSet(0L, SystemClock.uptimeMillis())
                    if (!isNew && !wasFirst) return

                    when {
                        qh != null && targetQuality != DownloadQuality.AUTO && qh == targetQuality.maxHeight -> {
                            scheduleGraceFinalize(450L)
                        }
                        isMasterPlaylist(clean) -> {
                            scheduleGraceFinalize(850L)
                        }
                        targetQuality == DownloadQuality.AUTO -> {
                            scheduleGraceFinalize(if (wasFirst) 2_200L else 950L)
                        }
                        isAdaptivePlaylist(clean) -> {
                            scheduleGraceFinalize(if (wasFirst) 1_600L else 850L)
                        }
                        else -> {
                            scheduleGraceFinalize(if (wasFirst) 1_400L else 800L)
                        }
                    }
                }

                val jsBridge = object {
                    @JavascriptInterface
                    fun onStreamFound(url: String?, quality: String?) {
                        val rawUrl = url?.trim() ?: return
                        if (rawUrl.length > 2048 || discovered.size >= 40) return
                        val lower = rawUrl.lowercase()
                        if (!lower.startsWith("http://") && !lower.startsWith("https://") && !lower.startsWith("//")) return
                        val safeQuality = quality?.trim()?.take(32)
                        recordCandidate(rawUrl, safeQuality)
                    }
                }
                webView.addJavascriptInterface(jsBridge, "CineFlowBridge")

                val stealthAndHookJs = """
                    (function() {
                      try {
                        // Mode furtif anti-détection WebView
                        try {
                          Object.defineProperty(navigator, 'webdriver', { get: function() { return false; }, configurable: true });
                        } catch (e) {}
                        try {
                          if (!window.chrome) { window.chrome = { runtime: {} }; }
                        } catch (e) {}
                        try {
                          Object.defineProperty(navigator, 'languages', { get: function() { return ['fr-FR', 'fr', 'en-US', 'en']; }, configurable: true });
                        } catch (e) {}

                        // Bloquer les popups et redirections publicitaires JS
                        window.open = function() { return null; };
                        window.alert = function() {};
                        window.confirm = function() { return false; };
                        window.prompt = function() { return null; };

                        if (!window.__cfHooked) {
                          window.__cfHooked = true;
                          var origOpen = XMLHttpRequest.prototype.open;
                          XMLHttpRequest.prototype.open = function(method, url) {
                            try { if (url) CineFlowBridge.onStreamFound(String(url), ''); } catch (e) {}
                            return origOpen.apply(this, arguments);
                          };
                          if (window.fetch) {
                            var origFetch = window.fetch;
                            window.fetch = function(input) {
                              try {
                                var u = typeof input === 'string' ? input : (input && input.url);
                                if (u) CineFlowBridge.onStreamFound(String(u), '');
                              } catch (e) {}
                              return origFetch.apply(this, arguments);
                            };
                          }
                          try {
                            var desc = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'src');
                            if (desc && desc.set) {
                              Object.defineProperty(HTMLMediaElement.prototype, 'src', {
                                get: desc.get,
                                set: function(val) {
                                  try {
                                    this.muted = true;
                                    if (val) CineFlowBridge.onStreamFound(String(val), '');
                                  } catch (e) {}
                                  return desc.set.call(this, val);
                                },
                                configurable: true
                              });
                            }
                          } catch (e) {}
                          try {
                            var origSetAttr = Element.prototype.setAttribute;
                            Element.prototype.setAttribute = function(name, val) {
                              try {
                                if (name && String(name).toLowerCase() === 'src' && val) {
                                  CineFlowBridge.onStreamFound(String(val), '');
                                }
                              } catch (e) {}
                              return origSetAttr.apply(this, arguments);
                            };
                          } catch (e) {}
                          if (window.MutationObserver && document.documentElement) {
                            new MutationObserver(function(mutations) {
                              for (var m = 0; m < mutations.length; m++) {
                                var added = mutations[m].addedNodes;
                                for (var n = 0; n < added.length; n++) {
                                  var node = added[n];
                                  if (node && node.querySelectorAll) {
                                    var media = node.querySelectorAll('video, source');
                                    for (var idx = 0; idx < media.length; idx++) {
                                      if (media[idx].tagName === 'VIDEO') { media[idx].muted = true; }
                                      var srcAttr = media[idx].src || media[idx].getAttribute('src');
                                      if (srcAttr && srcAttr.indexOf('http') === 0) {
                                        CineFlowBridge.onStreamFound(srcAttr, '');
                                      }
                                    }
                                  }
                                }
                              }
                            }).observe(document.documentElement, { childList: true, subtree: true });
                          }
                        }

                        var sources = document.querySelectorAll('video source, source');
                        for (var s = 0; s < sources.length; s++) {
                          var sUrl = sources[s].src || sources[s].getAttribute('src');
                          var sLabel = sources[s].getAttribute('label') || sources[s].getAttribute('size') || sources[s].getAttribute('data-res') || '';
                          if (sUrl && sUrl.indexOf('http') === 0) {
                            CineFlowBridge.onStreamFound(sUrl, sLabel);
                          }
                        }

                        var vids = document.querySelectorAll('video');
                        for (var j = 0; j < vids.length; j++) {
                          vids[j].muted = true;
                          vids[j].setAttribute('muted', '');
                          var src = vids[j].currentSrc || vids[j].src || vids[j].getAttribute('src');
                          if (src && src.indexOf('http') === 0 && src.indexOf('blob:') !== 0) {
                            CineFlowBridge.onStreamFound(src, '');
                          }
                          try { if (vids[j].paused && vids[j].play) vids[j].play().catch(function(){}); } catch (e) {}
                        }

                        if (typeof jwplayer === 'function') {
                          try {
                            var pl = jwplayer().getPlaylist && jwplayer().getPlaylist();
                            if (pl && pl[0] && pl[0].sources) {
                              pl[0].sources.forEach(function(item) {
                                if (item && item.file) CineFlowBridge.onStreamFound(item.file, item.label || '');
                              });
                            }
                          } catch (e) {}
                        }

                        if (window.performance && performance.getEntriesByType) {
                          var entries = performance.getEntriesByType('resource');
                          for (var k = entries.length - 1; k >= 0; k--) {
                            var name = entries[k].name || '';
                            if (/\.(m3u8|mpd|mp4|webm|m4v)(\?|$)/i.test(name) || name.indexOf('/get_video') !== -1 || name.indexOf('videoplayback') !== -1) {
                              CineFlowBridge.onStreamFound(name, '');
                            }
                          }
                        }
                      } catch (e) {}
                    })();
                """.trimIndent()

                val findPlayTargetJs = """
                    (function() {
                      try {
                        var selectors = [
                          '.play_ready',
                          '[class*="play_ready" i]',
                          '[id*="play_ready" i]',
                          '.btn-play',
                          '#btn-play',
                          '.vjs-big-play-button',
                          '.plyr__control--overlaid',
                          '.jw-icon-display',
                          '.jw-display-icon-container',
                          '[aria-label*="play" i]',
                          '[title*="play" i]',
                          '[class*="play-btn" i]',
                          '[class*="play_btn" i]',
                          '[class*="play" i]',
                          'button.play',
                          '#play',
                          'button',
                          'video',
                          'iframe'
                        ];
                        var vw = window.innerWidth || 1280;
                        var vh = window.innerHeight || 720;
                        var bestRatio = null;
                        for (var i = 0; i < selectors.length; i++) {
                          var els = document.querySelectorAll(selectors[i]);
                          for (var j = 0; j < els.length; j++) {
                            var el = els[j];
                            if (!el || !el.getBoundingClientRect) continue;
                            var cs = window.getComputedStyle ? window.getComputedStyle(el) : null;
                            if (cs && (cs.display === 'none' || cs.visibility === 'hidden' || parseFloat(cs.opacity) === 0)) continue;
                            var r = el.getBoundingClientRect();
                            if (r.width >= 16 && r.height >= 16 && r.bottom > 0 && r.right > 0 && r.top < vh && r.left < vw) {
                              if (el.tagName === 'VIDEO') { el.muted = true; }
                              var cx = (r.left + r.width * 0.5) / vw;
                              var cy = (r.top + r.height * 0.5) / vh;
                              if (cx >= 0.02 && cx <= 0.98 && cy >= 0.02 && cy <= 0.98) {
                                bestRatio = cx.toFixed(4) + ',' + cy.toFixed(4);
                                break;
                              }
                            }
                          }
                          if (bestRatio) break;
                        }
                        return bestRatio || '0.5,0.5';
                      } catch (e) {
                        return '0.5,0.5';
                      }
                    })();
                """.trimIndent()

                fun dispatchRealTouchTap(force: Boolean = false) {
                    if (resolved.get() || destroyed.get() || !continuation.isActive) return
                    val now = SystemClock.uptimeMillis()
                    if (!force && now - lastTouchTapAt.get() < 650L) return
                    lastTouchTapAt.set(now)

                    runCatching {
                        val triggerDomPlayJs = """
                            (function() {
                              try {
                                function scanDoc(doc, win) {
                                  if (!doc) return;
                                  var vids = doc.querySelectorAll('video');
                                  var alreadyPlaying = false;
                                  for (var v = 0; v < vids.length; v++) {
                                    vids[v].muted = true;
                                    var vSrc = vids[v].currentSrc || vids[v].src || vids[v].getAttribute('src');
                                    if (vSrc && vSrc.indexOf('http') === 0 && vSrc.indexOf('blob:') !== 0) {
                                      CineFlowBridge.onStreamFound(vSrc, '');
                                    }
                                    if (!vids[v].paused && vids[v].readyState >= 2 && vSrc) {
                                      alreadyPlaying = true;
                                    }
                                    try { if (vids[v].paused && vids[v].play) vids[v].play().catch(function(){}); } catch (e) {}
                                  }
                                  if (alreadyPlaying) return;

                                  var playSelectors = [
                                    '.play_ready',
                                    '[class*="play_ready" i]',
                                    '[id*="play_ready" i]',
                                    '.btn-play',
                                    '#btn-play',
                                    '[class*="play-btn" i]',
                                    '[class*="play_btn" i]',
                                    'button.play',
                                    '#play',
                                    '.vjs-big-play-button',
                                    '.plyr__control--overlaid',
                                    '.jw-icon-display',
                                    '.jw-display-icon-container',
                                    '[aria-label*="play" i]',
                                    '[title*="play" i]'
                                  ];
                                  var clickedAny = false;
                                  for (var s = 0; s < playSelectors.length; s++) {
                                    var btns = doc.querySelectorAll(playSelectors[s]);
                                    for (var b = 0; b < btns.length; b++) {
                                      var el = btns[b];
                                      try {
                                        el.dispatchEvent(new MouseEvent('pointerdown', { bubbles: true, cancelable: true, view: win }));
                                        el.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true, view: win }));
                                        el.dispatchEvent(new MouseEvent('pointerup', { bubbles: true, cancelable: true, view: win }));
                                        el.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, cancelable: true, view: win }));
                                        el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, view: win }));
                                        if (el.click) el.click();
                                        clickedAny = true;
                                      } catch (e) {}
                                    }
                                  }
                                  if (!clickedAny) {
                                    var fallbackBtns = doc.querySelectorAll('button, [role="button"]');
                                    if (fallbackBtns.length > 0 && fallbackBtns.length <= 4) {
                                      for (var f = 0; f < fallbackBtns.length; f++) {
                                        try {
                                          fallbackBtns[f].dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, view: win }));
                                          if (fallbackBtns[f].click) fallbackBtns[f].click();
                                        } catch (e) {}
                                      }
                                    }
                                  }
                                  var iframes = doc.querySelectorAll('iframe');
                                  for (var i = 0; i < iframes.length; i++) {
                                    try {
                                      if (iframes[i].contentDocument) {
                                        scanDoc(iframes[i].contentDocument, iframes[i].contentWindow || win);
                                      }
                                    } catch (e) {}
                                  }
                                }
                                scanDoc(document, window);
                              } catch (e) {}
                            })();
                        """.trimIndent()
                        webView.evaluateJavascript(triggerDomPlayJs, null)
                        webView.evaluateJavascript(stealthAndHookJs, null)
                        webView.evaluateJavascript(findPlayTargetJs) { raw ->
                            if (resolved.get() || destroyed.get() || !continuation.isActive) return@evaluateJavascript
                            val clean = raw.orEmpty().trim().removeSurrounding("\"")
                            val parts = clean.split(",")
                            val nx = (parts.getOrNull(0)?.toFloatOrNull() ?: 0.5f).coerceIn(0.08f, 0.92f)
                            val ny = (parts.getOrNull(1)?.toFloatOrNull() ?: 0.5f).coerceIn(0.08f, 0.92f)

                            val vw = webView.width.takeIf { it > 0 }?.toFloat() ?: 1280f
                            val vh = webView.height.takeIf { it > 0 }?.toFloat() ?: 720f
                            val jitterX = (Random.nextFloat() - 0.5f) * 8f
                            val jitterY = (Random.nextFloat() - 0.5f) * 8f
                            val tapX = (nx * vw + jitterX).coerceIn(4f, vw - 4f)
                            val tapY = (ny * vh + jitterY).coerceIn(4f, vh - 4f)

                            val downAt = SystemClock.uptimeMillis()
                            val holdMs = Random.nextLong(50L, 111L)
                            val downEvent = MotionEvent.obtain(downAt, downAt, MotionEvent.ACTION_DOWN, tapX, tapY, 0)
                            runCatching { webView.dispatchTouchEvent(downEvent) }
                            downEvent.recycle()

                            HandlerCompat.postDelayed(mainHandler, {
                                val upAt = SystemClock.uptimeMillis()
                                val upEvent = MotionEvent.obtain(downAt, upAt, MotionEvent.ACTION_UP, tapX, tapY, 0)
                                if (!destroyed.get() && !resolved.get()) {
                                    runCatching { webView.dispatchTouchEvent(upEvent) }
                                }
                                upEvent.recycle()
                            }, handlerToken, holdMs)
                        }
                    }
                }

                webView.webChromeClient = object : WebChromeClient() {
                    override fun onCreateWindow(
                        view: WebView?,
                        isDialog: Boolean,
                        isUserGesture: Boolean,
                        resultMsg: Message?
                    ): Boolean = false

                    override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                        result?.cancel()
                        return true
                    }

                    override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                        result?.cancel()
                        return true
                    }

                    override fun onJsPrompt(
                        view: WebView?,
                        url: String?,
                        message: String?,
                        defaultValue: String?,
                        result: JsPromptResult?
                    ): Boolean {
                        result?.cancel()
                        return true
                    }
                }

                webView.webViewClient = object : WebViewClient() {
                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: RenderProcessGoneDetail?
                    ): Boolean {
                        destroySafe()
                        if (resolved.compareAndSet(false, true) && continuation.isActive) {
                            continuation.resume(null)
                        }
                        return true
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val url = request?.url?.toString().orEmpty()
                        val scheme = request?.url?.scheme?.lowercase().orEmpty()
                        val host = request?.url?.host.orEmpty()

                        if (scheme != "http" && scheme != "https") return true
                        if (adDomains.any { host.contains(it, ignoreCase = true) }) return true
                        if (decoyKeywords.any { url.contains(it, ignoreCase = true) }) return true
                        if (request?.isForMainFrame == false && request.hasGesture()) {
                            // Bloquer les popups déclenchés au clic sur un overlay pub
                            return true
                        }
                        if (request?.isForMainFrame == true && url.isNotBlank()) {
                            currentPageUrl = url
                        }
                        return false
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        if (!url.isNullOrBlank()) currentPageUrl = url
                        runCatching { view?.evaluateJavascript(stealthAndHookJs, null) }

                        // Tentatives de sondage + boucle de clics Play espacés (~1.4s comme VidGrab play_ready)
                        listOf(300L, 900L, 1_800L, 3_400L, 5_200L).forEach { delayMs ->
                            HandlerCompat.postDelayed(mainHandler, {
                                if (!resolved.get() && !destroyed.get() && continuation.isActive) {
                                    runCatching { view?.evaluateJavascript(stealthAndHookJs, null) }
                                }
                            }, handlerToken, delayMs)
                        }
                        listOf(400L, 1_750L, 3_150L, 4_600L, 6_100L, 7_600L).forEach { tapDelayMs ->
                            HandlerCompat.postDelayed(mainHandler, {
                                dispatchRealTouchTap()
                            }, handlerToken, tapDelayMs)
                        }
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (!url.isNullOrBlank()) {
                            currentPageUrl = url
                            persistCloudflareCookiesIfAny(url)
                        }
                        if (resolved.get() || destroyed.get()) return
                        runCatching { view?.evaluateJavascript(stealthAndHookJs, null) }
                        HandlerCompat.postDelayed(mainHandler, {
                            dispatchRealTouchTap(force = true)
                        }, handlerToken, 200L)
                    }

                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest
                    ): WebResourceResponse? {
                        val url = request.url.toString()
                        val host = request.url.host.orEmpty()

                        if (adDomains.any { host.contains(it, ignoreCase = true) } ||
                            decoyKeywords.any { url.contains(it, ignoreCase = true) }
                        ) {
                            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        }

                        if (!resolved.get() && isLikelyStreamUrl(url)) {
                            recordCandidate(url, null, request.requestHeaders ?: emptyMap())
                            return super.shouldInterceptRequest(view, request)
                        }

                        val cleanPath = url.lowercase().substringBefore('?').substringBefore('#')
                        if (blockedAssetExtensions.any { cleanPath.endsWith(it) }) {
                            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        }

                        // Inspection Content-Type / magic bytes pour flux sans extension (#EXTM3U, ftyp, EBML)
                        if (!resolved.get() && !destroyed.get() && mightBeExtensionlessMediaRequest(request)) {
                            val reqHeaders = request.requestHeaders ?: emptyMap()
                            val sniffedResponse = runCatching {
                                val reqBuilder = Request.Builder().url(url)
                                reqHeaders.forEach { (k, v) ->
                                    if (!k.equals("Accept-Encoding", ignoreCase = true)) {
                                        reqBuilder.header(k, v)
                                    }
                                }
                                if (reqHeaders.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                                    reqBuilder.header("User-Agent", defaultUserAgent)
                                }
                                val cookieStr = runCatching { CookieManager.getInstance().getCookie(url).orEmpty() }.getOrDefault("")
                                if (cookieStr.isNotBlank() && reqHeaders.keys.none { it.equals("Cookie", ignoreCase = true) }) {
                                    reqBuilder.header("Cookie", cookieStr)
                                }

                                val response = Http.client.newCall(reqBuilder.build()).execute()
                                val finalUrl = response.request.url.toString()
                                val ct = response.header("Content-Type")?.lowercase().orEmpty()
                                val code = response.code

                                if (code !in 200..299 && code != 206) {
                                    response.close()
                                    return@runCatching null
                                }

                                if (ct.startsWith("video/") || ct.contains("mpegurl") || ct.contains("dash+xml")) {
                                    recordCandidate(finalUrl, null, reqHeaders, forceAccept = true)
                                    response.close()
                                    return@runCatching WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                }

                                val body = response.body
                                if (body == null) {
                                    response.close()
                                    return@runCatching null
                                }

                                val stream = body.byteStream()
                                val prefix = ByteArray(64)
                                var prefixLen = 0
                                while (prefixLen < prefix.size) {
                                    val r = stream.read(prefix, prefixLen, prefix.size - prefixLen)
                                    if (r <= 0) break
                                    prefixLen += r
                                }
                                val prefixExact = prefix.copyOf(prefixLen)
                                val magicMime = looksLikeMagicBytes(prefixExact, prefixLen)

                                if (magicMime != null) {
                                    recordCandidate(finalUrl, null, reqHeaders, forceAccept = true)
                                    if (magicMime == "application/vnd.apple.mpegurl") {
                                        val wrapped = object : FilterInputStream(
                                            SequenceInputStream(ByteArrayInputStream(prefixExact), stream)
                                        ) {
                                            override fun close() {
                                                runCatching { super.close() }
                                                runCatching { response.close() }
                                            }
                                        }
                                        return@runCatching WebResourceResponse(magicMime, "utf-8", wrapped)
                                    } else {
                                        response.close()
                                        return@runCatching WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                    }
                                }

                                val mimeClean = ct.substringBefore(';').ifBlank { "application/octet-stream" }
                                val charset = ct.substringAfter("charset=", "utf-8").substringBefore(';').ifBlank { "utf-8" }
                                val passThrough = object : FilterInputStream(
                                    SequenceInputStream(ByteArrayInputStream(prefixExact), stream)
                                ) {
                                    override fun close() {
                                        runCatching { super.close() }
                                        runCatching { response.close() }
                                    }
                                }
                                WebResourceResponse(mimeClean, charset, passThrough)
                            }.getOrNull()

                            if (sniffedResponse != null) {
                                return sniffedResponse
                            }
                        }

                        return super.shouldInterceptRequest(view, request)
                    }
                }

                webView.loadUrl(iframeUrl)

                continuation.invokeOnCancellation {
                    destroySafe()
                }
            }
        }
}
