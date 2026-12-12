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
    val bannerUrl: String = "",
    val sponsorEnabled: Boolean = false,
    val sponsorTitle: String = "",
    val sponsorSubtitle: String = "",
    val sponsorImageUrl: String = "",
    val sponsorCtaLabel: String = "Découvrir",
    val sponsorCtaUrl: String = "",
    val donateEnabled: Boolean = false,
    val binancePayId: String = "",
    val usdtAddress: String = "",
    val usdtNetwork: String = "TRC20 / BEP20",
    val directLinkUrl: String = "",
    val directLinkCooldownHours: Int = 0,
    val updatedAt: Long = 0L
) {
    val hasSponsorCard: Boolean
        get() = sponsorEnabled && sponsorTitle.isNotBlank() && sponsorCtaUrl.startsWith("https://")

    val hasDonateInfo: Boolean
        get() = donateEnabled && (binancePayId.isNotBlank() || usdtAddress.isNotBlank())

    val hasActiveAny: Boolean
        get() = enabled && (
            bannerUrl.startsWith("https://") ||
                hasSponsorCard ||
                hasDonateInfo ||
                (directLinkUrl.startsWith("https://") && directLinkCooldownHours > 0)
            )
}

private suspend fun <T> Task<T>.awaitMonetizationResult(): T = suspendCancellableCoroutine { cont ->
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

    private fun cleanHttps(raw: String): String {
        val cleaned = raw.replace("\r", "").replace("\n", "").trim().take(500)
        return if (cleaned.startsWith("https://")) cleaned else ""
    }

    private fun cleanText(raw: String, maxLen: Int): String =
        raw.replace("\r", "").replace("\n", " ").trim().take(maxLen)

    suspend fun fetchConfig(context: Context): MonetizationConfig = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext MonetizationConfig()
        runCatching {
            val doc = db.collection(COLLECTION_APP_CONFIG)
                .document(DOC_MONETIZATION)
                .get()
                .awaitMonetizationResult()
            if (!doc.exists()) {
                MonetizationConfig()
            } else {
                MonetizationConfig(
                    enabled = doc.getBoolean("enabled") ?: false,
                    bannerUrl = cleanHttps(doc.getString("bannerUrl").orEmpty()),
                    sponsorEnabled = doc.getBoolean("sponsorEnabled") ?: false,
                    sponsorTitle = cleanText(doc.getString("sponsorTitle").orEmpty(), 100),
                    sponsorSubtitle = cleanText(doc.getString("sponsorSubtitle").orEmpty(), 240),
                    sponsorImageUrl = cleanHttps(doc.getString("sponsorImageUrl").orEmpty()),
                    sponsorCtaLabel = cleanText(doc.getString("sponsorCtaLabel").orEmpty(), 40)
                        .ifBlank { "Découvrir" },
                    sponsorCtaUrl = cleanHttps(doc.getString("sponsorCtaUrl").orEmpty()),
                    donateEnabled = doc.getBoolean("donateEnabled") ?: false,
                    binancePayId = cleanText(doc.getString("binancePayId").orEmpty(), 80),
                    usdtAddress = cleanText(doc.getString("usdtAddress").orEmpty(), 140),
                    usdtNetwork = cleanText(doc.getString("usdtNetwork").orEmpty(), 40)
                        .ifBlank { "TRC20 / BEP20" },
                    directLinkUrl = cleanHttps(doc.getString("directLinkUrl").orEmpty()),
                    directLinkCooldownHours = (doc.getLong("directLinkCooldownHours")?.toInt() ?: 0).coerceIn(0, 72),
                    updatedAt = doc.getTimestamp("updatedAt")?.toDate()?.time ?: 0L
                )
            }
        }.getOrElse { MonetizationConfig() }
    }

    suspend fun saveConfigAsAdmin(
        context: Context,
        config: MonetizationConfig
    ): MonetizationConfig = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase n'est pas configuré.")

        val rawBannerUrl = config.bannerUrl.replace("\r", "").replace("\n", "").trim().take(500)
        if (rawBannerUrl.isNotBlank() && !rawBannerUrl.startsWith("https://")) {
            throw IllegalArgumentException("L'URL de bannière doit commencer par https://")
        }

        val rawSponsorImg = config.sponsorImageUrl.replace("\r", "").replace("\n", "").trim().take(500)
        if (rawSponsorImg.isNotBlank() && !rawSponsorImg.startsWith("https://")) {
            throw IllegalArgumentException("L'image sponsor doit commencer par https://")
        }

        val rawSponsorCtaUrl = config.sponsorCtaUrl.replace("\r", "").replace("\n", "").trim().take(500)
        if (rawSponsorCtaUrl.isNotBlank() && !rawSponsorCtaUrl.startsWith("https://")) {
            throw IllegalArgumentException("Le lien sponsor doit commencer par https://")
        }

        val rawDirectUrl = config.directLinkUrl.replace("\r", "").replace("\n", "").trim().take(500)
        if (rawDirectUrl.isNotBlank() && !rawDirectUrl.startsWith("https://")) {
            throw IllegalArgumentException("Le Direct Link doit commencer par https://")
        }

        val safeTitle = cleanText(config.sponsorTitle, 100)
        val safeSub = cleanText(config.sponsorSubtitle, 240)
        val safeCtaLabel = cleanText(config.sponsorCtaLabel, 40).ifBlank { "Découvrir" }
        val safeBinance = cleanText(config.binancePayId, 80)
        val safeUsdt = cleanText(config.usdtAddress, 140)
        val safeNet = cleanText(config.usdtNetwork, 40).ifBlank { "TRC20 / BEP20" }
        val safeCooldown = config.directLinkCooldownHours.coerceIn(0, 72)

        if (config.sponsorEnabled && (safeTitle.isBlank() || rawSponsorCtaUrl.isBlank())) {
            throw IllegalArgumentException("Renseignez un titre et un lien HTTPS pour activer la carte Sponsor.")
        }

        val payload = hashMapOf<String, Any>(
            "enabled" to config.enabled,
            "bannerUrl" to rawBannerUrl,
            "sponsorEnabled" to config.sponsorEnabled,
            "sponsorTitle" to safeTitle,
            "sponsorSubtitle" to safeSub,
            "sponsorImageUrl" to rawSponsorImg,
            "sponsorCtaLabel" to safeCtaLabel,
            "sponsorCtaUrl" to rawSponsorCtaUrl,
            "donateEnabled" to config.donateEnabled,
            "binancePayId" to safeBinance,
            "usdtAddress" to safeUsdt,
            "usdtNetwork" to safeNet,
            "directLinkUrl" to rawDirectUrl,
            "directLinkCooldownHours" to safeCooldown,
            "updatedAt" to FieldValue.serverTimestamp()
        )

        db.collection(COLLECTION_APP_CONFIG)
            .document(DOC_MONETIZATION)
            .set(payload)
            .awaitMonetizationResult()

        config.copy(
            bannerUrl = rawBannerUrl,
            sponsorTitle = safeTitle,
            sponsorSubtitle = safeSub,
            sponsorImageUrl = rawSponsorImg,
            sponsorCtaLabel = safeCtaLabel,
            sponsorCtaUrl = rawSponsorCtaUrl,
            binancePayId = safeBinance,
            usdtAddress = safeUsdt,
            usdtNetwork = safeNet,
            directLinkUrl = rawDirectUrl,
            directLinkCooldownHours = safeCooldown,
            updatedAt = System.currentTimeMillis()
        )
    }
}
