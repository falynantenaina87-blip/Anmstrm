package com.cineflow.app.data.repository

import android.app.Activity
import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.cineflow.app.BuildConfig
import com.cineflow.app.data.FirebaseCommunityClient
import com.cineflow.app.data.local.VisitorIdentityManager
import com.google.android.gms.tasks.Task
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthProvider
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class ReportReason(val wireValue: String, val label: String) {
    INDISPONIBLE("indisponible", "Animé ou épisode indisponible"),
    LECTURE("lecture", "Erreur de lecture / lecteur cassé"),
    LANGUE("langue", "Problème de langue (VF / VOSTFR)"),
    AUTRE("autre", "Autre problème");

    companion object {
        fun fromWire(raw: String?): ReportReason =
            entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) } ?: AUTRE
    }
}

data class AnimeComment(
    val id: String,
    val workId: String,
    val workTitle: String,
    val visitorId: String,
    val visitorLabel: String,
    val content: String,
    val adminReply: String,
    val adminRepliedAt: Long?,
    val createdAt: Long,
    val expiresAt: Long = 0L
)

data class AnimeReport(
    val id: String,
    val workId: String,
    val workTitle: String,
    val episodeLabel: String,
    val visitorId: String,
    val visitorLabel: String,
    val reason: ReportReason,
    val details: String,
    val status: String,
    val adminNote: String,
    val createdAt: Long,
    val resolvedAt: Long?,
    val expiresAt: Long = 0L
)

data class VisitorNotification(
    val id: String,
    val visitorId: String,
    val reportId: String,
    val workId: String,
    val workTitle: String,
    val episodeLabel: String,
    val message: String,
    val read: Boolean,
    val createdAt: Long,
    val expiresAt: Long = 0L
)

data class AnimePosterEntry(
    val workId: String,
    val workTitle: String,
    val posterUrl: String,
    val backdropUrl: String,
    val synopsis: String,
    val tmdbId: Int,
    val rating: Double,
    val releaseYear: Int,
    val source: String,
    val updatedAt: Long = 0L
)

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { error ->
        if (cont.isActive) cont.resumeWithException(error)
    }
}

object CommunityRepository {

    const val COMMUNITY_TTL_DAYS = 10L
    const val COMMUNITY_TTL_MS = COMMUNITY_TTL_DAYS * 24L * 60L * 60L * 1000L

    fun computeTenDayExpiryTimestamp(nowMs: Long = System.currentTimeMillis()): Timestamp =
        Timestamp(Date(nowMs + COMMUNITY_TTL_MS))

    fun isNotExpired(
        createdAtMs: Long,
        expiresAtMs: Long?,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (createdAtMs > 0L && (nowMs - createdAtMs) >= COMMUNITY_TTL_MS) return false
        if (expiresAtMs != null && expiresAtMs > 0L && nowMs >= expiresAtMs) return false
        return true
    }

    fun sanitizeId(raw: String, maxLen: Int = 128): String {
        val cleaned = raw.trim().replace(Regex("[^a-zA-Z0-9_-]"), "-").take(maxLen)
        return cleaned.ifBlank { "unknown" }
    }

    private fun makeDocId(prefix: String): String {
        val core = UUID.randomUUID().toString().replace("-", "").take(20)
        return "${prefix}_$core"
    }

    private fun DocumentSnapshot.getMillis(field: String, fallback: Long = System.currentTimeMillis()): Long {
        val raw = get(field)
        return when (raw) {
            is Timestamp -> raw.toDate().time
            is Number -> raw.toLong()
            else -> fallback
        }
    }

    private fun DocumentSnapshot.getNullableMillis(field: String): Long? {
        val raw = get(field) ?: return null
        return when (raw) {
            is Timestamp -> raw.toDate().time
            is Number -> raw.toLong()
            else -> null
        }
    }

    suspend fun fetchCommentsForWork(context: Context, workId: String): List<AnimeComment> =
        withContext(Dispatchers.IO) {
            val db = FirebaseCommunityClient.getFirestore(context)
                ?: return@withContext emptyList()
            val safeWorkId = sanitizeId(workId)
            val snap = db.collection("comments")
                .whereEqualTo("workId", safeWorkId)
                .limit(50)
                .get()
                .awaitResult()

            val nowMs = System.currentTimeMillis()
            snap.documents.mapNotNull { doc ->
                val createdAt = doc.getMillis("createdAt", nowMs)
                val rawExpiry = doc.getNullableMillis("expiresAt")
                if (!isNotExpired(createdAt, rawExpiry, nowMs)) return@mapNotNull null
                AnimeComment(
                    id = doc.id,
                    workId = doc.getString("workId") ?: safeWorkId,
                    workTitle = doc.getString("workTitle").orEmpty(),
                    visitorId = doc.getString("visitorId").orEmpty(),
                    visitorLabel = doc.getString("visitorLabel") ?: "Visiteur",
                    content = doc.getString("content").orEmpty(),
                    adminReply = doc.getString("adminReply").orEmpty(),
                    adminRepliedAt = doc.getNullableMillis("adminRepliedAt"),
                    createdAt = createdAt,
                    expiresAt = rawExpiry ?: (createdAt + COMMUNITY_TTL_MS)
                )
            }.sortedByDescending { it.createdAt }
        }

    suspend fun createComment(
        context: Context,
        workId: String,
        workTitle: String,
        content: String
    ): AnimeComment = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Service communautaire indisponible.")
        val identity = VisitorIdentityManager.getOrCreateIdentity(context)
        val commentId = makeDocId("c")
        val safeWorkId = sanitizeId(workId)
        val safeTitle = workTitle.trim().take(180).ifBlank { "Animé" }
        val safeContent = content.trim().take(1000)
        require(safeContent.isNotEmpty()) { "Le commentaire ne peut pas être vide." }
        val nowMs = System.currentTimeMillis()

        val payload = hashMapOf<String, Any?>(
            "workId" to safeWorkId,
            "workTitle" to safeTitle,
            "visitorId" to identity.visitorId,
            "visitorLabel" to identity.visitorLabel,
            "content" to safeContent,
            "adminReply" to "",
            "adminRepliedAt" to null,
            "createdAt" to FieldValue.serverTimestamp(),
            "expiresAt" to computeTenDayExpiryTimestamp(nowMs)
        )
        db.collection("comments").document(commentId).set(payload).awaitResult()

        AnimeComment(
            id = commentId,
            workId = safeWorkId,
            workTitle = safeTitle,
            visitorId = identity.visitorId,
            visitorLabel = identity.visitorLabel,
            content = safeContent,
            adminReply = "",
            adminRepliedAt = null,
            createdAt = nowMs,
            expiresAt = nowMs + COMMUNITY_TTL_MS
        )
    }

    suspend fun createReport(
        context: Context,
        workId: String,
        workTitle: String,
        episodeLabel: String,
        reason: ReportReason,
        details: String
    ): AnimeReport = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Service de signalement indisponible.")
        val identity = VisitorIdentityManager.getOrCreateIdentity(context)
        val reportId = makeDocId("r")
        val safeWorkId = sanitizeId(workId)
        val safeTitle = workTitle.trim().take(180).ifBlank { "Animé" }
        val safeEp = episodeLabel.trim().take(120)
        val safeDetails = details.trim().take(1000)
        val nowMs = System.currentTimeMillis()

        val payload = hashMapOf<String, Any?>(
            "workId" to safeWorkId,
            "workTitle" to safeTitle,
            "episodeLabel" to safeEp,
            "visitorId" to identity.visitorId,
            "visitorLabel" to identity.visitorLabel,
            "reason" to reason.wireValue,
            "details" to safeDetails,
            "status" to "open",
            "adminNote" to "",
            "createdAt" to FieldValue.serverTimestamp(),
            "resolvedAt" to null,
            "expiresAt" to computeTenDayExpiryTimestamp(nowMs)
        )
        db.collection("reports").document(reportId).set(payload).awaitResult()

        AnimeReport(
            id = reportId,
            workId = safeWorkId,
            workTitle = safeTitle,
            episodeLabel = safeEp,
            visitorId = identity.visitorId,
            visitorLabel = identity.visitorLabel,
            reason = reason,
            details = safeDetails,
            status = "open",
            adminNote = "",
            createdAt = nowMs,
            resolvedAt = null,
            expiresAt = nowMs + COMMUNITY_TTL_MS
        )
    }

    fun observeVisitorNotifications(context: Context, visitorId: String): Flow<List<VisitorNotification>> =
        callbackFlow {
            val db = FirebaseCommunityClient.getFirestore(context)
            if (db == null || visitorId.length < 16) {
                trySend(emptyList())
                close()
                return@callbackFlow
            }

            val deletedExpiredIds = mutableSetOf<String>()
            val registration = db.collection("visitors")
                .document(visitorId)
                .collection("notifications")
                .whereEqualTo("visitorId", visitorId)
                .limit(25)
                .addSnapshotListener { snap, error ->
                    if (error != null || snap == null) return@addSnapshotListener
                    val nowMs = System.currentTimeMillis()
                    val items = snap.documents.mapNotNull { doc ->
                        val createdAt = doc.getMillis("createdAt", nowMs)
                        val rawExpiry = doc.getNullableMillis("expiresAt")
                        if (!isNotExpired(createdAt, rawExpiry, nowMs)) {
                            if (deletedExpiredIds.add(doc.id)) {
                                doc.reference.delete()
                            }
                            return@mapNotNull null
                        }
                        VisitorNotification(
                            id = doc.id,
                            visitorId = doc.getString("visitorId") ?: visitorId,
                            reportId = doc.getString("reportId").orEmpty(),
                            workId = doc.getString("workId").orEmpty(),
                            workTitle = doc.getString("workTitle").orEmpty(),
                            episodeLabel = doc.getString("episodeLabel").orEmpty(),
                            message = doc.getString("message").orEmpty(),
                            read = doc.getBoolean("read") ?: false,
                            createdAt = createdAt,
                            expiresAt = rawExpiry ?: (createdAt + COMMUNITY_TTL_MS)
                        )
                    }.sortedByDescending { it.createdAt }
                    trySend(items)
                }

            awaitClose { registration.remove() }
        }

    suspend fun markNotificationRead(context: Context, visitorId: String, notificationId: String) =
        withContext(Dispatchers.IO) {
            val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext
            db.collection("visitors")
                .document(visitorId)
                .collection("notifications")
                .document(notificationId)
                .update("read", true)
                .awaitResult()
        }

    suspend fun deleteNotification(context: Context, visitorId: String, notificationId: String) =
        withContext(Dispatchers.IO) {
            val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext
            db.collection("visitors")
                .document(visitorId)
                .collection("notifications")
                .document(notificationId)
                .delete()
                .awaitResult()
        }

    suspend fun fetchAllReportsForAdmin(context: Context): List<AnimeReport> =
        withContext(Dispatchers.IO) {
            val db = FirebaseCommunityClient.getFirestore(context)
                ?: throw IllegalStateException("Firebase non configuré.")
            val snap = db.collection("reports")
                .whereIn("status", listOf("open", "resolved"))
                .limit(100)
                .get()
                .awaitResult()

            val nowMs = System.currentTimeMillis()
            snap.documents.mapNotNull { doc ->
                val createdAt = doc.getMillis("createdAt", nowMs)
                val rawExpiry = doc.getNullableMillis("expiresAt")
                if (!isNotExpired(createdAt, rawExpiry, nowMs)) return@mapNotNull null
                AnimeReport(
                    id = doc.id,
                    workId = doc.getString("workId").orEmpty(),
                    workTitle = doc.getString("workTitle").orEmpty(),
                    episodeLabel = doc.getString("episodeLabel").orEmpty(),
                    visitorId = doc.getString("visitorId").orEmpty(),
                    visitorLabel = doc.getString("visitorLabel") ?: "Visiteur",
                    reason = ReportReason.fromWire(doc.getString("reason")),
                    details = doc.getString("details").orEmpty(),
                    status = doc.getString("status") ?: "open",
                    adminNote = doc.getString("adminNote").orEmpty(),
                    createdAt = createdAt,
                    resolvedAt = doc.getNullableMillis("resolvedAt"),
                    expiresAt = rawExpiry ?: (createdAt + COMMUNITY_TTL_MS)
                )
            }.sortedWith(
                compareBy<AnimeReport> { if (it.status == "open") 0 else 1 }
                    .thenByDescending { it.createdAt }
            )
        }

    suspend fun resolveReportAndNotify(
        context: Context,
        report: AnimeReport,
        adminNote: String
    ) = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase non configuré.")
        val cleanNote = adminNote.trim().take(500)
        val epPart = if (report.episodeLabel.isNotBlank()) " (${report.episodeLabel})" else ""
        val baseMessage = "Votre signalement concernant « ${report.workTitle} »$epPart a été réglé."
        val fullMessage = (if (cleanNote.isNotEmpty()) "$baseMessage Note : $cleanNote" else baseMessage).take(500)
        val notifId = sanitizeId("n_${report.id}")

        val batch = db.batch()
        val reportRef = db.collection("reports").document(report.id)
        batch.update(
            reportRef,
            mapOf(
                "status" to "resolved",
                "adminNote" to cleanNote,
                "resolvedAt" to FieldValue.serverTimestamp()
            )
        )

        val notifRef = db.collection("visitors")
            .document(report.visitorId)
            .collection("notifications")
            .document(notifId)
        batch.set(
            notifRef,
            hashMapOf<String, Any?>(
                "visitorId" to report.visitorId,
                "reportId" to report.id,
                "workId" to sanitizeId(report.workId),
                "workTitle" to report.workTitle.take(180),
                "episodeLabel" to report.episodeLabel.take(120),
                "message" to fullMessage,
                "read" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "expiresAt" to computeTenDayExpiryTimestamp()
            )
        )

        batch.commit().awaitResult()
    }

    suspend fun sendDirectMessageToVisitor(
        context: Context,
        rawVisitorId: String,
        rawTitle: String,
        rawMessage: String
    ) = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase non configuré.")
        val visitorId = rawVisitorId.trim()
        if (!Regex("^[a-zA-Z0-9_-]{16,128}$").matches(visitorId)) {
            throw IllegalArgumentException("Identifiant visiteur (visitorId) invalide.")
        }
        val title = rawTitle.replace("\r", " ").replace("\n", " ").trim().take(180)
            .ifBlank { "Message de l’administrateur" }
        val message = rawMessage.replace("\r", "").trim().take(500)
        if (message.isEmpty()) {
            throw IllegalArgumentException("Veuillez saisir un message avant d’envoyer.")
        }
        val suffix = java.util.UUID.randomUUID().toString().replace("-", "").take(6)
        val notifId = "dm_${System.currentTimeMillis()}_$suffix".take(48)
        val expiryMs = System.currentTimeMillis() + 30L * 24L * 60L * 60L * 1000L
        val expiryTs = com.google.firebase.Timestamp(java.util.Date(expiryMs))

        db.collection("visitors")
            .document(visitorId)
            .collection("notifications")
            .document(notifId)
            .set(
                hashMapOf<String, Any?>(
                    "visitorId" to visitorId,
                    "reportId" to notifId,
                    "workId" to "direct_message",
                    "workTitle" to title,
                    "episodeLabel" to "Message privé",
                    "message" to message,
                    "read" to false,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "expiresAt" to expiryTs
                )
            )
            .awaitResult()
    }

    suspend fun fetchRecentCommentsForAdmin(context: Context): List<AnimeComment> =
        withContext(Dispatchers.IO) {
            val db = FirebaseCommunityClient.getFirestore(context)
                ?: throw IllegalStateException("Firebase non configuré.")
            val snap = db.collection("comments")
                .limit(100)
                .get()
                .awaitResult()

            val nowMs = System.currentTimeMillis()
            snap.documents.mapNotNull { doc ->
                val createdAt = doc.getMillis("createdAt", nowMs)
                val rawExpiry = doc.getNullableMillis("expiresAt")
                if (!isNotExpired(createdAt, rawExpiry, nowMs)) return@mapNotNull null
                AnimeComment(
                    id = doc.id,
                    workId = doc.getString("workId").orEmpty(),
                    workTitle = doc.getString("workTitle").orEmpty(),
                    visitorId = doc.getString("visitorId").orEmpty(),
                    visitorLabel = doc.getString("visitorLabel") ?: "Visiteur",
                    content = doc.getString("content").orEmpty(),
                    adminReply = doc.getString("adminReply").orEmpty(),
                    adminRepliedAt = doc.getNullableMillis("adminRepliedAt"),
                    createdAt = createdAt,
                    expiresAt = rawExpiry ?: (createdAt + COMMUNITY_TTL_MS)
                )
            }.sortedByDescending { it.createdAt }
        }

    suspend fun replyToCommentAsAdmin(
        context: Context,
        commentId: String,
        adminReply: String
    ) = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase non configuré.")
        val cleanReply = adminReply.trim().take(1000)
        require(cleanReply.isNotEmpty()) { "La réponse ne peut pas être vide." }

        db.collection("comments")
            .document(commentId)
            .update(
                mapOf(
                    "adminReply" to cleanReply,
                    "adminRepliedAt" to FieldValue.serverTimestamp()
                )
            )
            .awaitResult()
    }

    suspend fun deleteCommentAsAdmin(context: Context, commentId: String) =
        withContext(Dispatchers.IO) {
            val db = FirebaseCommunityClient.getFirestore(context)
                ?: throw IllegalStateException("Firebase non configuré.")
            db.collection("comments").document(commentId).delete().awaitResult()
        }

    /**
     * Supprime physiquement de Firestore les commentaires d'animés et signalements de plus de 10 jours
     * afin d'éviter la saturation de la base de données.
     */
    suspend fun purgeExpiredDataAsAdmin(context: Context): Int = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext 0
        val nowMs = System.currentTimeMillis()
        val cutoffTs = Timestamp(Date(nowMs - COMMUNITY_TTL_MS))
        var deletedCount = 0

        // 1. Commentaires sur les animés expirés (> 10 jours)
        val expiredComments = runCatching {
            db.collection("comments")
                .whereLessThan("createdAt", cutoffTs)
                .limit(200)
                .get()
                .awaitResult()
        }.getOrNull()

        if (expiredComments != null && !expiredComments.isEmpty) {
            expiredComments.documents.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { batch.delete(it.reference) }
                batch.commit().awaitResult()
                deletedCount += chunk.size
            }
        }

        // 2. Signalements expirés (> 10 jours)
        val reportsSnap = runCatching {
            db.collection("reports")
                .whereIn("status", listOf("open", "resolved"))
                .limit(200)
                .get()
                .awaitResult()
        }.getOrNull()

        val expiredReports = reportsSnap?.documents.orEmpty().filter { doc ->
            val createdAt = doc.getMillis("createdAt", nowMs)
            val rawExpiry = doc.getNullableMillis("expiresAt")
            !isNotExpired(createdAt, rawExpiry, nowMs)
        }
        if (expiredReports.isNotEmpty()) {
            expiredReports.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { batch.delete(it.reference) }
                batch.commit().awaitResult()
                deletedCount += chunk.size
            }
        }

        deletedCount
    }

    suspend fun signInAdminWithGoogle(activity: Activity): FirebaseUser {
        val auth = FirebaseCommunityClient.getAuth(activity)
            ?: throw IllegalStateException("Firebase Auth non configuré.")
        val webClientId = BuildConfig.FIREBASE_WEB_CLIENT_ID.trim()

        if (webClientId.isNotBlank()) {
            val credAttempt = runCatching {
                val googleIdOption = GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(false)
                    .setServerClientId(webClientId)
                    .setAutoSelectEnabled(false)
                    .build()
                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(googleIdOption)
                    .build()
                val result = CredentialManager.create(activity).getCredential(activity, request)
                val credential = result.credential
                if (credential is CustomCredential &&
                    credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                ) {
                    val googleCred = GoogleIdTokenCredential.createFrom(credential.data)
                    val firebaseCred = GoogleAuthProvider.getCredential(googleCred.idToken, null)
                    auth.signInWithCredential(firebaseCred).awaitResult().user
                } else {
                    null
                }
            }

            val err = credAttempt.exceptionOrNull()
            if (err is GetCredentialCancellationException) {
                throw err
            }
            val signedInUser = credAttempt.getOrNull()
            if (signedInUser != null) {
                return signedInUser
            }
        }

        // Repli navigateur OAuth Firebase si Credential Manager n'est pas encore lié au SHA-1
        val provider = OAuthProvider.newBuilder("google.com", auth).build()
        val authResult = auth.startActivityForSignInWithProvider(activity, provider).awaitResult()
        return authResult.user ?: throw IllegalStateException("Connexion Google annulée.")
    }

    fun isCurrentUserAdmin(context: Context): Boolean {
        val user = FirebaseCommunityClient.getAuth(context)?.currentUser ?: return false
        val isGoogleProvider = user.providerData.any { it.providerId == "google.com" }
        return user.email?.equals("julianomail08@gmail.com", ignoreCase = true) == true &&
            (user.isEmailVerified || isGoogleProvider)
    }

    private fun normalizeHttpsUrlForFirestore(raw: String): String {
        val clean = raw.replace("\r", "").replace("\n", "").trim()
        if (clean.isBlank() || clean.length > 500) return ""
        return if (clean.startsWith("https://")) clean else ""
    }

    private fun buildAnimePosterPayload(entry: AnimePosterEntry): HashMap<String, Any?> {
        val safeWorkId = sanitizeId(entry.workId)
        val safeTitle = entry.workTitle
            .replace("\r", " ")
            .replace("\n", " ")
            .trim()
            .take(180)
            .ifBlank { "Animé" }
        val safePoster = normalizeHttpsUrlForFirestore(entry.posterUrl)
        val safeBackdrop = normalizeHttpsUrlForFirestore(entry.backdropUrl)
        val safeSynopsis = entry.synopsis.trim().take(2000)
        val safeTmdbId = entry.tmdbId.coerceIn(0, 100_000_000)
        val safeRating = if (entry.rating.isFinite()) entry.rating.coerceIn(0.0, 10.0) else 0.0
        val safeYear = entry.releaseYear.coerceIn(0, 2100)
        val safeSource = when (entry.source.trim().lowercase()) {
            "tmdb", "anilist", "manual" -> entry.source.trim().lowercase()
            else -> "tmdb"
        }
        return hashMapOf<String, Any?>(
            "workId" to safeWorkId,
            "workTitle" to safeTitle,
            "posterUrl" to safePoster,
            "backdropUrl" to safeBackdrop,
            "synopsis" to safeSynopsis,
            "tmdbId" to safeTmdbId,
            "rating" to safeRating,
            "releaseYear" to safeYear,
            "source" to safeSource,
            "updatedAt" to FieldValue.serverTimestamp()
        )
    }

    suspend fun fetchAnimePoster(context: Context, workId: String): AnimePosterEntry? =
        withContext(Dispatchers.IO) {
            val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext null
            val safeWorkId = sanitizeId(workId)
            val doc = db.collection("anime_posters")
                .document(safeWorkId)
                .get()
                .awaitResult()
            if (!doc.exists()) return@withContext null
            AnimePosterEntry(
                workId = doc.getString("workId") ?: safeWorkId,
                workTitle = doc.getString("workTitle").orEmpty(),
                posterUrl = doc.getString("posterUrl").orEmpty(),
                backdropUrl = doc.getString("backdropUrl").orEmpty(),
                synopsis = doc.getString("synopsis").orEmpty(),
                tmdbId = (doc.getLong("tmdbId") ?: 0L).toInt(),
                rating = doc.getDouble("rating") ?: 0.0,
                releaseYear = (doc.getLong("releaseYear") ?: 0L).toInt(),
                source = doc.getString("source") ?: "tmdb",
                updatedAt = doc.getMillis("updatedAt", 0L)
            )
        }

    suspend fun upsertAnimePosterAsAdmin(context: Context, entry: AnimePosterEntry) =
        withContext(Dispatchers.IO) {
            val db = FirebaseCommunityClient.getFirestore(context)
                ?: throw IllegalStateException("Firebase non configuré.")
            val safeWorkId = sanitizeId(entry.workId)
            db.collection("anime_posters")
                .document(safeWorkId)
                .set(buildAnimePosterPayload(entry.copy(workId = safeWorkId)))
                .awaitResult()
        }

    suspend fun upsertAnimePostersBatchAsAdmin(
        context: Context,
        entries: List<AnimePosterEntry>
    ): Int = withContext(Dispatchers.IO) {
        if (entries.isEmpty()) return@withContext 0
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase non configuré.")
        var written = 0
        entries.chunked(400).forEach { chunk ->
            val batch = db.batch()
            chunk.forEach { entry ->
                val safeWorkId = sanitizeId(entry.workId)
                val ref = db.collection("anime_posters").document(safeWorkId)
                batch.set(ref, buildAnimePosterPayload(entry.copy(workId = safeWorkId)))
            }
            batch.commit().awaitResult()
            written += chunk.size
        }
        written
    }

    suspend fun fetchAllPosterEntriesForAdmin(context: Context): List<AnimePosterEntry> =
        withContext(Dispatchers.IO) {
            val db = FirebaseCommunityClient.getFirestore(context)
                ?: throw IllegalStateException("Firebase non configuré.")
            val results = mutableListOf<AnimePosterEntry>()
            var lastDoc: DocumentSnapshot? = null
            while (true) {
                var query = db.collection("anime_posters")
                    .whereGreaterThan("workId", "")
                    .orderBy("workId")
                    .limit(1000)
                if (lastDoc != null) {
                    query = query.startAfter(lastDoc)
                }
                val snap = query.get().awaitResult()
                if (snap.isEmpty) break
                snap.documents.forEach { doc ->
                    results.add(
                        AnimePosterEntry(
                            workId = doc.getString("workId") ?: doc.id,
                            workTitle = doc.getString("workTitle").orEmpty(),
                            posterUrl = doc.getString("posterUrl").orEmpty(),
                            backdropUrl = doc.getString("backdropUrl").orEmpty(),
                            synopsis = doc.getString("synopsis").orEmpty(),
                            tmdbId = (doc.getLong("tmdbId") ?: 0L).toInt(),
                            rating = doc.getDouble("rating") ?: 0.0,
                            releaseYear = (doc.getLong("releaseYear") ?: 0L).toInt(),
                            source = doc.getString("source") ?: "tmdb",
                            updatedAt = doc.getMillis("updatedAt", 0L)
                        )
                    )
                }
                if (snap.size() < 1000) break
                lastDoc = snap.documents.last()
            }
            results
        }

    fun signOutAdmin(context: Context) {
        FirebaseCommunityClient.getAuth(context)?.signOut()
    }
}
