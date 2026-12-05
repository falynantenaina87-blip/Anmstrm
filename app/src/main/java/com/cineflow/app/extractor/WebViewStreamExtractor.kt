package com.cineflow.app.extractor

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.os.HandlerCompat
import com.cineflow.app.data.model.DownloadQuality
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.ResolvedLecteur
import com.cineflow.app.data.model.StatutLecteur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class StreamResult(
    val streamUrl: String,
    val referer: String,
    val userAgent: String,
    val origin: String,
    val cookie: String = "",
    val usedLecteur: ResolvedLecteur
)

private data class DiscoveredCandidate(
    val url: String,
    val qualityHeight: Int? = null,
    val headers: Map<String, String> = emptyMap(),
    val pageUrl: String = ""
)

/**
 * Extracteur WebView résilient avec détection multi-format (HLS .m3u8, DASH .mpd, MP4, WebM, MKV, etc.),
 * interception JS (fetch/XHR/video/jwplayer/iframes imbriqués) et sélection intelligente selon la qualité voulue.
 */
class WebViewStreamExtractor(private val context: Context) {

    private val adDomains = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "popads.net", "popcash.net", "adsterra.com", "exoclick.com",
        "propellerads.com", "juicyads.com", "adnxs.com", "trafficjunky.net",
        "mc.yandex.ru", "onclickalgo.com", "acscdn.com", "histats.com",
        "tsyndicate.com", "highperformanceformat.com", "realsrv.com",
        "clickadu.com", "hilltopads.net", "admaven.com", "monetag.com",
        "googletagmanager.com", "google-analytics.com", "facebook.net"
    )

    private val decoyKeywords = listOf(
        "vast", "preroll", "doubleclick", "googlesyndication", "blank.mp4",
        "empty.mp4", "/ads/", "adserver", "adservice", "popads", "favicon",
        "trailer", "teaser", "sample.mp4"
    )

    private val blockedAssetExtensions = listOf(
        ".png", ".jpg", ".jpeg", ".webp", ".gif", ".svg",
        ".woff", ".woff2", ".ttf", ".otf", ".ico", ".css"
    )

    private val defaultMobileUserAgent =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val htmlStreamRegex = Regex(
        """(https?:\\?/\\?/[^"'\s<>\\]+\.(?:m3u8|mpd|mp4|webm|m4v)(?:[^"'\s<>\\]*)?)""",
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
            lower.contains("mime=video")
    }

    private fun isLikelyStreamUrl(rawUrl: String): Boolean {
        val lower = rawUrl.trim().lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        if (lower.startsWith("blob:") || lower.startsWith("data:")) return false
        if (decoyKeywords.any { lower.contains(it) }) return false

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

    private suspend fun probeStreamReachable(
        streamUrl: String,
        referer: String,
        userAgent: String,
        origin: String
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_000
                readTimeout = 4_000
                instanceFollowRedirects = true
                setRequestProperty("Range", "bytes=0-1")
                setRequestProperty("User-Agent", userAgent)
                if (referer.isNotBlank()) setRequestProperty("Referer", referer)
                if (origin.isNotBlank()) setRequestProperty("Origin", origin)
            }
            val code = conn.responseCode
            val ct = conn.contentType?.lowercase().orEmpty()
            conn.disconnect()
            code in 200..299 && !ct.contains("text/html")
        }.getOrDefault(false)
    }

    /**
     * Pré-détection HTTP ultra-rapide (< 400 ms) sans démarrer de WebView :
     * détecte les redirections directes vers un flux vidéo/playlist ou les sources visibles dans le HTML.
     */
    private suspend fun tryFastHttpSniff(
        iframeUrl: String,
        lecteur: ResolvedLecteur,
        targetQuality: DownloadQuality
    ): StreamResult? = withContext(Dispatchers.IO) {
        val uri = runCatching { Uri.parse(iframeUrl) }.getOrNull() ?: return@withContext null
        val baseOrigin = if (uri.host != null) "${uri.scheme ?: "https"}://${uri.host}" else ""

        val response = runCatching {
            val conn = (URL(iframeUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_000
                readTimeout = 4_500
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", defaultMobileUserAgent)
                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                if (baseOrigin.isNotBlank()) setRequestProperty("Referer", baseOrigin)
            }
            val code = conn.responseCode
            val finalUrl = conn.url?.toString()?.trim().orEmpty().ifBlank { iframeUrl }
            val ct = conn.contentType?.lowercase().orEmpty()

            if (code !in 200..299) {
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
                    userAgent = defaultMobileUserAgent,
                    origin = finalOrigin,
                    cookie = "",
                    usedLecteur = lecteur
                )
            }

            if (!ct.contains("html") && !ct.contains("text/") && !ct.contains("json")) {
                conn.disconnect()
                return@runCatching null
            }

            val limitedText = conn.inputStream?.bufferedReader()?.use { reader ->
                val buf = CharArray(262_144)
                val read = reader.read(buf)
                if (read > 0) String(buf, 0, read) else ""
            }.orEmpty()
            conn.disconnect()

            val discovered = htmlStreamRegex.findAll(limitedText)
                .map { it.groupValues[1].replace("\\/", "/") }
                .map { normalizeUrl(it) }
                .filter { isLikelyStreamUrl(it) }
                .distinct()
                .take(8)
                .map { url ->
                    DiscoveredCandidate(
                        url = url,
                        qualityHeight = parseQualityHeight(url),
                        pageUrl = finalUrl
                    )
                }
                .toList()

            val best = chooseBestCandidate(discovered, targetQuality) ?: return@runCatching null
            val finalUri = runCatching { Uri.parse(finalUrl) }.getOrNull()
            val finalOrigin = if (finalUri?.host != null) "${finalUri.scheme ?: "https"}://${finalUri.host}" else baseOrigin
            StreamResult(
                streamUrl = best.url,
                referer = finalUrl,
                userAgent = defaultMobileUserAgent,
                origin = finalOrigin,
                cookie = "",
                usedLecteur = lecteur
            )
        }.getOrNull() ?: return@withContext null

        if (probeStreamReachable(response.streamUrl, response.referer, response.userAgent, response.origin)) {
            response
        } else {
            null
        }
    }

    suspend fun extractWithFallback(
        episode: GroupedEpisode,
        primaryLecteur: ResolvedLecteur,
        targetQuality: DownloadQuality = DownloadQuality.AUTO,
        timeoutPerServerMs: Long = 8_000L,
        maxCandidates: Int = 4,
        excludeLecteurIds: Set<String> = emptySet(),
        onAttempt: ((index: Int, total: Int, serverName: String) -> Unit)? = null
    ): StreamResult? {
        val primaryNormalized = primaryLecteur.copy(urlIframe = normalizeUrl(primaryLecteur.urlIframe))

        val activeOthers = episode.lecteurs
            .filter {
                it.id != primaryNormalized.id &&
                    !excludeLecteurIds.contains(it.id) &&
                    it.urlIframe.isNotBlank()
            }
            .filter { it.statut == StatutLecteur.ACTIF }

        val sameLanguage = activeOthers.filter { it.langue == primaryNormalized.langue }
            .sortedByDescending { c ->
                val qh = parseQualityHeight(c.qualite)
                if (targetQuality != DownloadQuality.AUTO && qh != null && qh == targetQuality.maxHeight) 1 else 0
            }
        val otherLanguages = activeOthers.filter { it.langue != primaryNormalized.langue }

        val orderedCandidates = buildList {
            if (primaryNormalized.urlIframe.isNotBlank() && !excludeLecteurIds.contains(primaryNormalized.id)) {
                add(primaryNormalized)
            }
            addAll(sameLanguage)
            addAll(otherLanguages)
        }.take(maxCandidates)

        for ((idx, candidate) in orderedCandidates.withIndex()) {
            onAttempt?.invoke(idx + 1, orderedCandidates.size, candidate.nomServeur)
            val cleanUrl = normalizeUrl(candidate.urlIframe)
            if (isDirectMediaUrl(cleanUrl) && !cleanUrl.contains(".html", ignoreCase = true)) {
                val uri = runCatching { Uri.parse(cleanUrl) }.getOrNull()
                val origin = if (uri?.host != null) "${uri.scheme ?: "https"}://${uri.host}" else ""
                if (probeStreamReachable(cleanUrl, cleanUrl, defaultMobileUserAgent, origin)) {
                    return StreamResult(
                        streamUrl = cleanUrl,
                        referer = cleanUrl,
                        userAgent = defaultMobileUserAgent,
                        origin = origin,
                        cookie = "",
                        usedLecteur = candidate
                    )
                }
            }

            val fastSniff = tryFastHttpSniff(cleanUrl, candidate, targetQuality)
            if (fastSniff != null) {
                return fastSniff
            }

            val captured = withTimeoutOrNull(timeoutPerServerMs) {
                extractSingleServer(
                    lecteur = candidate.copy(urlIframe = cleanUrl),
                    targetQuality = targetQuality
                )
            }
            if (captured != null) {
                return captured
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

                val defaultUserAgent = webView.settings.userAgentString
                    ?: "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
                val resolved = AtomicBoolean(false)
                val graceScheduled = AtomicBoolean(false)
                val discovered = CopyOnWriteArrayList<DiscoveredCandidate>()
                val handlerToken = Any()
                var currentPageUrl = iframeUrl

                fun destroySafe() {
                    mainHandler.removeCallbacksAndMessages(handlerToken)
                    mainHandler.post {
                        runCatching {
                            (webView.parent as? ViewGroup)?.removeView(webView)
                            webView.stopLoading()
                            webView.webChromeClient = null
                            webView.webViewClient = WebViewClient()
                            webView.removeAllViews()
                            webView.destroy()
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

                    // Si on a déjà une playlist adaptative (HLS/DASH) ou mode Auto direct sans variante attendue,
                    // laisser une courte fenêtre (900ms) pour capter d'éventuelles résolutions MP4/m3u8 puis conclure.
                    if (isAdaptivePlaylist(clean) || targetQuality == DownloadQuality.AUTO) {
                        if (graceScheduled.compareAndSet(false, true)) {
                            HandlerCompat.postDelayed(mainHandler, { finalizeBestCandidate() }, handlerToken, 700L)
                        }
                    } else if (qh != null && qh == targetQuality.maxHeight) {
                        finalizeBestCandidate()
                    } else if (graceScheduled.compareAndSet(false, true)) {
                        HandlerCompat.postDelayed(mainHandler, { finalizeBestCandidate() }, handlerToken, 1_300L)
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
                }

                webView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val url = request?.url?.toString().orEmpty()
                        val scheme = request?.url?.scheme?.lowercase().orEmpty()
                        val host = request?.url?.host.orEmpty()

                        if (scheme != "http" && scheme != "https") return true
                        if (adDomains.any { host.contains(it, ignoreCase = true) }) return true
                        if (request?.isForMainFrame == true && url.isNotBlank()) {
                            currentPageUrl = url
                        }
                        return false
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        if (!url.isNullOrBlank()) currentPageUrl = url
                        runCatching { view?.evaluateJavascript(hookAndProbeJs, null) }
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (!url.isNullOrBlank()) currentPageUrl = url
                        if (resolved.get()) return
                        runCatching { view?.evaluateJavascript(hookAndProbeJs, null) }
                        listOf(600L, 1_600L, 3_000L, 5_000L, 7_500L).forEach { delayMs ->
                            HandlerCompat.postDelayed(mainHandler, {
                                if (!resolved.get() && continuation.isActive) {
                                    runCatching { view?.evaluateJavascript(hookAndProbeJs, null) }
                                }
                            }, handlerToken, delayMs)
                        }
                    }

                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest
                    ): WebResourceResponse? {
                        val url = request.url.toString()
                        val host = request.url.host.orEmpty()

                        if (adDomains.any { host.contains(it, ignoreCase = true) }) {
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
