package com.cineflow.app.data.repository

import android.content.Context
import com.cineflow.app.data.FirebaseCommunityClient
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.FieldValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class MonetizationConfig(
    val enabled: Boolean = false,
    val supportMessage: String = "",
    val binancePayId: String = "",
    val usdtAddress: String = "",
    val usdtNetwork: String = "TRC20 / BEP20",
    val donateLinkLabel: String = "Soutenir en ligne",
    val donateLinkUrl: String = "",
    val updatedAt: Long = 0L
) {
    val hasDonateInfo: Boolean
        get() = enabled
}

private suspend fun <T> Task<T>.awaitDonationResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { err ->
        if (cont.isActive) cont.resumeWithException(err)
    }
}

object MonetizationRepository {
    private const val COLLECTION_APP_CONFIG = "app_config"
    private const val DOC_MONETIZATION = "monetization"
    private const val CACHE_TTL_MS = 30L * 60L * 1000L

    @Volatile
    private var cachedConfig: MonetizationConfig? = null

    @Volatile
    private var cachedAtMs: Long = 0L

    private fun cleanHttps(raw: String): String {
        val cleaned = raw.replace("\r", "").replace("\n", "").trim().take(500)
        return if (cleaned.startsWith("https://")) cleaned else ""
    }

    private fun cleanText(raw: String, maxLen: Int): String =
        raw.replace("\r", "").replace("\n", " ").trim().take(maxLen)

    suspend fun fetchConfig(
        context: Context,
        forceRefresh: Boolean = false
    ): MonetizationConfig = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cached = cachedConfig
        if (!forceRefresh && cached != null && (now - cachedAtMs) in 0L until CACHE_TTL_MS) {
            return@withContext cached
        }
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: return@withContext cached ?: MonetizationConfig()
        runCatching {
            val docRef = db.collection(COLLECTION_APP_CONFIG).document(DOC_MONETIZATION)
            val doc = docRef.get().awaitDonationResult()
            val cfg = if (!doc.exists()) {
                MonetizationConfig()
            } else {
                val rawEnabled = doc.getBoolean("enabled") ?: doc.getBoolean("donateEnabled") ?: false
                MonetizationConfig(
                    enabled = rawEnabled,
                    supportMessage = cleanText(doc.getString("supportMessage").orEmpty(), 280),
                    binancePayId = cleanText(doc.getString("binancePayId").orEmpty(), 80),
                    usdtAddress = cleanText(doc.getString("usdtAddress").orEmpty(), 140),
                    usdtNetwork = cleanText(doc.getString("usdtNetwork").orEmpty(), 40)
                        .ifBlank { "TRC20 / BEP20" },
                    donateLinkLabel = cleanText(doc.getString("donateLinkLabel").orEmpty(), 40)
                        .ifBlank { "Soutenir en ligne" },
                    donateLinkUrl = cleanHttps(doc.getString("donateLinkUrl").orEmpty()),
                    updatedAt = doc.getTimestamp("updatedAt")?.toDate()?.time ?: 0L
                )
            }
            cachedConfig = cfg
            cachedAtMs = System.currentTimeMillis()
            cfg
        }.getOrElse { cached ?: MonetizationConfig() }
    }

    suspend fun saveConfigAsAdmin(
        context: Context,
        config: MonetizationConfig
    ): MonetizationConfig = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase n'est pas configuré.")

        val rawDonateUrl = config.donateLinkUrl.replace("\r", "").replace("\n", "").trim().take(500)
        if (rawDonateUrl.isNotBlank() && !rawDonateUrl.startsWith("https://")) {
            throw IllegalArgumentException("Le lien de don doit commencer par https://")
        }

        val safeMsg = cleanText(config.supportMessage, 280)
        val safeBinance = cleanText(config.binancePayId, 80)
        val safeUsdt = cleanText(config.usdtAddress, 140)
        val safeNet = cleanText(config.usdtNetwork, 40).ifBlank { "TRC20 / BEP20" }
        val safeLabel = cleanText(config.donateLinkLabel, 40).ifBlank { "Soutenir en ligne" }

        val payload = hashMapOf<String, Any>(
            "enabled" to config.enabled,
            "supportMessage" to safeMsg,
            "binancePayId" to safeBinance,
            "usdtAddress" to safeUsdt,
            "usdtNetwork" to safeNet,
            "donateLinkLabel" to safeLabel,
            "donateLinkUrl" to rawDonateUrl,
            "updatedAt" to FieldValue.serverTimestamp()
        )

        db.collection(COLLECTION_APP_CONFIG)
            .document(DOC_MONETIZATION)
            .set(payload)
            .awaitDonationResult()

        val saved = config.copy(
            supportMessage = safeMsg,
            binancePayId = safeBinance,
            usdtAddress = safeUsdt,
            usdtNetwork = safeNet,
            donateLinkLabel = safeLabel,
            donateLinkUrl = rawDonateUrl,
            updatedAt = System.currentTimeMillis()
        )
        cachedConfig = saved
        cachedAtMs = System.currentTimeMillis()
        saved
    }
}
