package com.cineflow.app.data.repository

import android.content.Context
import com.cineflow.app.data.FirebaseCommunityClient
import com.cineflow.app.ui.components.SocialVideoUrlHelper
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class RemoteControlConfig(
    val bannerEnabled: Boolean = false,
    val bannerText: String = "",
    val bannerLevel: String = "info", // "info" | "promo" | "alert"
    val bannerActionLabel: String = "",
    val bannerActionUrl: String = "",
    val maintenanceEnabled: Boolean = false,
    val maintenanceMessage: String = "Animstream est temporairement en maintenance. Nous revenons très vite !",
    val superSpeedEnabled: Boolean = true,
    val socialEnabled: Boolean = true,
    val commentsEnabled: Boolean = true,
    val transferEnabled: Boolean = true,
    val ratingPromptEnabled: Boolean = true,
    val disabledServers: List<String> = emptyList(),
    val serverPriorityOrder: List<String> = emptyList(),
    val pinnedWorkIds: List<String> = emptyList(),
    val hiddenWorkIds: List<String> = emptyList(),
    val blockedVisitorIds: List<String> = emptyList(),
    val supabaseUrlOverride: String = "",
    val supabaseAnonKeyOverride: String = "",
    val updatedAt: Long = 0L
) {
    fun isVisitorBlocked(visitorId: String): Boolean {
        val target = visitorId.trim()
        return target.isNotBlank() && blockedVisitorIds.any { it.trim() == target }
    }

    fun isWorkHidden(workId: String): Boolean {
        val needle = workId.trim().lowercase()
        return needle.isNotBlank() && hiddenWorkIds.any { it.trim().lowercase() == needle }
    }

    fun isWorkPinned(workId: String): Boolean {
        val needle = workId.trim().lowercase()
        return needle.isNotBlank() && pinnedWorkIds.any { it.trim().lowercase() == needle }
    }

    fun isServerDisabled(serverLabelOrUrl: String): Boolean {
        val haystack = serverLabelOrUrl.trim().lowercase()
        if (haystack.isBlank()) return false
        return disabledServers.any { token ->
            val clean = token.trim().lowercase()
            clean.isNotBlank() && haystack.contains(clean)
        }
    }

    fun getServerPriorityRank(serverLabelOrUrl: String): Int {
        val haystack = serverLabelOrUrl.trim().lowercase()
        if (haystack.isBlank() || serverPriorityOrder.isEmpty()) return Int.MAX_VALUE
        serverPriorityOrder.forEachIndexed { idx, token ->
            val clean = token.trim().lowercase()
            if (clean.isNotBlank() && haystack.contains(clean)) return idx
        }
        return Int.MAX_VALUE
    }
}

data class BroadcastNotificationConfig(
    val broadcastId: String = "broadcast_init",
    val enabled: Boolean = false,
    val title: String = "",
    val message: String = "",
    val level: String = "info", // "info" | "promo" | "alert"
    val targetPlatform: String = "all", // "all" | "android" | "web"
    val actionLabel: String = "",
    val actionUrl: String = "",
    val publishedAt: Long = 0L,
    val updatedAt: Long = 0L
)

data class AnalyticsServerRecord(
    val serverId: String,
    val serverName: String,
    val failCount: Int,
    val lastContext: String = "playback",
    val updatedAt: Long = 0L
)

private suspend fun <T> Task<T>.awaitRemoteResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { err ->
        if (cont.isActive) cont.resumeWithException(err)
    }
}

object RemoteControlRepository {
    private const val COLLECTION_APP_CONFIG = "app_config"
    private const val DOC_REMOTE_CONTROL = "remote_control"
    private const val DOC_BROADCAST = "broadcast"
    private const val COLLECTION_ANALYTICS_SERVERS = "analytics_servers"
    private const val PREFS_NAME = "animstream_remote_control_prefs"
    private const val KEY_DISMISSED_BROADCASTS = "dismissed_broadcast_ids"

    private val _remoteConfig = MutableStateFlow(RemoteControlConfig())
    val remoteConfig: StateFlow<RemoteControlConfig> = _remoteConfig.asStateFlow()

    private val _broadcastConfig = MutableStateFlow(BroadcastNotificationConfig())
    val broadcastConfig: StateFlow<BroadcastNotificationConfig> = _broadcastConfig.asStateFlow()

    private val reportedServerFailuresSession = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private fun cleanSingleLine(raw: String, maxLen: Int): String =
        raw.replace("\r", " ").replace("\n", " ").trim().take(maxLen)

    private fun cleanText(raw: String, maxLen: Int): String =
        raw.replace("\r", "").trim().take(maxLen)

    private fun cleanSafeHttpsUrl(raw: String, maxLen: Int = 500): String {
        val cleaned = raw.replace("\r", "").replace("\n", "").trim().take(maxLen)
        return if (cleaned.isNotBlank() && SocialVideoUrlHelper.isSafeExternalHttpsUrl(cleaned)) cleaned else ""
    }

    private fun normalizeLevel(raw: String?): String = when (raw) {
        "promo", "alert" -> raw
        else -> "info"
    }

    private fun normalizePlatform(raw: String?): String = when (raw) {
        "android", "web" -> raw
        else -> "all"
    }

    fun parseBoundedTokenList(
        raw: String,
        maxItems: Int,
        maxItemLen: Int,
        lowercase: Boolean = false
    ): List<String> {
        val seen = LinkedHashSet<String>()
        raw.split(Regex("[\\n,;]+")).forEach { part ->
            val token = (if (lowercase) part.trim().lowercase() else part.trim()).take(maxItemLen)
            if (token.isNotBlank()) {
                seen.add(token)
                if (seen.size >= maxItems) return seen.toList()
            }
        }
        return seen.toList()
    }

    private fun readStringList(
        raw: Any?,
        maxItems: Int,
        maxItemLen: Int,
        lowercase: Boolean = false
    ): List<String> {
        val items = (raw as? List<*>)?.mapNotNull { it as? String }.orEmpty()
        return parseBoundedTokenList(items.joinToString("\n"), maxItems, maxItemLen, lowercase)
    }

    suspend fun fetchRemoteConfig(context: Context): RemoteControlConfig = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext _remoteConfig.value
        runCatching {
            val doc = db.collection(COLLECTION_APP_CONFIG)
                .document(DOC_REMOTE_CONTROL)
                .get()
                .awaitRemoteResult()
            if (!doc.exists()) {
                RemoteControlConfig()
            } else {
                val defaults = RemoteControlConfig()
                val cfg = RemoteControlConfig(
                    bannerEnabled = doc.getBoolean("bannerEnabled") ?: false,
                    bannerText = cleanSingleLine(doc.getString("bannerText").orEmpty(), 240),
                    bannerLevel = normalizeLevel(doc.getString("bannerLevel")),
                    bannerActionLabel = cleanSingleLine(doc.getString("bannerActionLabel").orEmpty(), 40),
                    bannerActionUrl = cleanSafeHttpsUrl(doc.getString("bannerActionUrl").orEmpty(), 500),
                    maintenanceEnabled = doc.getBoolean("maintenanceEnabled") ?: false,
                    maintenanceMessage = cleanText(doc.getString("maintenanceMessage").orEmpty(), 500)
                        .ifBlank { defaults.maintenanceMessage },
                    superSpeedEnabled = doc.getBoolean("superSpeedEnabled") ?: true,
                    socialEnabled = doc.getBoolean("socialEnabled") ?: true,
                    commentsEnabled = doc.getBoolean("commentsEnabled") ?: true,
                    transferEnabled = doc.getBoolean("transferEnabled") ?: true,
                    ratingPromptEnabled = doc.getBoolean("ratingPromptEnabled") ?: true,
                    disabledServers = readStringList(doc.get("disabledServers"), 30, 60, true),
                    serverPriorityOrder = readStringList(doc.get("serverPriorityOrder"), 30, 60, true),
                    pinnedWorkIds = readStringList(doc.get("pinnedWorkIds"), 20, 160, false),
                    hiddenWorkIds = readStringList(doc.get("hiddenWorkIds"), 100, 160, false),
                    blockedVisitorIds = readStringList(doc.get("blockedVisitorIds"), 200, 128, false),
                    supabaseUrlOverride = cleanSafeHttpsUrl(doc.getString("supabaseUrlOverride").orEmpty(), 200),
                    supabaseAnonKeyOverride = cleanSingleLine(doc.getString("supabaseAnonKeyOverride").orEmpty(), 400),
                    updatedAt = doc.getTimestamp("updatedAt")?.toDate()?.time ?: 0L
                )
                _remoteConfig.value = cfg
                cfg
            }
        }.getOrElse { _remoteConfig.value }
    }

    fun observeRemoteConfig(context: Context): ListenerRegistration? {
        val db = FirebaseCommunityClient.getFirestore(context) ?: return null
        return runCatching {
            db.collection(COLLECTION_APP_CONFIG)
                .document(DOC_REMOTE_CONTROL)
                .addSnapshotListener { doc, err ->
                    if (err != null || doc == null) return@addSnapshotListener
                    if (!doc.exists()) {
                        _remoteConfig.value = RemoteControlConfig()
                        return@addSnapshotListener
                    }
                    val defaults = RemoteControlConfig()
                    _remoteConfig.value = RemoteControlConfig(
                        bannerEnabled = doc.getBoolean("bannerEnabled") ?: false,
                        bannerText = cleanSingleLine(doc.getString("bannerText").orEmpty(), 240),
                        bannerLevel = normalizeLevel(doc.getString("bannerLevel")),
                        bannerActionLabel = cleanSingleLine(doc.getString("bannerActionLabel").orEmpty(), 40),
                        bannerActionUrl = cleanSafeHttpsUrl(doc.getString("bannerActionUrl").orEmpty(), 500),
                        maintenanceEnabled = doc.getBoolean("maintenanceEnabled") ?: false,
                        maintenanceMessage = cleanText(doc.getString("maintenanceMessage").orEmpty(), 500)
                            .ifBlank { defaults.maintenanceMessage },
                        superSpeedEnabled = doc.getBoolean("superSpeedEnabled") ?: true,
                        socialEnabled = doc.getBoolean("socialEnabled") ?: true,
                        commentsEnabled = doc.getBoolean("commentsEnabled") ?: true,
                        transferEnabled = doc.getBoolean("transferEnabled") ?: true,
                        ratingPromptEnabled = doc.getBoolean("ratingPromptEnabled") ?: true,
                        disabledServers = readStringList(doc.get("disabledServers"), 30, 60, true),
                        serverPriorityOrder = readStringList(doc.get("serverPriorityOrder"), 30, 60, true),
                        pinnedWorkIds = readStringList(doc.get("pinnedWorkIds"), 20, 160, false),
                        hiddenWorkIds = readStringList(doc.get("hiddenWorkIds"), 100, 160, false),
                        blockedVisitorIds = readStringList(doc.get("blockedVisitorIds"), 200, 128, false),
                        supabaseUrlOverride = cleanSafeHttpsUrl(doc.getString("supabaseUrlOverride").orEmpty(), 200),
                        supabaseAnonKeyOverride = cleanSingleLine(doc.getString("supabaseAnonKeyOverride").orEmpty(), 400),
                        updatedAt = doc.getTimestamp("updatedAt")?.toDate()?.time ?: 0L
                    )
                }
        }.getOrNull()
    }

    suspend fun saveRemoteConfigAsAdmin(
        context: Context,
        config: RemoteControlConfig
    ): RemoteControlConfig = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase n'est pas configuré.")

        val rawBannerUrl = config.bannerActionUrl.replace("\r", "").replace("\n", "").trim().take(500)
        if (rawBannerUrl.isNotBlank() && !SocialVideoUrlHelper.isSafeExternalHttpsUrl(rawBannerUrl)) {
            throw IllegalArgumentException("Le lien de la bannière doit commencer par https://.")
        }
        val rawSupaUrl = config.supabaseUrlOverride.replace("\r", "").replace("\n", "").trim().take(200)
        if (rawSupaUrl.isNotBlank() && !SocialVideoUrlHelper.isSafeExternalHttpsUrl(rawSupaUrl)) {
            throw IllegalArgumentException("L'URL Supabase de secours doit commencer par https://.")
        }

        val normalized = RemoteControlConfig(
            bannerEnabled = config.bannerEnabled,
            bannerText = cleanSingleLine(config.bannerText, 240),
            bannerLevel = normalizeLevel(config.bannerLevel),
            bannerActionLabel = cleanSingleLine(config.bannerActionLabel, 40),
            bannerActionUrl = rawBannerUrl,
            maintenanceEnabled = config.maintenanceEnabled,
            maintenanceMessage = cleanText(config.maintenanceMessage, 500)
                .ifBlank { RemoteControlConfig().maintenanceMessage },
            superSpeedEnabled = config.superSpeedEnabled,
            socialEnabled = config.socialEnabled,
            commentsEnabled = config.commentsEnabled,
            transferEnabled = config.transferEnabled,
            ratingPromptEnabled = config.ratingPromptEnabled,
            disabledServers = parseBoundedTokenList(config.disabledServers.joinToString("\n"), 30, 60, true),
            serverPriorityOrder = parseBoundedTokenList(config.serverPriorityOrder.joinToString("\n"), 30, 60, true),
            pinnedWorkIds = parseBoundedTokenList(config.pinnedWorkIds.joinToString("\n"), 20, 160, false),
            hiddenWorkIds = parseBoundedTokenList(config.hiddenWorkIds.joinToString("\n"), 100, 160, false),
            blockedVisitorIds = parseBoundedTokenList(config.blockedVisitorIds.joinToString("\n"), 200, 128, false),
            supabaseUrlOverride = rawSupaUrl,
            supabaseAnonKeyOverride = cleanSingleLine(config.supabaseAnonKeyOverride, 400),
            updatedAt = System.currentTimeMillis()
        )

        val payload = hashMapOf<String, Any>(
            "bannerEnabled" to normalized.bannerEnabled,
            "bannerText" to normalized.bannerText,
            "bannerLevel" to normalized.bannerLevel,
            "bannerActionLabel" to normalized.bannerActionLabel,
            "bannerActionUrl" to normalized.bannerActionUrl,
            "maintenanceEnabled" to normalized.maintenanceEnabled,
            "maintenanceMessage" to normalized.maintenanceMessage,
            "superSpeedEnabled" to normalized.superSpeedEnabled,
            "socialEnabled" to normalized.socialEnabled,
            "commentsEnabled" to normalized.commentsEnabled,
            "transferEnabled" to normalized.transferEnabled,
            "ratingPromptEnabled" to normalized.ratingPromptEnabled,
            "disabledServers" to normalized.disabledServers,
            "serverPriorityOrder" to normalized.serverPriorityOrder,
            "pinnedWorkIds" to normalized.pinnedWorkIds,
            "hiddenWorkIds" to normalized.hiddenWorkIds,
            "blockedVisitorIds" to normalized.blockedVisitorIds,
            "supabaseUrlOverride" to normalized.supabaseUrlOverride,
            "supabaseAnonKeyOverride" to normalized.supabaseAnonKeyOverride,
            "updatedAt" to FieldValue.serverTimestamp()
        )

        db.collection(COLLECTION_APP_CONFIG)
            .document(DOC_REMOTE_CONTROL)
            .set(payload)
            .awaitRemoteResult()

        _remoteConfig.value = normalized
        normalized
    }

    @Volatile
    private var lastBroadcastFetchMs: Long = 0L

    private const val BROADCAST_TTL_MS = 30L * 60L * 1000L

    suspend fun fetchBroadcastConfig(
        context: Context,
        forceRefresh: Boolean = false
    ): BroadcastNotificationConfig = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!forceRefresh && lastBroadcastFetchMs > 0L && (now - lastBroadcastFetchMs) in 0L until BROADCAST_TTL_MS) {
            return@withContext _broadcastConfig.value
        }
        val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext _broadcastConfig.value
        runCatching {
            val doc = db.collection(COLLECTION_APP_CONFIG)
                .document(DOC_BROADCAST)
                .get()
                .awaitRemoteResult()
            val cfg = if (!doc.exists()) {
                BroadcastNotificationConfig()
            } else {
                BroadcastNotificationConfig(
                    broadcastId = cleanSingleLine(doc.getString("broadcastId").orEmpty(), 64).ifBlank { "broadcast_init" },
                    enabled = doc.getBoolean("enabled") ?: false,
                    title = cleanSingleLine(doc.getString("title").orEmpty(), 100),
                    message = cleanText(doc.getString("message").orEmpty(), 500),
                    level = normalizeLevel(doc.getString("level")),
                    targetPlatform = normalizePlatform(doc.getString("targetPlatform")),
                    actionLabel = cleanSingleLine(doc.getString("actionLabel").orEmpty(), 40),
                    actionUrl = cleanSafeHttpsUrl(doc.getString("actionUrl").orEmpty(), 500),
                    publishedAt = doc.getTimestamp("publishedAt")?.toDate()?.time ?: 0L,
                    updatedAt = doc.getTimestamp("updatedAt")?.toDate()?.time ?: 0L
                )
            }
            _broadcastConfig.value = cfg
            lastBroadcastFetchMs = System.currentTimeMillis()
            cfg
        }.getOrElse { _broadcastConfig.value }
    }

    suspend fun publishBroadcastAsAdmin(
        context: Context,
        config: BroadcastNotificationConfig,
        newBroadcastId: Boolean
    ): BroadcastNotificationConfig = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase n'est pas configuré.")

        val safeTitle = cleanSingleLine(config.title, 100)
        val safeMessage = cleanText(config.message, 500)
        if (config.enabled && safeTitle.isBlank() && safeMessage.isBlank()) {
            throw IllegalArgumentException("Ajoutez un titre ou un message avant de publier.")
        }
        val rawUrl = config.actionUrl.replace("\r", "").replace("\n", "").trim().take(500)
        if (rawUrl.isNotBlank() && !SocialVideoUrlHelper.isSafeExternalHttpsUrl(rawUrl)) {
            throw IllegalArgumentException("Le lien de la notification doit commencer par https://.")
        }
        val bId = if (newBroadcastId) {
            "bc_${System.currentTimeMillis()}"
        } else {
            config.broadcastId.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64).ifBlank { "bc_${System.currentTimeMillis()}" }
        }
        val now = System.currentTimeMillis()
        val normalized = BroadcastNotificationConfig(
            broadcastId = bId,
            enabled = config.enabled,
            title = safeTitle,
            message = safeMessage,
            level = normalizeLevel(config.level),
            targetPlatform = normalizePlatform(config.targetPlatform),
            actionLabel = cleanSingleLine(config.actionLabel, 40),
            actionUrl = rawUrl,
            publishedAt = now,
            updatedAt = now
        )

        val payload = hashMapOf<String, Any>(
            "broadcastId" to normalized.broadcastId,
            "enabled" to normalized.enabled,
            "title" to normalized.title,
            "message" to normalized.message,
            "level" to normalized.level,
            "targetPlatform" to normalized.targetPlatform,
            "actionLabel" to normalized.actionLabel,
            "actionUrl" to normalized.actionUrl,
            "publishedAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )

        db.collection(COLLECTION_APP_CONFIG)
            .document(DOC_BROADCAST)
            .set(payload)
            .awaitRemoteResult()

        _broadcastConfig.value = normalized
        lastBroadcastFetchMs = System.currentTimeMillis()
        normalized
    }

    fun getDismissedBroadcastIds(context: Context): Set<String> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getStringSet(KEY_DISMISSED_BROADCASTS, emptySet()).orEmpty()
    }

    fun dismissBroadcast(context: Context, broadcastId: String) {
        val clean = cleanSingleLine(broadcastId, 64)
        if (clean.isBlank()) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val next = prefs.getStringSet(KEY_DISMISSED_BROADCASTS, emptySet()).orEmpty().toMutableSet()
        next.add(clean)
        val trimmed = if (next.size > 30) next.toList().takeLast(30).toSet() else next
        prefs.edit().putStringSet(KEY_DISMISSED_BROADCASTS, trimmed).apply()
    }

    fun shouldShowBroadcast(context: Context, config: BroadcastNotificationConfig): Boolean {
        if (!config.enabled) return false
        if (config.title.isBlank() && config.message.isBlank()) return false
        if (config.targetPlatform != "all" && config.targetPlatform != "android") return false
        return config.broadcastId !in getDismissedBroadcastIds(context)
    }

    suspend fun recordServerFailure(
        context: Context,
        rawServerName: String,
        failureContext: String
    ) = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext
        val safeName = cleanSingleLine(rawServerName, 80).ifBlank { "inconnu" }
        val serverId = safeName.lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(64)
            .ifBlank { "inconnu" }
        val safeCtx = if (failureContext == "download") "download" else "playback"
        val dedupeKey = "$serverId::$safeCtx"
        if (!reportedServerFailuresSession.add(dedupeKey)) return@withContext

        val docRef = db.collection(COLLECTION_ANALYTICS_SERVERS).document(serverId)
        try {
            docRef.update(
                mapOf(
                    "serverName" to safeName,
                    "failCount" to FieldValue.increment(1L),
                    "lastContext" to safeCtx,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).awaitRemoteResult()
        } catch (_: Throwable) {
            runCatching {
                docRef.set(
                    hashMapOf<String, Any>(
                        "serverId" to serverId,
                        "serverName" to safeName,
                        "failCount" to 1L,
                        "lastContext" to safeCtx,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).awaitRemoteResult()
            }
        }
    }

    suspend fun fetchAnalyticsServersForAdmin(context: Context): List<AnalyticsServerRecord> =
        withContext(Dispatchers.IO) {
            val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext emptyList()
            runCatching {
                val snap = db.collection(COLLECTION_ANALYTICS_SERVERS)
                    .limit(50)
                    .get()
                    .awaitRemoteResult()
                snap.documents.map { doc ->
                    AnalyticsServerRecord(
                        serverId = doc.getString("serverId").orEmpty().ifBlank { doc.id },
                        serverName = doc.getString("serverName").orEmpty().ifBlank { doc.id },
                        failCount = (doc.getLong("failCount") ?: 0L).toInt().coerceAtLeast(0),
                        lastContext = doc.getString("lastContext").orEmpty().ifBlank { "playback" },
                        updatedAt = doc.getTimestamp("updatedAt")?.toDate()?.time ?: 0L
                    )
                }.sortedByDescending { it.failCount }
            }.getOrDefault(emptyList())
        }
}
