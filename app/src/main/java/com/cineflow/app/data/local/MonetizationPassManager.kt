package com.cineflow.app.data.local

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.cineflow.app.data.repository.MonetizationConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class PassGatedFeature {
    SEASON_BATCH,
    SUPER_SPEED,
    SINGLE_DOWNLOAD
}

sealed class PassUnlockOutcome {
    data class Unlocked(val expiresAtMs: Long, val durationHours: Int) : PassUnlockOutcome()
    data class Rejected(val message: String) : PassUnlockOutcome()
}

object MonetizationPassManager {
    private const val PREFS_NAME = "animstream_pass_prefs"
    private const val KEY_PASS_EXPIRES_AT = "pass_expires_at_ms"
    private const val KEY_PENDING_STARTED_AT = "pending_pass_started_at_ms"
    private const val KEY_ACTION_DATE = "daily_action_date"
    private const val KEY_ACTION_COUNT = "daily_action_count"
    private const val KEY_LAST_DIRECT_LINK_AT = "last_direct_link_at_ms"

    private const val CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val MIN_WAIT_MS = 4_000L
    private const val MAX_PENDING_AGE_MS = 30 * 60_000L
    private const val DIRECT_LINK_COOLDOWN_MS = 4 * 60 * 60_000L

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun formatUtcDate(timeMs: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return fmt.format(Date(timeMs))
    }

    /**
     * Génère exactement le même code journalier AS-XXXXXX que docs/index.html.
     */
    fun computeDailyPassCode(timeMs: Long = System.currentTimeMillis()): String {
        val utcDate = formatUtcDate(timeMs)
        val input = "animstream-pass-v2:$utcDate"
        var h = 0x811c9dc5.toInt()
        for (ch in input) {
            h = h xor ch.code
            h *= 0x01000193
        }
        val acc = h.toLong() and 0xFFFFFFFFL
        val sb = StringBuilder("AS-")
        for (i in 0 until 6) {
            val idx = ((acc ushr (i * 5)) and 0x1FL).toInt()
            sb.append(CODE_ALPHABET[idx])
        }
        return sb.toString()
    }

    fun isValidDailyCode(rawCode: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val normalized = rawCode.trim().uppercase(Locale.US)
        if (normalized.isBlank()) return false
        val todayCode = computeDailyPassCode(nowMs)
        val yesterdayCode = computeDailyPassCode(nowMs - 24 * 60 * 60_000L)
        return normalized == todayCode || normalized == yesterdayCode
    }

    fun getPassExpiresAt(context: Context): Long =
        prefs(context).getLong(KEY_PASS_EXPIRES_AT, 0L)

    fun hasActivePass(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean =
        getPassExpiresAt(context) > nowMs

    fun formatRemainingLabel(context: Context, nowMs: Long = System.currentTimeMillis()): String {
        val rem = (getPassExpiresAt(context) - nowMs).coerceAtLeast(0L)
        if (rem <= 0L) return ""
        val totalMinutes = (rem / 60_000L).toInt()
        val hours = totalMinutes / 60
        val mins = totalMinutes % 60
        return if (hours > 0) "${hours}h ${mins.toString().padStart(2, '0')}m" else "${mins} min"
    }

    fun beginPassAttempt(context: Context, shortlinkUrl: String): Boolean {
        val clean = shortlinkUrl.trim()
        if (!clean.startsWith("https://")) return false
        prefs(context).edit()
            .putLong(KEY_PENDING_STARTED_AT, System.currentTimeMillis())
            .apply()
        val opened = runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(clean)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        return opened
    }

    fun hasPendingAttempt(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        val started = prefs(context).getLong(KEY_PENDING_STARTED_AT, 0L)
        return started > 0L && (nowMs - started) in 0L..MAX_PENDING_AGE_MS
    }

    fun unlockWithCode(
        context: Context,
        rawCode: String,
        durationHours: Int,
        fromDeepLink: Boolean = false
    ): PassUnlockOutcome {
        val nowMs = System.currentTimeMillis()
        if (!isValidDailyCode(rawCode, nowMs)) {
            return PassUnlockOutcome.Rejected("Code invalide ou expiré. Ouvrez le lien Pass pour obtenir le code du jour.")
        }

        val p = prefs(context)
        val startedAt = p.getLong(KEY_PENDING_STARTED_AT, 0L)
        if (!fromDeepLink) {
            if (startedAt <= 0L || nowMs - startedAt > MAX_PENDING_AGE_MS) {
                return PassUnlockOutcome.Rejected("Appuyez d'abord sur « Obtenir mon Pass » avant d'entrer le code.")
            }
            if (nowMs - startedAt < MIN_WAIT_MS) {
                return PassUnlockOutcome.Rejected("Finalisez d'abord la validation sur la page avant de coller le code.")
            }
        } else if (startedAt > 0L && (nowMs - startedAt) < MIN_WAIT_MS) {
            return PassUnlockOutcome.Rejected("Validation trop rapide, veuillez patienter 3 secondes sur la page de confirmation.")
        }

        val safeHours = durationHours.coerceIn(1, 72)
        val expiresAt = nowMs + safeHours * 60 * 60_000L
        p.edit()
            .putLong(KEY_PASS_EXPIRES_AT, expiresAt)
            .remove(KEY_PENDING_STARTED_AT)
            .apply()
        return PassUnlockOutcome.Unlocked(expiresAtMs = expiresAt, durationHours = safeHours)
    }

    fun extractCodeFromDeepLink(uri: Uri?): String? {
        if (uri == null) return null
        if (!uri.scheme.equals("animstream", ignoreCase = true)) return null
        if (!uri.host.equals("pass", ignoreCase = true)) return null
        return uri.getQueryParameter("code")?.trim()?.takeIf { it.isNotBlank() }
    }

    fun shouldRequirePass(
        context: Context,
        config: MonetizationConfig,
        feature: PassGatedFeature
    ): Boolean {
        if (!config.isPassGateConfigured) return false
        if (hasActivePass(context)) return false
        return when (feature) {
            PassGatedFeature.SEASON_BATCH -> config.requirePassForSeasonBatch
            PassGatedFeature.SUPER_SPEED -> config.requirePassForSuperSpeed
            PassGatedFeature.SINGLE_DOWNLOAD -> {
                if (config.freeActionsBeforePass <= 0) false
                else getTodayFreeActionCount(context) >= config.freeActionsBeforePass
            }
        }
    }

    fun recordSingleDownloadAction(context: Context) {
        val today = formatUtcDate(System.currentTimeMillis())
        val p = prefs(context)
        val storedDay = p.getString(KEY_ACTION_DATE, "")
        val current = if (storedDay == today) p.getInt(KEY_ACTION_COUNT, 0) else 0
        p.edit()
            .putString(KEY_ACTION_DATE, today)
            .putInt(KEY_ACTION_COUNT, current + 1)
            .apply()
    }

    fun getTodayFreeActionCount(context: Context): Int {
        val today = formatUtcDate(System.currentTimeMillis())
        val p = prefs(context)
        return if (p.getString(KEY_ACTION_DATE, "") == today) p.getInt(KEY_ACTION_COUNT, 0) else 0
    }

    fun maybeTriggerDirectLink(context: Context, config: MonetizationConfig) {
        val url = config.directLinkUrl.trim()
        if (!url.startsWith("https://")) return
        if (hasActivePass(context)) return
        val nowMs = System.currentTimeMillis()
        val p = prefs(context)
        val last = p.getLong(KEY_LAST_DIRECT_LINK_AT, 0L)
        if (nowMs - last < DIRECT_LINK_COOLDOWN_MS) return
        val launched = runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        if (launched) {
            p.edit().putLong(KEY_LAST_DIRECT_LINK_AT, nowMs).apply()
        }
    }
}
