package com.cineflow.app.extractor

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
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
import kotlin.coroutines.resume

data class StreamResult(
    val streamUrl: String,
    val referer: String,
    val userAgent: String,
    val origin: String,
    val usedLecteur: ResolvedLecteur
)

/**
 * Extracteur WebView headless avec blocage des popups/publicités externes
 * et bascule automatique (failover) vers le lecteur actif suivant.
 */
class WebViewStreamExtractor(private val context: Context) {

    private val adDomains = setOf(
        "doubleclick.net", "googlesyndication.com", "popads.net",
        "popcash.net", "adsterra.com", "exoclick.com", "propellerads.com",
        "juicyads.com", "adnxs.com", "trafficjunky.net"
    )

    suspend fun extractWithFallback(
        episode: GroupedEpisode,
        primaryLecteur: ResolvedLecteur,
        timeoutPerServerMs: Long = 10_000L
    ): StreamResult? {
        val activeOthers = episode.lecteurs
            .filter { it.statut == StatutLecteur.ACTIF && it.id != primaryLecteur.id }

        val sameLanguage = activeOthers.filter { it.langue == primaryLecteur.langue }
        val otherLanguages = activeOthers.filter { it.langue != primaryLecteur.langue }

        val orderedCandidates = buildList {
            if (primaryLecteur.statut == StatutLecteur.ACTIF) add(primaryLecteur)
            addAll(sameLanguage)
            addAll(otherLanguages)
        }

        for (candidate in orderedCandidates) {
            val captured = withTimeoutOrNull(timeoutPerServerMs) {
                extractSingleServer(candidate)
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
                val iframeUri = Uri.parse(lecteur.urlIframe)
                val originHost = iframeUri.host.orEmpty()

                val webView = WebView(context.applicationContext).apply {
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        mediaPlaybackRequiresUserGesture = false
                        setSupportMultipleWindows(false)
                        javaScriptCanOpenWindowsAutomatically = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    }
                }

                val defaultUserAgent = webView.settings.userAgentString
                var resolved = false

                fun destroySafe() {
                    Handler(Looper.getMainLooper()).post {
                        runCatching {
                            webView.stopLoading()
                            webView.loadUrl("about:blank")
                            webView.destroy()
                        }
                    }
                }

                webView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val host = request?.url?.host.orEmpty()
                        if (adDomains.any { host.contains(it, ignoreCase = true) }) {
                            return true
                        }
                        if (request?.isForMainFrame == true && host.isNotEmpty() && !host.equals(originHost, ignoreCase = true)) {
                            return true
                        }
                        return false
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

                        val isMediaStream = url.contains(".m3u8", ignoreCase = true) ||
                            url.contains(".mpd", ignoreCase = true) ||
                            url.contains(".mp4", ignoreCase = true)

                        if (!resolved && isMediaStream) {
                            resolved = true
                            val headers = request.requestHeaders ?: emptyMap()
                            val baseOrigin = "${iframeUri.scheme ?: "https"}://$originHost"
                            val result = StreamResult(
                                streamUrl = url,
                                referer = headers["Referer"] ?: lecteur.urlIframe,
                                userAgent = headers["User-Agent"] ?: defaultUserAgent,
                                origin = headers["Origin"] ?: baseOrigin,
                                usedLecteur = lecteur
                            )
                            destroySafe()
                            if (continuation.isActive) {
                                continuation.resume(result)
                            }
                        }
                        return super.shouldInterceptRequest(view, request)
                    }
                }

                webView.loadUrl(lecteur.urlIframe)

                continuation.invokeOnCancellation {
                    destroySafe()
                }
            }
        }
}
