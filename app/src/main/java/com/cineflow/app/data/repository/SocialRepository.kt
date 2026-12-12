package com.cineflow.app.data.repository

import android.content.Context
import com.cineflow.app.data.FirebaseCommunityClient
import com.cineflow.app.data.local.VisitorIdentityManager
import com.google.android.gms.tasks.Task
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class SocialPostType(val wireValue: String, val label: String) {
    ANNOUNCEMENT("announcement", "Annonce"),
    ANIME_RELEASE("anime_release", "Nouvel animé"),
    POLL("poll", "Sondage"),
    QUIZ("quiz", "Quiz"),
    VIDEO("video", "Vidéo"),
    SUGGESTION("suggestion", "Suggestion");

    companion object {
        val ALL_WIRE_VALUES: List<String> = entries.map { it.wireValue }

        fun fromWire(raw: String?): SocialPostType =
            entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) } ?: ANNOUNCEMENT
    }
}

enum class AnimeRequestCategory(val wireValue: String, val label: String) {
    ANIME("anime", "Animé"),
    FEATURE("feature", "Fonctionnalité"),
    OTHER("other", "Autre");

    companion object {
        fun fromWire(raw: String?): AnimeRequestCategory =
            entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) } ?: ANIME
    }
}

enum class AnimeRequestStatus(val wireValue: String, val label: String) {
    PENDING("pending", "En attente"),
    PLANNED("planned", "Prévu"),
    ADDED("added", "Ajouté"),
    REJECTED("rejected", "Refusé");

    companion object {
        val VISIBLE_WIRE_VALUES: List<String> = listOf("pending", "planned", "added", "rejected")

        fun fromWire(raw: String?): AnimeRequestStatus =
            entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) } ?: PENDING
    }
}

data class SocialPost(
    val id: String,
    val postType: SocialPostType,
    val title: String,
    val content: String,
    val imageUrl: String,
    val videoUrl: String,
    val linkedWorkId: String,
    val linkedWorkTitle: String,
    val allowDownloadButton: Boolean,
    val actionLabel: String,
    val actionUrl: String,
    val pinned: Boolean,
    val authorName: String,
    val pollOptions: List<String>,
    val pollCounts: List<Int>,
    val quizCorrectIndex: Int,
    val quizExplanation: String,
    val likeCount: Int,
    val commentCount: Int,
    val createdAt: Long,
    val updatedAt: Long
) {
    val totalVotes: Int
        get() = pollCounts.sum()
}

data class SocialComment(
    val id: String,
    val postId: String,
    val visitorId: String,
    val visitorLabel: String,
    val content: String,
    val replyToLabel: String,
    val adminReply: String,
    val adminRepliedAt: Long?,
    val createdAt: Long,
    val expiresAt: Long = 0L
)

data class AnimeRequest(
    val id: String,
    val visitorId: String,
    val visitorLabel: String,
    val title: String,
    val category: AnimeRequestCategory,
    val details: String,
    val status: AnimeRequestStatus,
    val adminNote: String,
    val upvoteCount: Int,
    val createdAt: Long,
    val expiresAt: Long = 0L
)

data class SocialPostDraft(
    val id: String? = null,
    val postType: SocialPostType = SocialPostType.ANNOUNCEMENT,
    val title: String = "",
    val content: String = "",
    val imageUrl: String = "",
    val videoUrl: String = "",
    val linkedWorkId: String = "",
    val linkedWorkTitle: String = "",
    val allowDownloadButton: Boolean = true,
    val actionLabel: String = "",
    val actionUrl: String = "",
    val pinned: Boolean = false,
    val pollOptions: List<String> = listOf("", ""),
    val quizCorrectIndex: Int = 0,
    val quizExplanation: String = ""
)

private suspend fun <T> Task<T>.awaitSocialResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { error ->
        if (cont.isActive) cont.resumeWithException(error)
    }
}

object SocialRepository {
    private const val SOCIAL_PREFS = "animstream_social_cache"
    private const val KEY_LIKED_POSTS = "liked_post_ids"
    private const val KEY_VOTED_OPTIONS = "voted_post_options"
    private const val KEY_UPVOTED_REQUESTS = "upvoted_request_ids"

    private fun cleanSingleLine(raw: String, maxLen: Int): String =
        raw.replace("\r", " ").replace("\n", " ").trim().take(maxLen)

    private fun cleanHttpsUrl(raw: String): String {
        val clean = raw.replace("\r", "").replace("\n", "").trim()
        if (clean.isBlank() || clean.length > 500) return ""
        return if (clean.startsWith("https://")) clean else ""
    }

    private fun sanitizeId(raw: String, maxLen: Int = 128): String =
        CommunityRepository.sanitizeId(raw, maxLen)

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

    private fun parseSocialPost(doc: DocumentSnapshot): SocialPost {
        val rawOptions = (doc.get("pollOptions") as? List<*>)
            ?.mapNotNull { it as? String }
            .orEmpty()
        val rawCounts = (doc.get("pollCounts") as? List<*>)
            ?.map { (it as? Number)?.toInt()?.coerceAtLeast(0) ?: 0 }
            .orEmpty()
        val normalizedCounts = if (rawCounts.size == rawOptions.size) {
            rawCounts
        } else {
            List(rawOptions.size) { idx -> rawCounts.getOrElse(idx) { 0 } }
        }
        return SocialPost(
            id = doc.id,
            postType = SocialPostType.fromWire(doc.getString("postType")),
            title = doc.getString("title").orEmpty(),
            content = doc.getString("content").orEmpty(),
            imageUrl = doc.getString("imageUrl").orEmpty(),
            videoUrl = doc.getString("videoUrl").orEmpty(),
            linkedWorkId = doc.getString("linkedWorkId").orEmpty(),
            linkedWorkTitle = doc.getString("linkedWorkTitle").orEmpty(),
            allowDownloadButton = doc.getBoolean("allowDownloadButton") ?: false,
            actionLabel = doc.getString("actionLabel").orEmpty(),
            actionUrl = doc.getString("actionUrl").orEmpty(),
            pinned = doc.getBoolean("pinned") ?: false,
            authorName = doc.getString("authorName") ?: "Admin Animstream",
            pollOptions = rawOptions,
            pollCounts = normalizedCounts,
            quizCorrectIndex = (doc.getLong("quizCorrectIndex") ?: -1L).toInt(),
            quizExplanation = doc.getString("quizExplanation").orEmpty(),
            likeCount = (doc.getLong("likeCount") ?: 0L).toInt().coerceAtLeast(0),
            commentCount = (doc.getLong("commentCount") ?: 0L).toInt().coerceAtLeast(0),
            createdAt = doc.getMillis("createdAt"),
            updatedAt = doc.getMillis("updatedAt")
        )
    }

    // ---- Local optimistic/fast state caches ----

    fun getLocalLikedPostIds(context: Context): Set<String> {
        val prefs = context.applicationContext.getSharedPreferences(SOCIAL_PREFS, Context.MODE_PRIVATE)
        return prefs.getStringSet(KEY_LIKED_POSTS, emptySet()).orEmpty().toSet()
    }

    private fun saveLocalPostLiked(context: Context, postId: String, liked: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(SOCIAL_PREFS, Context.MODE_PRIVATE)
        val next = prefs.getStringSet(KEY_LIKED_POSTS, emptySet()).orEmpty().toMutableSet()
        if (liked) next.add(postId) else next.remove(postId)
        prefs.edit().putStringSet(KEY_LIKED_POSTS, next).apply()
    }

    fun getLocalVotedOptions(context: Context): Map<String, Int> {
        val prefs = context.applicationContext.getSharedPreferences(SOCIAL_PREFS, Context.MODE_PRIVATE)
        val rawSet = prefs.getStringSet(KEY_VOTED_OPTIONS, emptySet()).orEmpty()
        return buildMap {
            rawSet.forEach { token ->
                val idx = token.lastIndexOf(':')
                if (idx > 0) {
                    val postId = token.substring(0, idx)
                    val opt = token.substring(idx + 1).toIntOrNull()
                    if (opt != null) put(postId, opt)
                }
            }
        }
    }

    private fun saveLocalVotedOption(context: Context, postId: String, optionIndex: Int) {
        val prefs = context.applicationContext.getSharedPreferences(SOCIAL_PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getStringSet(KEY_VOTED_OPTIONS, emptySet()).orEmpty()
            .filterNot { it.startsWith("$postId:") }
            .toMutableSet()
        existing.add("$postId:$optionIndex")
        prefs.edit().putStringSet(KEY_VOTED_OPTIONS, existing).apply()
    }

    fun getLocalUpvotedRequestIds(context: Context): Set<String> {
        val prefs = context.applicationContext.getSharedPreferences(SOCIAL_PREFS, Context.MODE_PRIVATE)
        return prefs.getStringSet(KEY_UPVOTED_REQUESTS, emptySet()).orEmpty().toSet()
    }

    private fun saveLocalRequestUpvoted(context: Context, requestId: String, upvoted: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(SOCIAL_PREFS, Context.MODE_PRIVATE)
        val next = prefs.getStringSet(KEY_UPVOTED_REQUESTS, emptySet()).orEmpty().toMutableSet()
        if (upvoted) next.add(requestId) else next.remove(requestId)
        prefs.edit().putStringSet(KEY_UPVOTED_REQUESTS, next).apply()
    }

    // ---- Public Social Feed & Interactions ----

    suspend fun fetchSocialPosts(context: Context): List<SocialPost> = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext emptyList()
        val snap = db.collection("social_posts")
            .whereIn("postType", SocialPostType.ALL_WIRE_VALUES)
            .limit(100)
            .get()
            .awaitSocialResult()

        snap.documents
            .map(::parseSocialPost)
            .sortedWith(
                compareByDescending<SocialPost> { it.pinned }
                    .thenByDescending { it.createdAt }
            )
    }

    suspend fun togglePostLike(context: Context, postId: String): Pair<Boolean, Int> =
        withContext(Dispatchers.IO) {
            val db = FirebaseCommunityClient.getFirestore(context)
                ?: throw IllegalStateException("Service communautaire indisponible.")
            val identity = VisitorIdentityManager.getOrCreateIdentity(context)
            val safePostId = sanitizeId(postId)
            val postRef = db.collection("social_posts").document(safePostId)
            val likeRef = postRef.collection("likes").document(identity.visitorId)

            val result = db.runTransaction { tx ->
                val postSnap = tx.get(postRef)
                if (!postSnap.exists()) {
                    throw IllegalStateException("Cette publication n'existe plus.")
                }
                val currentLikes = (postSnap.getLong("likeCount") ?: 0L).toInt().coerceAtLeast(0)
                val likeSnap = tx.get(likeRef)

                if (likeSnap.exists()) {
                    val nextCount = (currentLikes - 1).coerceAtLeast(0)
                    tx.delete(likeRef)
                    tx.update(
                        postRef,
                        mapOf(
                            "likeCount" to nextCount,
                            "lastActorId" to identity.visitorId
                        )
                    )
                    false to nextCount
                } else {
                    val nextCount = currentLikes + 1
                    tx.set(
                        likeRef,
                        hashMapOf<String, Any?>(
                            "visitorId" to identity.visitorId,
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                    )
                    tx.update(
                        postRef,
                        mapOf(
                            "likeCount" to nextCount,
                            "lastActorId" to identity.visitorId
                        )
                    )
                    true to nextCount
                }
            }.awaitSocialResult()

            saveLocalPostLiked(context, safePostId, result.first)
            result
        }

    suspend fun voteOnPost(
        context: Context,
        postId: String,
        optionIndex: Int
    ): Pair<Int, List<Int>> = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Service communautaire indisponible.")
        val identity = VisitorIdentityManager.getOrCreateIdentity(context)
        val safePostId = sanitizeId(postId)
        val postRef = db.collection("social_posts").document(safePostId)
        val voteRef = postRef.collection("votes").document(identity.visitorId)

        val outcome = db.runTransaction { tx ->
            val postSnap = tx.get(postRef)
            if (!postSnap.exists()) {
                throw IllegalStateException("Cette publication n'existe plus.")
            }
            val currentCounts = (postSnap.get("pollCounts") as? List<*>)
                ?.map { (it as? Number)?.toInt()?.coerceAtLeast(0) ?: 0 }
                .orEmpty()
            val existingVote = tx.get(voteRef)
            if (existingVote.exists()) {
                val chosen = (existingVote.getLong("optionIndex") ?: optionIndex.toLong()).toInt()
                return@runTransaction chosen to currentCounts
            }
            require(optionIndex in currentCounts.indices && currentCounts.size in 2..5) {
                "Option de vote invalide."
            }
            val updatedCounts = currentCounts.mapIndexed { idx, count ->
                if (idx == optionIndex) count + 1 else count
            }
            tx.set(
                voteRef,
                hashMapOf<String, Any?>(
                    "visitorId" to identity.visitorId,
                    "optionIndex" to optionIndex,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            tx.update(
                postRef,
                mapOf(
                    "pollCounts" to updatedCounts,
                    "lastActorId" to identity.visitorId
                )
            )
            optionIndex to updatedCounts
        }.awaitSocialResult()

        saveLocalVotedOption(context, safePostId, outcome.first)
        outcome
    }

    suspend fun fetchPostComments(context: Context, postId: String): List<SocialComment> =
        withContext(Dispatchers.IO) {
            val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext emptyList()
            val safePostId = sanitizeId(postId)
            val snap = db.collection("social_posts")
                .document(safePostId)
                .collection("comments")
                .whereEqualTo("postId", safePostId)
                .limit(100)
                .get()
                .awaitSocialResult()

            val nowMs = System.currentTimeMillis()
            snap.documents.mapNotNull { doc ->
                val createdAt = doc.getMillis("createdAt", nowMs)
                val rawExpiry = doc.getNullableMillis("expiresAt")
                if (!CommunityRepository.isNotExpired(createdAt, rawExpiry, nowMs)) return@mapNotNull null
                SocialComment(
                    id = doc.id,
                    postId = doc.getString("postId") ?: safePostId,
                    visitorId = doc.getString("visitorId").orEmpty(),
                    visitorLabel = doc.getString("visitorLabel") ?: "Visiteur",
                    content = doc.getString("content").orEmpty(),
                    replyToLabel = doc.getString("replyToLabel").orEmpty(),
                    adminReply = doc.getString("adminReply").orEmpty(),
                    adminRepliedAt = doc.getNullableMillis("adminRepliedAt"),
                    createdAt = createdAt,
                    expiresAt = rawExpiry ?: (createdAt + CommunityRepository.COMMUNITY_TTL_MS)
                )
            }.sortedByDescending { it.createdAt }
        }

    suspend fun addPostComment(
        context: Context,
        postId: String,
        content: String,
        replyToLabel: String = ""
    ): SocialComment = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Service communautaire indisponible.")
        val identity = VisitorIdentityManager.getOrCreateIdentity(context)
        val safePostId = sanitizeId(postId)
        val commentId = makeDocId("sc")
        val safeContent = content.trim().take(1000)
        require(safeContent.isNotEmpty()) { "Le message ne peut pas être vide." }
        val safeReplyTo = cleanSingleLine(replyToLabel, 40)
        val nowMs = System.currentTimeMillis()

        val postRef = db.collection("social_posts").document(safePostId)
        val commentRef = postRef.collection("comments").document(commentId)

        val batch = db.batch()
        batch.set(
            commentRef,
            hashMapOf<String, Any?>(
                "postId" to safePostId,
                "visitorId" to identity.visitorId,
                "visitorLabel" to identity.visitorLabel,
                "content" to safeContent,
                "replyToLabel" to safeReplyTo,
                "adminReply" to "",
                "adminRepliedAt" to null,
                "createdAt" to FieldValue.serverTimestamp(),
                "expiresAt" to CommunityRepository.computeTenDayExpiryTimestamp(nowMs)
            )
        )
        batch.update(
            postRef,
            mapOf(
                "commentCount" to FieldValue.increment(1L),
                "lastActorId" to identity.visitorId,
                "lastActionRef" to commentId
            )
        )
        batch.commit().awaitSocialResult()

        SocialComment(
            id = commentId,
            postId = safePostId,
            visitorId = identity.visitorId,
            visitorLabel = identity.visitorLabel,
            content = safeContent,
            replyToLabel = safeReplyTo,
            adminReply = "",
            adminRepliedAt = null,
            createdAt = nowMs,
            expiresAt = nowMs + CommunityRepository.COMMUNITY_TTL_MS
        )
    }

    // ---- Visitor Suggestions / Anime Requests ----

    suspend fun fetchAnimeRequests(context: Context): List<AnimeRequest> =
        withContext(Dispatchers.IO) {
            val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext emptyList()
            val snap = db.collection("anime_requests")
                .whereIn("status", AnimeRequestStatus.VISIBLE_WIRE_VALUES)
                .limit(100)
                .get()
                .awaitSocialResult()

            val nowMs = System.currentTimeMillis()
            snap.documents.mapNotNull { doc ->
                val createdAt = doc.getMillis("createdAt", nowMs)
                val rawExpiry = doc.getNullableMillis("expiresAt")
                if (!CommunityRepository.isNotExpired(createdAt, rawExpiry, nowMs)) return@mapNotNull null
                AnimeRequest(
                    id = doc.id,
                    visitorId = doc.getString("visitorId").orEmpty(),
                    visitorLabel = doc.getString("visitorLabel") ?: "Visiteur",
                    title = doc.getString("title").orEmpty(),
                    category = AnimeRequestCategory.fromWire(doc.getString("category")),
                    details = doc.getString("details").orEmpty(),
                    status = AnimeRequestStatus.fromWire(doc.getString("status")),
                    adminNote = doc.getString("adminNote").orEmpty(),
                    upvoteCount = (doc.getLong("upvoteCount") ?: 0L).toInt().coerceAtLeast(0),
                    createdAt = createdAt,
                    expiresAt = rawExpiry ?: (createdAt + CommunityRepository.COMMUNITY_TTL_MS)
                )
            }.sortedWith(
                compareBy<AnimeRequest> {
                    when (it.status) {
                        AnimeRequestStatus.PLANNED -> 0
                        AnimeRequestStatus.PENDING -> 1
                        AnimeRequestStatus.ADDED -> 2
                        AnimeRequestStatus.REJECTED -> 3
                    }
                }.thenByDescending { it.upvoteCount }
                    .thenByDescending { it.createdAt }
            )
        }

    suspend fun createAnimeRequest(
        context: Context,
        title: String,
        category: AnimeRequestCategory,
        details: String
    ): AnimeRequest = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Service communautaire indisponible.")
        val identity = VisitorIdentityManager.getOrCreateIdentity(context)
        val requestId = makeDocId("req")
        val safeTitle = cleanSingleLine(title, 150)
        require(safeTitle.length >= 2) { "Indiquez un titre d'au moins 2 caractères." }
        val safeDetails = details.trim().take(600)
        val nowMs = System.currentTimeMillis()

        val reqRef = db.collection("anime_requests").document(requestId)
        val upvoteRef = reqRef.collection("upvotes").document(identity.visitorId)

        val batch = db.batch()
        batch.set(
            reqRef,
            hashMapOf<String, Any?>(
                "visitorId" to identity.visitorId,
                "visitorLabel" to identity.visitorLabel,
                "title" to safeTitle,
                "category" to category.wireValue,
                "details" to safeDetails,
                "status" to AnimeRequestStatus.PENDING.wireValue,
                "adminNote" to "",
                "upvoteCount" to 1,
                "lastActorId" to identity.visitorId,
                "createdAt" to FieldValue.serverTimestamp(),
                "expiresAt" to CommunityRepository.computeTenDayExpiryTimestamp(nowMs)
            )
        )
        batch.set(
            upvoteRef,
            hashMapOf<String, Any?>(
                "visitorId" to identity.visitorId,
                "createdAt" to FieldValue.serverTimestamp()
            )
        )
        batch.commit().awaitSocialResult()
        saveLocalRequestUpvoted(context, requestId, true)

        AnimeRequest(
            id = requestId,
            visitorId = identity.visitorId,
            visitorLabel = identity.visitorLabel,
            title = safeTitle,
            category = category,
            details = safeDetails,
            status = AnimeRequestStatus.PENDING,
            adminNote = "",
            upvoteCount = 1,
            createdAt = nowMs,
            expiresAt = nowMs + CommunityRepository.COMMUNITY_TTL_MS
        )
    }

    suspend fun toggleRequestUpvote(context: Context, requestId: String): Pair<Boolean, Int> =
        withContext(Dispatchers.IO) {
            val db = FirebaseCommunityClient.getFirestore(context)
                ?: throw IllegalStateException("Service communautaire indisponible.")
            val identity = VisitorIdentityManager.getOrCreateIdentity(context)
            val safeReqId = sanitizeId(requestId)
            val reqRef = db.collection("anime_requests").document(safeReqId)
            val upvoteRef = reqRef.collection("upvotes").document(identity.visitorId)

            val result = db.runTransaction { tx ->
                val reqSnap = tx.get(reqRef)
                if (!reqSnap.exists()) {
                    throw IllegalStateException("Cette suggestion n'existe plus.")
                }
                val currentVotes = (reqSnap.getLong("upvoteCount") ?: 0L).toInt().coerceAtLeast(0)
                val upSnap = tx.get(upvoteRef)

                if (upSnap.exists()) {
                    val nextCount = (currentVotes - 1).coerceAtLeast(0)
                    tx.delete(upvoteRef)
                    tx.update(
                        reqRef,
                        mapOf(
                            "upvoteCount" to nextCount,
                            "lastActorId" to identity.visitorId
                        )
                    )
                    false to nextCount
                } else {
                    val nextCount = currentVotes + 1
                    tx.set(
                        upvoteRef,
                        hashMapOf<String, Any?>(
                            "visitorId" to identity.visitorId,
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                    )
                    tx.update(
                        reqRef,
                        mapOf(
                            "upvoteCount" to nextCount,
                            "lastActorId" to identity.visitorId
                        )
                    )
                    true to nextCount
                }
            }.awaitSocialResult()

            saveLocalRequestUpvoted(context, safeReqId, result.first)
            result
        }

    // ---- Admin Publishing & Moderation ----

    suspend fun saveSocialPostAsAdmin(
        context: Context,
        draft: SocialPostDraft
    ): SocialPost = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase non configuré.")
        val safeTitle = cleanSingleLine(draft.title, 180)
        require(safeTitle.isNotEmpty()) { "Le titre est obligatoire." }
        val safeContent = draft.content.trim().take(3000)
        val safeImageUrl = cleanHttpsUrl(draft.imageUrl)
        val safeVideoUrl = cleanHttpsUrl(draft.videoUrl)
        if (draft.postType == SocialPostType.VIDEO) {
            require(safeVideoUrl.isNotBlank()) { "Ajoutez un lien vidéo HTTPS valide (MP4, Streamable, Catbox, YouTube…)." }
        }
        val safeWorkId = if (draft.linkedWorkId.isNotBlank()) sanitizeId(draft.linkedWorkId) else ""
        val safeWorkTitle = if (safeWorkId.isNotBlank()) cleanSingleLine(draft.linkedWorkTitle, 180) else ""
        val safeActionLabel = cleanSingleLine(draft.actionLabel, 60)
        val safeActionUrl = cleanHttpsUrl(draft.actionUrl)

        val isPollOrQuiz = draft.postType == SocialPostType.POLL || draft.postType == SocialPostType.QUIZ
        val cleanedOptions = if (isPollOrQuiz) {
            draft.pollOptions.map { cleanSingleLine(it, 100) }.filter { it.isNotEmpty() }.take(5)
        } else {
            emptyList()
        }
        if (isPollOrQuiz) {
            require(cleanedOptions.size >= 2) { "Ajoutez au moins 2 choix pour ce sondage/quiz." }
        }
        val safeCorrectIdx = if (draft.postType == SocialPostType.QUIZ) {
            draft.quizCorrectIndex.coerceIn(0, cleanedOptions.lastIndex)
        } else {
            -1
        }
        val safeExplanation = if (draft.postType == SocialPostType.QUIZ) {
            draft.quizExplanation.trim().take(600)
        } else {
            ""
        }

        val postId = draft.id?.let { sanitizeId(it) } ?: makeDocId("sp")
        val ref = db.collection("social_posts").document(postId)

        if (draft.id == null) {
            val counts = List(cleanedOptions.size) { 0 }
            val payload = hashMapOf<String, Any?>(
                "postType" to draft.postType.wireValue,
                "title" to safeTitle,
                "content" to safeContent,
                "imageUrl" to safeImageUrl,
                "videoUrl" to safeVideoUrl,
                "linkedWorkId" to safeWorkId,
                "linkedWorkTitle" to safeWorkTitle,
                "allowDownloadButton" to (safeWorkId.isNotBlank() && draft.allowDownloadButton),
                "actionLabel" to safeActionLabel,
                "actionUrl" to safeActionUrl,
                "pinned" to draft.pinned,
                "authorName" to "Admin Animstream",
                "pollOptions" to cleanedOptions,
                "pollCounts" to counts,
                "quizCorrectIndex" to safeCorrectIdx,
                "quizExplanation" to safeExplanation,
                "likeCount" to 0,
                "commentCount" to 0,
                "lastActorId" to "",
                "lastActionRef" to "",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            ref.set(payload).awaitSocialResult()
            val now = System.currentTimeMillis()
            SocialPost(
                id = postId,
                postType = draft.postType,
                title = safeTitle,
                content = safeContent,
                imageUrl = safeImageUrl,
                videoUrl = safeVideoUrl,
                linkedWorkId = safeWorkId,
                linkedWorkTitle = safeWorkTitle,
                allowDownloadButton = safeWorkId.isNotBlank() && draft.allowDownloadButton,
                actionLabel = safeActionLabel,
                actionUrl = safeActionUrl,
                pinned = draft.pinned,
                authorName = "Admin Animstream",
                pollOptions = cleanedOptions,
                pollCounts = counts,
                quizCorrectIndex = safeCorrectIdx,
                quizExplanation = safeExplanation,
                likeCount = 0,
                commentCount = 0,
                createdAt = now,
                updatedAt = now
            )
        } else {
            val existing = ref.get().awaitSocialResult()
            val oldCounts = (existing.get("pollCounts") as? List<*>)
                ?.map { (it as? Number)?.toInt()?.coerceAtLeast(0) ?: 0 }
                .orEmpty()
            val preservedCounts = if (isPollOrQuiz) {
                List(cleanedOptions.size) { idx -> oldCounts.getOrElse(idx) { 0 } }
            } else {
                emptyList()
            }
            ref.update(
                mapOf(
                    "postType" to draft.postType.wireValue,
                    "title" to safeTitle,
                    "content" to safeContent,
                    "imageUrl" to safeImageUrl,
                    "videoUrl" to safeVideoUrl,
                    "linkedWorkId" to safeWorkId,
                    "linkedWorkTitle" to safeWorkTitle,
                    "allowDownloadButton" to (safeWorkId.isNotBlank() && draft.allowDownloadButton),
                    "actionLabel" to safeActionLabel,
                    "actionUrl" to safeActionUrl,
                    "pinned" to draft.pinned,
                    "pollOptions" to cleanedOptions,
                    "pollCounts" to preservedCounts,
                    "quizCorrectIndex" to safeCorrectIdx,
                    "quizExplanation" to safeExplanation,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).awaitSocialResult()
            parseSocialPost(ref.get().awaitSocialResult())
        }
    }

    suspend fun togglePinSocialPostAsAdmin(context: Context, postId: String, pinned: Boolean) =
        withContext(Dispatchers.IO) {
            val db = FirebaseCommunityClient.getFirestore(context)
                ?: throw IllegalStateException("Firebase non configuré.")
            db.collection("social_posts")
                .document(sanitizeId(postId))
                .update(
                    mapOf(
                        "pinned" to pinned,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .awaitSocialResult()
        }

    suspend fun deleteSocialPostAsAdmin(context: Context, postId: String) =
        withContext(Dispatchers.IO) {
            val db = FirebaseCommunityClient.getFirestore(context)
                ?: throw IllegalStateException("Firebase non configuré.")
            db.collection("social_posts").document(sanitizeId(postId)).delete().awaitSocialResult()
        }

    suspend fun replyToSocialCommentAsAdmin(
        context: Context,
        postId: String,
        commentId: String,
        adminReply: String
    ) = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase non configuré.")
        val cleanReply = adminReply.trim().take(1000)
        require(cleanReply.isNotEmpty()) { "La réponse ne peut pas être vide." }
        db.collection("social_posts")
            .document(sanitizeId(postId))
            .collection("comments")
            .document(sanitizeId(commentId))
            .update(
                mapOf(
                    "adminReply" to cleanReply,
                    "adminRepliedAt" to FieldValue.serverTimestamp()
                )
            )
            .awaitSocialResult()
    }

    suspend fun deleteSocialCommentAsAdmin(
        context: Context,
        postId: String,
        commentId: String
    ) = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase non configuré.")
        val safePostId = sanitizeId(postId)
        val postRef = db.collection("social_posts").document(safePostId)
        val commentRef = postRef.collection("comments").document(sanitizeId(commentId))
        db.runTransaction { tx ->
            val postSnap = tx.get(postRef)
            val currentCount = (postSnap.getLong("commentCount") ?: 0L).toInt()
            tx.delete(commentRef)
            if (postSnap.exists()) {
                tx.update(
                    postRef,
                    mapOf(
                        "commentCount" to (currentCount - 1).coerceAtLeast(0),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
        }.awaitSocialResult()
    }

    suspend fun updateAnimeRequestStatusAsAdmin(
        context: Context,
        requestId: String,
        status: AnimeRequestStatus,
        adminNote: String
    ) = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase non configuré.")
        db.collection("anime_requests")
            .document(sanitizeId(requestId))
            .update(
                mapOf(
                    "status" to status.wireValue,
                    "adminNote" to adminNote.trim().take(400)
                )
            )
            .awaitSocialResult()
    }

    suspend fun deleteAnimeRequestAsAdmin(context: Context, requestId: String) =
        withContext(Dispatchers.IO) {
            val db = FirebaseCommunityClient.getFirestore(context)
                ?: throw IllegalStateException("Firebase non configuré.")
            val safeReqId = sanitizeId(requestId)
            val reqRef = db.collection("anime_requests").document(safeReqId)
            val upvotesSnap = runCatching {
                reqRef.collection("upvotes").limit(200).get().awaitSocialResult()
            }.getOrNull()
            if (upvotesSnap != null && !upvotesSnap.isEmpty) {
                upvotesSnap.documents.chunked(350).forEach { chunk ->
                    val batch = db.batch()
                    chunk.forEach { batch.delete(it.reference) }
                    batch.commit().awaitSocialResult()
                }
            }
            reqRef.delete().awaitSocialResult()
        }

    /**
     * Supprime physiquement de Firestore les commentaires Social et demandes/suggestions de plus de 10 jours,
     * en resynchronisant le compteur commentCount sur les publications concernées.
     */
    suspend fun purgeExpiredSocialDataAsAdmin(context: Context): Int = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext 0
        val nowMs = System.currentTimeMillis()
        val cutoffTs = Timestamp(Date(nowMs - CommunityRepository.COMMUNITY_TTL_MS))
        var deletedCount = 0

        // 1. Commentaires Social expirés (> 10 jours) sur chaque publication
        val postsSnap = runCatching {
            db.collection("social_posts")
                .whereIn("postType", SocialPostType.ALL_WIRE_VALUES)
                .limit(100)
                .get()
                .awaitSocialResult()
        }.getOrNull()

        postsSnap?.documents.orEmpty().forEach { postDoc ->
            val expiredComments = runCatching {
                postDoc.reference.collection("comments")
                    .whereLessThan("createdAt", cutoffTs)
                    .limit(200)
                    .get()
                    .awaitSocialResult()
            }.getOrNull()

            if (expiredComments != null && !expiredComments.isEmpty) {
                val removed = expiredComments.size()
                expiredComments.documents.chunked(350).forEach { chunk ->
                    val batch = db.batch()
                    chunk.forEach { batch.delete(it.reference) }
                    batch.commit().awaitSocialResult()
                }
                deletedCount += removed
                runCatching {
                    val freshPost = postDoc.reference.get().awaitSocialResult()
                    val currentCount = (freshPost.getLong("commentCount") ?: 0L).toInt()
                    val nextCount = (currentCount - removed).coerceAtLeast(0)
                    postDoc.reference.update(
                        mapOf(
                            "commentCount" to nextCount,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).awaitSocialResult()
                }
            }
        }

        // 2. Suggestions / demandes d'animés expirées (> 10 jours) + leurs upvotes
        val expiredRequests = runCatching {
            db.collection("anime_requests")
                .whereLessThan("createdAt", cutoffTs)
                .limit(100)
                .get()
                .awaitSocialResult()
        }.getOrNull()

        expiredRequests?.documents.orEmpty().forEach { reqDoc ->
            runCatching {
                val upvotes = reqDoc.reference.collection("upvotes").limit(200).get().awaitSocialResult()
                if (!upvotes.isEmpty) {
                    upvotes.documents.chunked(350).forEach { chunk ->
                        val batch = db.batch()
                        chunk.forEach { batch.delete(it.reference) }
                        batch.commit().awaitSocialResult()
                    }
                }
                reqDoc.reference.delete().awaitSocialResult()
                deletedCount++
            }
        }

        deletedCount
    }
}
