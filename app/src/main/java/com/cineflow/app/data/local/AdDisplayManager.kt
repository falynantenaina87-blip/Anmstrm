package com.cineflow.app.data.local

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.cineflow.app.data.repository.MonetizationConfig

object AdDisplayManager {
    private const val PREFS_NAME = "animstream_monetization_prefs"
    private const val KEY_LAST_DIRECT_LINK_AT = "last_direct_link_at_ms"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Ouvre un Direct Link optionnel (PopAds / AdMaven / Monetag) de façon non bloquante
     * au maximum une fois toutes les [MonetizationConfig.directLinkCooldownHours] heures,
     * sans jamais retarder ni empêcher le téléchargement.
     */
    fun maybeTriggerGentleDirectLink(context: Context, config: MonetizationConfig) {
        if (!config.enabled) return
        if (config.directLinkCooldownHours <= 0) return
        val url = config.directLinkUrl.trim()
        if (!url.startsWith("https://")) return

        val cooldownMs = config.directLinkCooldownHours * 60 * 60_000L
        val nowMs = System.currentTimeMillis()
        val p = prefs(context)
        val last = p.getLong(KEY_LAST_DIRECT_LINK_AT, 0L)
        if (nowMs - last < cooldownMs) return

        val opened = runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)

        if (opened) {
            p.edit().putLong(KEY_LAST_DIRECT_LINK_AT, nowMs).apply()
        }
    }
}
