package com.cineflow.app.data.local

import android.content.Context
import com.cineflow.app.BuildConfig
import java.security.MessageDigest
import java.util.UUID

data class VisitorIdentity(
    val visitorId: String,
    val visitorLabel: String
)

/**
 * Identifiant visiteur local généré automatiquement et persisté localement,
 * totalement indépendant de Supabase et sans création de compte.
 */
object VisitorIdentityManager {
    private const val PREFS_NAME = "animstream_visitor_prefs"
    private const val KEY_VISITOR_ID = "visitor_id"
    private const val KEY_VISITOR_LABEL = "visitor_label"
    private const val KEY_SEEN_NOTIF_IDS = "seen_notification_ids"
    private const val KEY_LAST_SEEN_SOCIAL_MS = "last_seen_social_ms"
    private const val KEY_SEEN_SOCIAL_COMMENT_EXPIRY = "seen_social_comment_expiry_v1"

    private val validVisitorRegex = Regex("^[a-zA-Z0-9_-]{16,128}$")

    @Synchronized
    fun getOrCreateIdentity(context: Context): VisitorIdentity {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existingId = prefs.getString(KEY_VISITOR_ID, null)?.trim()
        val existingLabel = prefs.getString(KEY_VISITOR_LABEL, null)?.trim()

        if (!existingId.isNullOrBlank() &&
            validVisitorRegex.matches(existingId) &&
            !existingLabel.isNullOrBlank() &&
            existingLabel.length in 3..40
        ) {
            return VisitorIdentity(visitorId = existingId, visitorLabel = existingLabel)
        }

        val generatedId = "vis_${UUID.randomUUID().toString().replace("-", "")}"
        val shortTag = generatedId.takeLast(4).uppercase()
        val generatedLabel = "Visiteur #$shortTag"

        prefs.edit()
            .putString(KEY_VISITOR_ID, generatedId)
            .putString(KEY_VISITOR_LABEL, generatedLabel)
            .apply()

        return VisitorIdentity(visitorId = generatedId, visitorLabel = generatedLabel)
    }

    @Synchronized
    fun updateVisitorLabel(context: Context, rawLabel: String): VisitorIdentity {
        val current = getOrCreateIdentity(context)
        val clean = rawLabel
            .replace("\r", " ")
            .replace("\n", " ")
            .trim()
            .take(30)
        if (clean.length < 3) {
            throw IllegalArgumentException("Le pseudo doit contenir au moins 3 caractères.")
        }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_VISITOR_LABEL, clean).apply()
        return current.copy(visitorLabel = clean)
    }

    fun getLastSeenSocialAt(context: Context): Long {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_LAST_SEEN_SOCIAL_MS, 0L)
    }

    fun markSocialSeen(context: Context, timestampMs: Long = System.currentTimeMillis()) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = prefs.getLong(KEY_LAST_SEEN_SOCIAL_MS, 0L)
        if (timestampMs > current) {
            prefs.edit().putLong(KEY_LAST_SEEN_SOCIAL_MS, timestampMs).apply()
        }
    }

    fun hasSeenSocialCommentExpiryNotice(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_SEEN_SOCIAL_COMMENT_EXPIRY, false)
    }

    fun markSocialCommentExpiryNoticeSeen(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_SEEN_SOCIAL_COMMENT_EXPIRY, true).apply()
    }

    @Synchronized
    fun markNotificationsNotified(context: Context, ids: Collection<String>): Set<String> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getStringSet(KEY_SEEN_NOTIF_IDS, emptySet()).orEmpty().toMutableSet()
        val newlySeen = ids.filter { it.isNotBlank() && !existing.contains(it) }.toSet()
        if (newlySeen.isNotEmpty()) {
            existing.addAll(newlySeen)
            // Garder au plus 100 identifiants récents
            val trimmed = if (existing.size > 100) existing.toList().takeLast(100).toSet() else existing
            prefs.edit().putStringSet(KEY_SEEN_NOTIF_IDS, trimmed).apply()
        }
        return newlySeen
    }
}

/**
 * Vérification sécurisée du code d'accès administrateur via empreinte SHA-256 salée calculée à la compilation
 * (aucun code en clair n'est embarqué dans l'APK) + limitation anti-force brute.
 */
object AdminAccessVerifier {
    private const val PREFS_NAME = "animstream_admin_guard"
    private const val KEY_FAIL_COUNT = "fail_count"
    private const val KEY_LOCK_UNTIL_MS = "lock_until_ms"
    private const val MAX_ATTEMPTS = 5
    private const val LOCK_DURATION_MS = 30_000L

    fun isConfigured(): Boolean = BuildConfig.ADMIN_CODE_HASH.isNotBlank()

    fun remainingLockSeconds(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lockUntil = prefs.getLong(KEY_LOCK_UNTIL_MS, 0L)
        val remainingMs = lockUntil - System.currentTimeMillis()
        return if (remainingMs > 0L) ((remainingMs + 999L) / 1000L).toInt() else 0
    }

    fun verifyCode(context: Context, rawInput: String): Result<Unit> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lockSecs = remainingLockSeconds(context)
        if (lockSecs > 0) {
            return Result.failure(IllegalStateException("Trop de tentatives. Réessayez dans ${lockSecs}s."))
        }

        val expectedHex = BuildConfig.ADMIN_CODE_HASH.trim().lowercase()
        if (expectedHex.isBlank()) {
            return Result.failure(
                IllegalStateException("Code administrateur non configuré dans ce build (secret ADMIN_ACCESS_CODE manquant).")
            )
        }

        val candidate = rawInput.trim()
        if (candidate.isEmpty()) {
            return Result.failure(IllegalArgumentException("Veuillez saisir le code d’accès."))
        }

        val candidateDigest = MessageDigest.getInstance("SHA-256")
            .digest("animstream_admin_v1:$candidate".toByteArray(Charsets.UTF_8))
        val expectedBytes = hexToBytes(expectedHex)

        val matched = expectedBytes != null && MessageDigest.isEqual(candidateDigest, expectedBytes)
        if (matched) {
            prefs.edit().remove(KEY_FAIL_COUNT).remove(KEY_LOCK_UNTIL_MS).apply()
            return Result.success(Unit)
        }

        val nextFails = prefs.getInt(KEY_FAIL_COUNT, 0) + 1
        val editor = prefs.edit()
        if (nextFails >= MAX_ATTEMPTS) {
            editor.putInt(KEY_FAIL_COUNT, 0)
            editor.putLong(KEY_LOCK_UNTIL_MS, System.currentTimeMillis() + LOCK_DURATION_MS)
            editor.apply()
            return Result.failure(IllegalStateException("Code incorrect. Accès bloqué pendant 30 secondes."))
        } else {
            editor.putInt(KEY_FAIL_COUNT, nextFails)
            editor.apply()
            return Result.failure(IllegalArgumentException("Code d’accès incorrect."))
        }
    }

    private fun hexToBytes(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        return runCatching {
            ByteArray(hex.length / 2) { i ->
                hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        }.getOrNull()
    }
}
