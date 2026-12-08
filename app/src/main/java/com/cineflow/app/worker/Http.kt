package com.cineflow.app.worker

import android.content.Context
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class VideoHttpHeaders(
    val referer: String = "",
    val userAgent: String = "",
    val origin: String = "",
    val cookie: String = ""
)

/**
 * Client OkHttp singleton optimisé pour les téléchargements vidéo parallèles (HTTP/2 + ConnectionPool)
 * avec injection automatique des en-têtes vidéo / CloudflareSessionStore et registre de Call par épisode.
 */
object Http {
    private const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val dispatcher = Dispatcher().apply {
        maxRequests = 64
        maxRequestsPerHost = 16
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(dispatcher)
        .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .addInterceptor { chain ->
            val original = chain.request()
            val builder = original.newBuilder()
            if (original.header("Accept-Encoding").isNullOrBlank()) {
                builder.header("Accept-Encoding", "identity")
            }
            if (original.header("User-Agent").isNullOrBlank()) {
                builder.header("User-Agent", DEFAULT_UA)
            }
            if (original.header("Accept-Language").isNullOrBlank()) {
                builder.header("Accept-Language", "fr-FR,fr;q=0.9,en-US;q=0.8,en;q=0.7")
            }
            chain.proceed(builder.build())
        }
        .build()

    private val activeCallsByEpisode = ConcurrentHashMap<String, MutableSet<Call>>()

    fun registerCall(episodeKey: String, call: Call) {
        if (episodeKey.isBlank()) return
        val set = activeCallsByEpisode.computeIfAbsent(episodeKey) {
            ConcurrentHashMap.newKeySet()
        }
        set.add(call)
    }

    fun unregisterCall(episodeKey: String, call: Call) {
        if (episodeKey.isBlank()) return
        activeCallsByEpisode[episodeKey]?.remove(call)
    }

    fun cancelEpisodeCalls(episodeKey: String) {
        if (episodeKey.isBlank()) return
        val calls = activeCallsByEpisode.remove(episodeKey) ?: return
        calls.forEach { call ->
            runCatching { call.cancel() }
        }
    }

    fun buildRequest(
        context: Context,
        url: String,
        headers: VideoHttpHeaders = VideoHttpHeaders(),
        rangeHeader: String? = null
    ): Request {
        val cfCookie = listOf(
            CloudflareSessionStore.getCookie(context, url),
            if (headers.referer.isNotBlank()) CloudflareSessionStore.getCookie(context, headers.referer) else ""
        ).filter { it.isNotBlank() }.distinct().joinToString("; ")
        val cfUa = CloudflareSessionStore.getUserAgent(context, url).ifBlank {
            if (headers.referer.isNotBlank()) CloudflareSessionStore.getUserAgent(context, headers.referer) else ""
        }
        val effectiveUa = headers.userAgent.ifBlank { cfUa }.ifBlank { DEFAULT_UA }
        val effectiveCookie = listOf(headers.cookie, cfCookie)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString("; ")

        return Request.Builder()
            .url(url)
            .header("Accept-Encoding", "identity")
            .header("User-Agent", effectiveUa)
            .header("Accept-Language", "fr-FR,fr;q=0.9,en-US;q=0.8,en;q=0.7")
            .apply {
                if (headers.referer.isNotBlank()) header("Referer", headers.referer)
                if (headers.origin.isNotBlank()) header("Origin", headers.origin)
                if (effectiveCookie.isNotBlank()) header("Cookie", effectiveCookie)
                if (!rangeHeader.isNullOrBlank()) header("Range", rangeHeader)
            }
            .build()
    }

    fun newTrackedCall(
        context: Context,
        episodeKey: String,
        url: String,
        headers: VideoHttpHeaders = VideoHttpHeaders(),
        rangeHeader: String? = null
    ): Call {
        val req = buildRequest(context, url, headers, rangeHeader)
        val call = client.newCall(req)
        registerCall(episodeKey, call)
        return call
    }
}
