package com.cineflow.app.extractor

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.util.Base64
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
import com.cineflow.app.worker.CloudflareSessionStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

data class StreamResult(
    val streamUrl: String,
    val referer: String,
    val userAgent: String,
    val origin: String,
    val cookie: String = "",
    val usedLecteur: ResolvedLecteur,
    val detectedQualities: List<String> = emptyList()
)

data class DetectedEpisodeQualities(
    val qualities: List<String>,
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
 * 2) Repli WebView plafonné globalement à 2 instances simultanées (Semaphore(2)) avec gestion
 *    onRenderProcessGone, blocage des popups/pubs et résolution automatique des challenges Cloudflare.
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
        "clickadu", "favicon", "trailer", "teaser", "sample.mp4"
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

    private val streamInfRegex = Regex(
        """#EXT-X-STREAM-INF:([^\r\n]+)""",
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

    private fun parseQualityHeight(labelOrUrl: String?): Int? {
        if (labelOrUrl.isNullOrBlank()) return null
        val match = Regex("(2160|1440|1080|720|480|360|240|144)p?", RegexOption.IGNORE_CASE)
            .find(labelOrUrl)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    private fun mapHeightToLabel(height: Int): String = when {
        height >= 900 -> "1080p"
        height >= 600 -> "720p"
        height >= 420 -> "480p"
        height >= 300 -> "360p"
        else -> "240p"
    }

    private fun sortQualityLabels(labels: Iterable<String>): List<String> {
        val order = mapOf("1080p" to 0, "720p" to 1, "480p" to 2, "360p" to 3, "240p" to 4)
        return labels.distinct().sortedBy { order[it] ?: 99 }
    }

    private fun extractQualityLabelsFromText(text: String?): List<String> {
        if (text.isNullOrBlank()) return emptyList()
        val found = linkedSetOf<String>()
        Regex("(2160|1440|1080|720|480|360|240)p?", RegexOption.IGNORE_CASE)
            .findAll(text)
            .forEach { m ->
                m.groupValues.getOrNull(1)?.toIntOrNull()?.let { h ->
                    found.add(mapHeightToLabel(h))
                }
            }
        val upper = text.uppercase()
        if (upper.contains("FHD")) found.add("1080p")
        if (upper.contains("HD") && !upper.contains("FHD") && found.isEmpty()) found.add("720p")
        return sortQualityLabels(found)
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

    private suspend fun parseHlsMasterQualities(m3u8Url: String, referer: String): List<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val (ua, cookie) = getEffectiveHeadersForUrl(m3u8Url, referer)
                val conn = (URL(m3u8Url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 2_400
                    readTimeout = 2_600
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", ua)
                    setRequestProperty("Accept-Language", "fr-FR,fr;q=0.9,en;q=0.8")
                    if (referer.isNotBlank()) setRequestProperty("Referer", referer)
                    if (cookie.isNotBlank()) setRequestProperty("Cookie", cookie)
                }
                if (conn.responseCode !in 200..299) {
                    conn.disconnect()
                    return@runCatching emptyList()
                }
                val text = conn.inputStream?.bufferedReader()?.use { it.readText().take(120_000) }.orEmpty()
                conn.disconnect()
                if (!text.contains("#EXTM3U")) return@runCatching emptyList()

                val found = linkedSetOf<String>()
                streamInfRegex.findAll(text).forEach { m ->
                    val attrs = m.groupValues[1]
                    Regex("RESOLUTION=\\d+x(\\d+)", RegexOption.IGNORE_CASE).find(attrs)
                        ?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { h ->
                            found.add(mapHeightToLabel(h))
                        }
                    Regex("NAME=\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(attrs)
                        ?.groupValues?.getOrNull(1)?.let { name ->
                            found.addAll(extractQualityLabelsFromText(name))
                        }
                }
                sortQualityLabels(found)
            }.getOrDefault(emptyList())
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
        val adaptive = masterAdaptive ?: candidates.firstOrNull { isAdaptivePlaylist(it.url) }
        if (targetQuality != DownloadQuality.AUTO && adaptive != null) {
            return adaptive
        }

        val withHeights = candidates.map { c ->
            c to (c.qualityHeight ?: parseQualityHeight(c.url))
        }

        if (targetQuality == DownloadQuality.AUTO) {
            val highestDirect = withHeights
                .filter { it.second != null }
                .maxByOrNull { it.second ?: 0 }
                ?.first
            return adaptive ?: highestDirect ?: candidates.first()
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
        return lowestKnown ?: adaptive ?: candidates.first()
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

    /**
     * Décompresse les scripts obfusqués Dean Edwards (`eval(function(p,a,c,k,e,d){...})`),
     * y compris les doubles couches imbriquées, sans lancer de WebView.
     */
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

        // 1. Streamtape (`robotlink` / `norobotlink`)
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

        // 2. Mixdrop (`MDCore.wurl`)
        Regex("""MDCore\.wurl\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.getOrNull(1)?.let { wurl ->
                found.add(normalizeUrl(wurl))
            }

        // 3. VOE / JSON direct file/hls/mp4 keys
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
                return@runCatching StreamResult(
                    streamUrl = finalUrl,
                    referer = finalUrl,
                    userAgent = effectiveUa,
                    origin = finalOrigin,
                    cookie = effectiveCookie,
                    usedLecteur = lecteur,
                    detectedQualities = extractQualityLabelsFromText("${lecteur.qualite} $finalUrl")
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
                val qLabels = if (isAdaptivePlaylist(best.url)) {
                    parseHlsMasterQualities(best.url, finalUrl).ifEmpty {
                        extractQualityLabelsFromText("${lecteur.qualite} ${best.url}")
                    }
                } else {
                    extractQualityLabelsFromText("${lecteur.qualite} ${best.url}")
                }
                StreamResult(
                    streamUrl = best.url,
                    referer = finalUrl,
                    userAgent = effectiveUa,
                    origin = finalOrigin,
                    cookie = effectiveCookie,
                    usedLecteur = lecteur,
                    detectedQualities = qLabels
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

    suspend fun detectAvailableQualities(
        episode: GroupedEpisode,
        maxRobots: Int = 12,
        languageFilter: LangueCode? = null
    ): DetectedEpisodeQualities = withContext(Dispatchers.IO) {
        val strictLang: LangueCode? = languageFilter?.toDownloadLanguageOrNull() ?: languageFilter
        val langScoped = if (strictLang != null) {
            episode.lecteurs.filter { it.langue.matchesDownloadLanguage(strictLang) }
        } else {
            episode.lecteurs
        }
        val candidates = langScoped
            .filter { it.statut == StatutLecteur.ACTIF && it.urlIframe.isNotBlank() }
            .ifEmpty { langScoped.filter { it.urlIframe.isNotBlank() } }
            .take(maxRobots)

        if (candidates.isEmpty()) {
            return@withContext DetectedEpisodeQualities(emptyList(), null)
        }

        val results = CopyOnWriteArrayList<StreamResult>()
        val fallbackLabels = CopyOnWriteArrayList<String>()

        withTimeoutOrNull(3_600L) {
            coroutineScope {
                candidates.map { cand ->
                    launch {
                        fallbackLabels.addAll(extractQualityLabelsFromText("${cand.qualite} ${cand.nomServeur}"))
                        val cleanUrl = normalizeUrl(cand.urlIframe)
                        if (isDirectMediaUrl(cleanUrl) && !cleanUrl.contains(".html", ignoreCase = true)) {
                            val qs = if (isAdaptivePlaylist(cleanUrl)) {
                                parseHlsMasterQualities(cleanUrl, cleanUrl)
                            } else {
                                extractQualityLabelsFromText("${cand.qualite} $cleanUrl")
                            }
                            results.add(
                                StreamResult(
                                    streamUrl = cleanUrl,
                                    referer = cleanUrl,
                                    userAgent = defaultMobileUserAgent,
                                    origin = "",
                                    usedLecteur = cand,
                                    detectedQualities = qs
                                )
                            )
                        } else {
                            val res = runCatching {
                                tryFastHttpSniff(cleanUrl, cand, DownloadQuality.AUTO)
                            }.getOrNull()
                            if (res != null) results.add(res)
                        }
                    }
                }.forEach { it.join() }
            }
        }

        val combined = sortQualityLabels(
            results.flatMap { it.detectedQualities } + fallbackLabels
        )
        DetectedEpisodeQualities(
            qualities = combined,
            bestStream = results.firstOrNull()
        )
    }

    suspend fun extractWithFallback(
        episode: GroupedEpisode,
        primaryLecteur: ResolvedLecteur,
        targetQuality: DownloadQuality = DownloadQuality.AUTO,
        timeoutPerServerMs: Long = 8_500L,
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
                    decoyKeywords.none { kw -> it.urlIframe.contains(kw, ignoreCase = true) } &&
                    (resolvedStrictLang == null || it.langue.matchesDownloadLanguage(resolvedStrictLang))
            }
            .filter { it.statut == StatutLecteur.ACTIF }

        val sameLanguage = activeOthers
            .filter {
                if (resolvedStrictLang != null) it.langue.matchesDownloadLanguage(resolvedStrictLang)
                else it.langue == primaryNormalized.langue
            }
            .sortedByDescending { c ->
                val prefBoost = if (preferredLecteurId.isNotBlank() && c.id == preferredLecteurId) 10 else 0
                val exactBoost = if (resolvedStrictLang != null && c.langue == resolvedStrictLang) 3 else 0
                val qh = parseQualityHeight(c.qualite)
                val qBoost = if (targetQuality != DownloadQuality.AUTO && qh != null && qh == targetQuality.maxHeight) 1 else 0
                prefBoost + exactBoost + qBoost
            }
        val otherLanguages = if (resolvedStrictLang == null) {
            activeOthers.filter { it.langue != primaryNormalized.langue }
        } else {
            emptyList()
        }

        val primaryAllowed = resolvedStrictLang == null || primaryNormalized.langue.matchesDownloadLanguage(resolvedStrictLang)

        val orderedCandidates = buildList {
            if (preferredLecteurId.isNotBlank()) {
                activeOthers.firstOrNull { it.id == preferredLecteurId }?.let { add(it) }
            }
            if (primaryAllowed &&
                primaryNormalized.urlIframe.isNotBlank() &&
                !excludeLecteurIds.contains(primaryNormalized.id) &&
                none { it.urlIframe == primaryNormalized.urlIframe }
            ) {
                add(primaryNormalized)
            }
            sameLanguage.forEach { cand ->
                if (none { it.id == cand.id || it.urlIframe == cand.urlIframe }) add(cand)
            }
            otherLanguages.forEach { cand ->
                if (none { it.id == cand.id || it.urlIframe == cand.urlIframe }) add(cand)
            }
        }.take(maxCandidates)

        if (orderedCandidates.isEmpty()) return null

        // 1. Vérification instantanée si un candidat est déjà un flux direct
        for ((idx, candidate) in orderedCandidates.withIndex()) {
            val cleanUrl = normalizeUrl(candidate.urlIframe)
            if (isDirectMediaUrl(cleanUrl) && !cleanUrl.contains(".html", ignoreCase = true)) {
                onAttempt?.invoke(idx + 1, orderedCandidates.size, candidate.nomServeur)
                val uri = runCatching { Uri.parse(cleanUrl) }.getOrNull()
                val origin = if (uri?.host != null) "${uri.scheme ?: "https"}://${uri.host}" else ""
                val (ua, ck) = getEffectiveHeadersForUrl(cleanUrl, cleanUrl)
                if (probeStreamReachable(cleanUrl, cleanUrl, ua, ck)) {
                    return StreamResult(
                        streamUrl = cleanUrl,
                        referer = cleanUrl,
                        userAgent = ua,
                        origin = origin,
                        cookie = ck,
                        usedLecteur = candidate
                    )
                }
            }
        }

        // 2. Pré-détection HTTP parallèle sur jusqu'à 12 robots simultanés (tolérance batch 5.5s)
        onAttempt?.invoke(1, orderedCandidates.size, orderedCandidates.first().nomServeur)
        val parallelFastSniff = withTimeoutOrNull(5_500L) {
            coroutineScope {
                val winner = CompletableDeferred<StreamResult?>()
                val remaining = AtomicInteger(orderedCandidates.size)
                val jobs = orderedCandidates.map { candidate ->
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
            return parallelFastSniff
        }

        // 3. Repli WebView sécurisé & résolveur Cloudflare (timeout appliqué UNIQUEMENT après acquisition du slot)
        for (batch in orderedCandidates.chunked(2)) {
            onAttempt?.invoke(1, orderedCandidates.size, batch.joinToString(" / ") { it.nomServeur })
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
                return batchWinner
            }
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
                val originHost = iframeUri?.host.orEmpty()
                val baseOrigin = if (originHost.isNotBlank()) "${iframeUri?.scheme ?: "https"}://$originHost" else ""

                val webView = runCatching {
                    WebView(context.applicationContext).apply {
                        alpha = 0f
                        isClickable = false
                        isFocusable = false
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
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
                val graceScheduled = AtomicBoolean(false)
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
                        val best = chooseBestCandidate(discovered.toList(), targetQuality)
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
                            usedLecteur = lecteur
                        )
                        destroySafe()
                        if (continuation.isActive) {
                            continuation.resume(result)
                        }
                    }
                }

                fun recordCandidate(
                    streamUrl: String,
                    qualityLabel: String? = null,
                    headers: Map<String, String> = emptyMap()
                ) {
                    val clean = normalizeUrl(streamUrl)
                    if (!isLikelyStreamUrl(clean)) return
                    if (resolved.get()) return

                    val qh = parseQualityHeight(qualityLabel) ?: parseQualityHeight(clean)
                    if (discovered.none { it.url == clean }) {
                        discovered.add(
                            DiscoveredCandidate(
                                url = clean,
                                qualityHeight = qh,
                                headers = headers,
                                pageUrl = currentPageUrl
                            )
                        )
                    }

                    when {
                        isMasterPlaylist(clean) -> finalizeBestCandidate()
                        isAdaptivePlaylist(clean) -> {
                            if (graceScheduled.compareAndSet(false, true)) {
                                HandlerCompat.postDelayed(mainHandler, { finalizeBestCandidate() }, handlerToken, 220L)
                            }
                        }
                        qh != null && targetQuality != DownloadQuality.AUTO && qh == targetQuality.maxHeight -> {
                            finalizeBestCandidate()
                        }
                        targetQuality == DownloadQuality.AUTO -> {
                            if (graceScheduled.compareAndSet(false, true)) {
                                HandlerCompat.postDelayed(mainHandler, { finalizeBestCandidate() }, handlerToken, 280L)
                            }
                        }
                        else -> {
                            if (graceScheduled.compareAndSet(false, true)) {
                                HandlerCompat.postDelayed(mainHandler, { finalizeBestCandidate() }, handlerToken, 480L)
                            }
                        }
                    }
                }

                val jsBridge = object {
                    @JavascriptInterface
                    fun onStreamFound(url: String?, quality: String?) {
                        if (!url.isNullOrBlank()) {
                            recordCandidate(url, quality)
                        }
                    }
                }
                webView.addJavascriptInterface(jsBridge, "CineFlowBridge")

                val hookAndProbeJs = """
                    (function() {
                      try {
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
                                  try { if (val) CineFlowBridge.onStreamFound(String(val), ''); } catch (e) {}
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

                        var selectors = [
                          '.vjs-big-play-button', '.jw-icon-display', '.plyr__control--overlaid',
                          '.play-button', '#play', 'button[aria-label*="play" i]', '[class*="play-btn" i]', 'video'
                        ];
                        for (var i = 0; i < selectors.length; i++) {
                          var els = document.querySelectorAll(selectors[i]);
                          for (var x = 0; x < els.length; x++) {
                            if (els[x] && typeof els[x].click === 'function') { els[x].click(); }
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
                          var src = vids[j].currentSrc || vids[j].src || vids[j].getAttribute('src');
                          if (src && src.indexOf('http') === 0 && src.indexOf('blob:') !== 0) {
                            CineFlowBridge.onStreamFound(src, '');
                          }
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
                        if (request?.isForMainFrame == true && url.isNotBlank()) {
                            currentPageUrl = url
                        }
                        return false
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        if (!url.isNullOrBlank()) currentPageUrl = url
                        runCatching { view?.evaluateJavascript(hookAndProbeJs, null) }
                        listOf(350L, 900L, 1_800L, 3_000L, 4_500L, 6_200L).forEach { delayMs ->
                            HandlerCompat.postDelayed(mainHandler, {
                                if (!resolved.get() && !destroyed.get() && continuation.isActive) {
                                    runCatching { view?.evaluateJavascript(hookAndProbeJs, null) }
                                }
                            }, handlerToken, delayMs)
                        }
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (!url.isNullOrBlank()) {
                            currentPageUrl = url
                            persistCloudflareCookiesIfAny(url)
                        }
                        if (resolved.get() || destroyed.get()) return
                        runCatching { view?.evaluateJavascript(hookAndProbeJs, null) }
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
