package com.cineflow.app.extractor

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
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
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.ResolvedLecteur
import com.cineflow.app.data.model.StatutLecteur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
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

/**
 * Extracteur WebView avec blocage des publicités/popups, auto-clic sur les lecteurs paresseux,
 * inspection DOM/Performance, extraction des cookies et bascule rapide.
 */
class WebViewStreamExtractor(private val context: Context) {

    private val adDomains = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "popads.net", "popcash.net", "adsterra.com", "exoclick.com",
        "propellerads.com", "juicyads.com", "adnxs.com", "trafficjunky.net",
        "mc.yandex.ru", "onclickalgo.com", "acscdn.com", "histats.com",
        "tsyndicate.com", "highperformanceformat.com", "realsrv.com"
    )

    private val decoyKeywords = listOf(
        "vast", "preroll", "doubleclick", "googlesyndication", "blank.mp4",
        "empty.mp4", "/ads/", "adserver", "adservice", "popads"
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
            lower.contains("googlevideo.com/videoplayback")
    }

    private fun isLikelyStreamUrl(rawUrl: String): Boolean {
        val lower = rawUrl.trim().lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        if (decoyKeywords.any { lower.contains(it) }) return false
        if (lower.endsWith(".js") || lower.endsWith(".css") || lower.endsWith(".png") ||
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".webp") ||
            lower.endsWith(".woff2") || lower.endsWith(".svg") || lower.endsWith(".vtt")
        ) {
            return false
        }
        return lower.contains(".m3u8") ||
            lower.contains(".mpd") ||
            lower.contains(".mp4") ||
            lower.contains(".m4v") ||
            lower.contains("master.txt") ||
            lower.contains("playlist.txt") ||
            lower.contains("/get_video") ||
            lower.contains("googlevideo.com/videoplayback")
    }

    private fun findActivity(ctx: Context): Activity? {
        var current: Context? = ctx
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }

    suspend fun extractWithFallback(
        episode: GroupedEpisode,
        primaryLecteur: ResolvedLecteur,
        timeoutPerServerMs: Long = 6_000L,
        maxCandidates: Int = 3
    ): StreamResult? {
        val primaryNormalized = primaryLecteur.copy(urlIframe = normalizeUrl(primaryLecteur.urlIframe))

        val activeOthers = episode.lecteurs
            .filter { it.id != primaryNormalized.id && it.urlIframe.isNotBlank() }
            .filter { it.statut == StatutLecteur.ACTIF }

        val sameLanguage = activeOthers.filter { it.langue == primaryNormalized.langue }
        val otherLanguages = activeOthers.filter { it.langue != primaryNormalized.langue }

        val orderedCandidates = buildList {
            if (primaryNormalized.urlIframe.isNotBlank()) add(primaryNormalized)
            addAll(sameLanguage)
            addAll(otherLanguages)
        }.take(maxCandidates)

        for (candidate in orderedCandidates) {
            val cleanUrl = normalizeUrl(candidate.urlIframe)
            if (isDirectMediaUrl(cleanUrl)) {
                val uri = runCatching { Uri.parse(cleanUrl) }.getOrNull()
                val origin = if (uri?.host != null) "${uri.scheme ?: "https"}://${uri.host}" else ""
                return StreamResult(
                    streamUrl = cleanUrl,
                    referer = cleanUrl,
                    userAgent = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36",
                    origin = origin,
                    cookie = "",
                    usedLecteur = candidate
                )
            }

            val captured = withTimeoutOrNull(timeoutPerServerMs) {
                extractSingleServer(candidate.copy(urlIframe = cleanUrl))
            }
            if (captured != null) {
                return captured
            }
        }
        return null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun extractSingleServer(lecteur: ResolvedLecteur): StreamResult? =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                val mainHandler = Handler(Looper.getMainLooper())
                val iframeUrl = normalizeUrl(lecteur.urlIframe)
                val iframeUri = runCatching { Uri.parse(iframeUrl) }.getOrNull()
                val originHost = iframeUri?.host.orEmpty()
                val baseOrigin = if (originHost.isNotBlank()) "${iframeUri?.scheme ?: "https"}://$originHost" else ""

                val activity = findActivity(context)
                val hostViewGroup = activity?.window?.decorView as? ViewGroup

                val webView = WebView(activity ?: context.applicationContext).apply {
                    alpha = 0f
                    isClickable = false
                    isFocusable = false
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        mediaPlaybackRequiresUserGesture = false
                        setSupportMultipleWindows(false)
                        javaScriptCanOpenWindowsAutomatically = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        userAgentString = userAgentString.replace("; wv)", ")").replace("Version/4.0 ", "")
                    }
                }

                runCatching {
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
                }

                if (hostViewGroup != null) {
                    runCatching {
                        hostViewGroup.addView(
                            webView,
                            ViewGroup.LayoutParams(1280, 720)
                        )
                        webView.translationX = -10000f
                    }
                } else {
                    webView.measure(
                        View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)
                    )
                    webView.layout(0, 0, 1280, 720)
                }

                val defaultUserAgent = webView.settings.userAgentString
                val resolved = AtomicBoolean(false)
                var currentPageUrl = iframeUrl

                fun destroySafe() {
                    mainHandler.removeCallbacksAndMessages(null)
                    mainHandler.post {
                        runCatching {
                            (webView.parent as? ViewGroup)?.removeView(webView)
                            webView.stopLoading()
                            webView.loadUrl("about:blank")
                            webView.destroy()
                        }
                    }
                }

                fun completeWithStream(
                    streamUrl: String,
                    headers: Map<String, String> = emptyMap()
                ) {
                    if (!isLikelyStreamUrl(streamUrl)) return
                    if (!resolved.compareAndSet(false, true)) return

                    val cookieStr = runCatching {
                        val c1 = CookieManager.getInstance().getCookie(streamUrl).orEmpty()
                        val c2 = CookieManager.getInstance().getCookie(currentPageUrl).orEmpty()
                        listOf(c1, c2).filter { it.isNotBlank() }.distinct().joinToString("; ")
                    }.getOrDefault("")

                    val result = StreamResult(
                        streamUrl = streamUrl.trim(),
                        referer = headers["Referer"] ?: currentPageUrl.ifBlank { iframeUrl },
                        userAgent = headers["User-Agent"] ?: defaultUserAgent,
                        origin = headers["Origin"] ?: baseOrigin,
                        cookie = cookieStr,
                        usedLecteur = lecteur
                    )
                    destroySafe()
                    if (continuation.isActive) {
                        continuation.resume(result)
                    }
                }

                val jsBridge = object {
                    @JavascriptInterface
                    fun onStreamFound(url: String?) {
                        if (!url.isNullOrBlank()) {
                            completeWithStream(url)
                        }
                    }
                }
                webView.addJavascriptInterface(jsBridge, "CineFlowBridge")

                val probeJs = """
                    (function() {
                      try {
                        var selectors = [
                          '.vjs-big-play-button', '.jw-icon-display', '.plyr__control--overlaid',
                          '.play-button', '#play', 'button[aria-label*="play" i]', 'video'
                        ];
                        for (var i = 0; i < selectors.length; i++) {
                          var el = document.querySelector(selectors[i]);
                          if (el && typeof el.click === 'function') { el.click(); }
                        }
                        var vids = document.querySelectorAll('video, source');
                        for (var j = 0; j < vids.length; j++) {
                          var src = vids[j].currentSrc || vids[j].src || vids[j].getAttribute('src');
                          if (src && src.indexOf('http') === 0 && src.indexOf('blob:') !== 0) {
                            CineFlowBridge.onStreamFound(src);
                            return;
                          }
                        }
                        if (window.performance && performance.getEntriesByType) {
                          var entries = performance.getEntriesByType('resource');
                          for (var k = entries.length - 1; k >= 0; k--) {
                            var name = entries[k].name || '';
                            if (/\.(m3u8|mpd|mp4)(\?|$)/i.test(name) || name.indexOf('/get_video') !== -1) {
                              CineFlowBridge.onStreamFound(name);
                              return;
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

                        if (scheme != "http" && scheme != "https") {
                            return true
                        }
                        if (adDomains.any { host.contains(it, ignoreCase = true) }) {
                            return true
                        }
                        if (request?.isForMainFrame == true && url.isNotBlank()) {
                            currentPageUrl = url
                        }
                        return false
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (!url.isNullOrBlank()) currentPageUrl = url
                        if (resolved.get()) return
                        view?.evaluateJavascript(probeJs, null)
                        listOf(700L, 1800L, 3200L).forEach { delayMs ->
                            mainHandler.postDelayed({
                                if (!resolved.get() && continuation.isActive) {
                                    view?.evaluateJavascript(probeJs, null)
                                }
                            }, delayMs)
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
                            completeWithStream(url, request.requestHeaders ?: emptyMap())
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
