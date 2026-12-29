package com.cineflow.app.data.repository

import android.content.Context
import android.util.Log
import com.cineflow.app.BuildConfig
import com.cineflow.app.data.FirebaseCommunityClient
import com.cineflow.app.data.local.VisitorIdentityManager
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

private const val ANALYTICS_PREFS = "animstream_analytics_prefs"
private const val KEY_FIRST_SEEN_AT = "first_seen_at_ms"
private const val KEY_LAST_HEARTBEAT_DAY = "last_heartbeat_day"
private const val KEY_RATING_SUBMITTED = "rating_submitted"
private const val KEY_RATING_SNOOZED_UNTIL = "rating_snoozed_until_ms"
private const val KEY_TRACKED_DOWNLOADS = "tracked_downloads_keys"

private const val THREE_DAYS_MS = 3L * 24L * 60L * 60L * 1000L
private const val SNOOZE_MS = 48L * 60L * 60L * 1000L
private const val ACTIVE_WINDOW_MS = 7L * 24L * 60L * 60L * 1000L

data class AnalyticsUserItem(
    val visitorId: String,
    val visitorLabel: String,
    val platform: String,
    val appVersion: String,
    val firstSeenAt: Long,
    val lastActiveAt: Long,
    val lastDayKey: String,
    val activeDaysCount: Int,
    val watchedCount: Int,
    val downloadedCount: Int
)

data class AnalyticsDailyItem(
    val dayKey: String,
    val activeUsers: Int,
    val newUsers: Int,
    val watchedEpisodes: Int,
    val downloadedEpisodes: Int
)

data class AnalyticsWorkItem(
    val workId: String,
    val workTitle: String,
    val posterUrl: String,
    val watchCount: Int,
    val downloadCount: Int
)

data class AppRatingItem(
    val visitorId: String,
    val visitorLabel: String,
    val stars: Int,
    val comment: String,
    val platform: String,
    val appVersion: String,
    val createdAt: Long
)

data class PublishedRatingConfig(
    val enabled: Boolean = false,
    val averageRating: Double = 0.0,
    val totalRatings: Int = 0,
    val starCounts: List<Int> = listOf(0, 0, 0, 0, 0),
    val message: String = "",
    val publishedAt: Long = 0L
)

data class MonthlyAwardConfig(
    val monthKey: String,
    val winnerLabel: String,
    val winnerShortId: String,
    val platform: String,
    val winnerScore: Int,
    val message: String,
    val awardedAt: Long = 0L
)

data class AdminAnalyticsSnapshot(
    val users: List<AnalyticsUserItem> = emptyList(),
    val daily: List<AnalyticsDailyItem> = emptyList(),
    val works: List<AnalyticsWorkItem> = emptyList(),
    val ratings: List<AppRatingItem> = emptyList(),
    val publishedRating: PublishedRatingConfig = PublishedRatingConfig(),
    val monthlyAward: MonthlyAwardConfig? = null,
    val loadedAt: Long = System.currentTimeMillis()
) {
    val activeUsersCount: Int
        get() = users.count { System.currentTimeMillis() - it.lastActiveAt <= ACTIVE_WINDOW_MS }

    val inactiveUsersCount: Int
        get() = (users.size - activeUsersCount).coerceAtLeast(0)

    val androidUsersCount: Int
        get() = users.count { it.platform == "android" }

    val webUsersCount: Int
        get() = users.count { it.platform != "android" }

    val totalWatched: Int
        get() = works.sumOf { it.watchCount }

    val totalDownloaded: Int
        get() = works.sumOf { it.downloadCount }

    val starCounts: List<Int>
        get() {
            val counts = IntArray(5)
            ratings.forEach { r ->
                if (r.stars in 1..5) counts[r.stars - 1]++
            }
            return counts.toList()
        }

    val averageRating: Double
        get() {
            val valid = ratings.filter { it.stars in 1..5 }
            if (valid.isEmpty()) return 0.0
            return ((valid.sumOf { it.stars }.toDouble() / valid.size) * 100.0).roundToInt() / 100.0
        }

    val satisfactionRate: Int
        get() {
            val valid = ratings.filter { it.stars in 1..5 }
            if (valid.isEmpty()) return 0
            val happy = valid.count { it.stars >= 4 }
            return ((happy.toDouble() / valid.size) * 100.0).roundToInt()
        }
}

private data class AnalyticsFetchTuple(
    val usersSnap: com.google.firebase.firestore.QuerySnapshot,
    val dailySnap: com.google.firebase.firestore.QuerySnapshot,
    val worksSnap: com.google.firebase.firestore.QuerySnapshot,
    val ratingsSnap: com.google.firebase.firestore.QuerySnapshot,
    val published: PublishedRatingConfig,
    val monthlyAward: MonthlyAwardConfig?
)

private suspend fun <T> Task<T>.awaitAnalytics(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { err ->
        if (cont.isActive) cont.resumeWithException(err)
    }
}

object AnalyticsRepository {
    private const val COL_USERS = "analytics_users"
    private const val COL_DAILY = "analytics_daily"
    private const val COL_WORKS = "analytics_works"
    private const val COL_RATINGS = "app_ratings"
    private const val COL_APP_CONFIG = "app_config"
    private const val DOC_PUBLISHED_RATING = "published_rating"
    private const val DOC_MONTHLY_AWARD = "monthly_award"

    private const val TAG = "AnimstreamStats"
    private val sessionWatched = mutableSetOf<String>()
    private val writeMutex = Mutex()

    fun formatDayKey(nowMs: Long = System.currentTimeMillis()): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(nowMs))
    }

    fun formatMonthKey(nowMs: Long = System.currentTimeMillis()): String {
        val sdf = SimpleDateFormat("yyyy-MM", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(nowMs))
    }

    fun formatMonthLabelFr(monthKey: String): String {
        val parts = monthKey.split("-")
        if (parts.size != 2) return monthKey
        val months = listOf(
            "Janvier", "Février", "Mars", "Avril", "Mai", "Juin",
            "Juillet", "Août", "Septembre", "Octobre", "Novembre", "Décembre"
        )
        val mIdx = (parts[1].toIntOrNull() ?: 1) - 1
        return "${months.getOrElse(mIdx) { parts[1] }} ${parts[0]}"
    }

    fun buildDefaultMonthlyAwardMessage(winnerLabel: String, monthKey: String, score: Int): String {
        val safeName = winnerLabel.trim().take(50).ifBlank { "Utilisateur" }
        val monthLabel = formatMonthLabelFr(monthKey).lowercase(Locale.FRANCE)
        return "Félicitations $safeName ! Vous êtes l’utilisateur le plus actif d’Animstream en $monthLabel (${score.coerceAtLeast(0)} pts). Merci pour votre fidélité !"
    }

    fun formatShortDayLabel(dayKey: String): String {
        val parts = dayKey.split("-")
        if (parts.size != 3) return dayKey
        val months = listOf("jan", "fév", "mar", "avr", "mai", "jun", "jul", "aoû", "sep", "oct", "nov", "déc")
        val mIdx = (parts[1].toIntOrNull() ?: 1) - 1
        val dNum = parts[2].toIntOrNull() ?: 1
        val mLabel = months.getOrElse(mIdx) { parts[1] }
        return "$dNum $mLabel"
    }

    private fun cleanSingleLine(raw: String, maxLen: Int): String =
        raw.replace("\r", " ").replace("\n", " ").trim().take(maxLen)

    private fun cleanHttpsUrl(raw: String?): String {
        val cleaned = raw.orEmpty().replace("\r", "").replace("\n", "").trim().take(500)
        return if (cleaned.startsWith("https://")) cleaned else ""
    }

    private fun safeVersionName(): String =
        cleanSingleLine(BuildConfig.VERSION_NAME.ifBlank { "1.4.7" }, 30).ifBlank { "1.4.7" }

    private fun isNotFoundOrPermissionDenied(err: Throwable): Boolean {
        if (err is FirebaseFirestoreException &&
            (err.code == FirebaseFirestoreException.Code.NOT_FOUND ||
                err.code == FirebaseFirestoreException.Code.PERMISSION_DENIED)
        ) {
            return true
        }
        val msg = err.message.orEmpty()
        return msg.contains("No document to update", ignoreCase = true) ||
            msg.contains("PERMISSION_DENIED", ignoreCase = true) ||
            msg.contains("insufficient permissions", ignoreCase = true)
    }

    fun shouldShowRatingPrompt(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(ANALYTICS_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_RATING_SUBMITTED, false)) return false
        var firstSeen = prefs.getLong(KEY_FIRST_SEEN_AT, 0L)
        if (firstSeen <= 0L) {
            firstSeen = nowMs
            prefs.edit().putLong(KEY_FIRST_SEEN_AT, firstSeen).apply()
            return false
        }
        if (nowMs - firstSeen < THREE_DAYS_MS) return false
        val snoozedUntil = prefs.getLong(KEY_RATING_SNOOZED_UNTIL, 0L)
        return nowMs >= snoozedUntil
    }

    fun snoozeRatingPrompt(context: Context, nowMs: Long = System.currentTimeMillis()) {
        val prefs = context.applicationContext.getSharedPreferences(ANALYTICS_PREFS, Context.MODE_PRIVATE)
        prefs.edit().putLong(KEY_RATING_SNOOZED_UNTIL, nowMs + SNOOZE_MS).apply()
    }

    private fun markRatingSubmitted(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(ANALYTICS_PREFS, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_RATING_SUBMITTED, true).apply()
    }

    private suspend fun upsertUserDelta(
        db: FirebaseFirestore,
        context: Context,
        dayKey: String,
        activeDay: Boolean = false,
        watch: Boolean = false,
        download: Boolean = false
    ): Boolean {
        val identity = VisitorIdentityManager.getOrCreateIdentity(context)
        val ref = db.collection(COL_USERS).document(identity.visitorId)
        val updates = hashMapOf<String, Any>(
            "visitorLabel" to cleanSingleLine(identity.visitorLabel, 40).ifBlank { "Visiteur" },
            "platform" to "android",
            "appVersion" to safeVersionName(),
            "lastActiveAt" to FieldValue.serverTimestamp(),
            "lastDayKey" to dayKey
        )
        if (activeDay) updates["activeDaysCount"] = FieldValue.increment(1)
        if (watch) updates["watchedCount"] = FieldValue.increment(1)
        if (download) updates["downloadedCount"] = FieldValue.increment(1)

        return try {
            ref.update(updates).awaitAnalytics()
            false
        } catch (err: Throwable) {
            if (!isNotFoundOrPermissionDenied(err)) throw err
            val initial = hashMapOf<String, Any>(
                "visitorId" to identity.visitorId,
                "visitorLabel" to cleanSingleLine(identity.visitorLabel, 40).ifBlank { "Visiteur" },
                "platform" to "android",
                "appVersion" to safeVersionName(),
                "firstSeenAt" to FieldValue.serverTimestamp(),
                "lastActiveAt" to FieldValue.serverTimestamp(),
                "lastDayKey" to dayKey,
                "activeDaysCount" to 1,
                "watchedCount" to if (watch) 1 else 0,
                "downloadedCount" to if (download) 1 else 0
            )
            ref.set(initial).awaitAnalytics()
            true
        }
    }

    private suspend fun upsertDailyDelta(
        db: FirebaseFirestore,
        dayKey: String,
        activeUsers: Boolean = false,
        newUsers: Boolean = false,
        watched: Boolean = false,
        downloaded: Boolean = false
    ) {
        val ref = db.collection(COL_DAILY).document(dayKey)
        val updates = hashMapOf<String, Any>("updatedAt" to FieldValue.serverTimestamp())
        if (activeUsers) updates["activeUsers"] = FieldValue.increment(1)
        if (newUsers) updates["newUsers"] = FieldValue.increment(1)
        if (watched) updates["watchedEpisodes"] = FieldValue.increment(1)
        if (downloaded) updates["downloadedEpisodes"] = FieldValue.increment(1)

        try {
            ref.update(updates).awaitAnalytics()
        } catch (err: Throwable) {
            if (!isNotFoundOrPermissionDenied(err)) throw err
            val initial = hashMapOf<String, Any>(
                "dayKey" to dayKey,
                "activeUsers" to if (activeUsers) 1 else 0,
                "newUsers" to if (newUsers) 1 else 0,
                "watchedEpisodes" to if (watched) 1 else 0,
                "downloadedEpisodes" to if (downloaded) 1 else 0,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            ref.set(initial).awaitAnalytics()
        }
    }

    private suspend fun upsertWorkDelta(
        db: FirebaseFirestore,
        rawWorkId: String,
        rawWorkTitle: String,
        posterUrl: String?,
        watch: Boolean = false,
        download: Boolean = false
    ) {
        val workId = CommunityRepository.sanitizeId(rawWorkId)
        if (workId.isBlank()) return
        val workTitle = cleanSingleLine(rawWorkTitle, 180).ifBlank { workId }
        val safePoster = cleanHttpsUrl(posterUrl)
        val ref = db.collection(COL_WORKS).document(workId)

        val updates = hashMapOf<String, Any>(
            "workTitle" to workTitle,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        if (safePoster.isNotBlank()) updates["posterUrl"] = safePoster
        if (watch) updates["watchCount"] = FieldValue.increment(1)
        if (download) updates["downloadCount"] = FieldValue.increment(1)

        try {
            ref.update(updates).awaitAnalytics()
        } catch (err: Throwable) {
            if (!isNotFoundOrPermissionDenied(err)) throw err
            val initial = hashMapOf<String, Any>(
                "workId" to workId,
                "workTitle" to workTitle,
                "posterUrl" to safePoster,
                "watchCount" to if (watch) 1 else 0,
                "downloadCount" to if (download) 1 else 0,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            ref.set(initial).awaitAnalytics()
        }
    }

    suspend fun recordDailyHeartbeat(context: Context) = withContext(Dispatchers.IO) {
        val prefs = context.applicationContext.getSharedPreferences(ANALYTICS_PREFS, Context.MODE_PRIVATE)
        if (prefs.getLong(KEY_FIRST_SEEN_AT, 0L) <= 0L) {
            prefs.edit().putLong(KEY_FIRST_SEEN_AT, System.currentTimeMillis()).apply()
        }
        val dayKey = formatDayKey()
        if (prefs.getString(KEY_LAST_HEARTBEAT_DAY, null) == dayKey) return@withContext
        val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext
        writeMutex.withLock {
            if (prefs.getString(KEY_LAST_HEARTBEAT_DAY, null) == dayKey) return@withLock
            runCatching {
                val isNew = upsertUserDelta(db, context, dayKey, activeDay = true)
                upsertDailyDelta(db, dayKey, activeUsers = true, newUsers = isNew)
                prefs.edit().putString(KEY_LAST_HEARTBEAT_DAY, dayKey).apply()
            }.onFailure { err ->
                Log.w(TAG, "recordDailyHeartbeat failed: ${err.message}", err)
            }
        }
    }

    suspend fun syncVisitorNickname(context: Context) = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext
        val dayKey = formatDayKey()
        runCatching {
            upsertUserDelta(db, context, dayKey, activeDay = false)
        }.onFailure { err ->
            Log.w(TAG, "syncVisitorNickname failed: ${err.message}", err)
        }
    }

    suspend fun trackEpisodeWatched(
        context: Context,
        workId: String,
        workTitle: String,
        episodeKey: String,
        posterUrl: String?
    ) = withContext(Dispatchers.IO) {
        val dayKey = formatDayKey()
        val dedupe = "$dayKey::$episodeKey"
        synchronized(sessionWatched) {
            if (sessionWatched.contains(dedupe)) return@withContext
        }
        val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext
        writeMutex.withLock {
            synchronized(sessionWatched) {
                if (sessionWatched.contains(dedupe)) return@withLock
            }
            runCatching {
                upsertUserDelta(db, context, dayKey, watch = true)
                upsertDailyDelta(db, dayKey, watched = true)
                upsertWorkDelta(db, workId, workTitle, posterUrl, watch = true)
                synchronized(sessionWatched) {
                    sessionWatched.add(dedupe)
                }
            }.onFailure { err ->
                Log.w(TAG, "trackEpisodeWatched failed for $episodeKey: ${err.message}", err)
            }
        }
    }

    suspend fun trackEpisodeDownloaded(
        context: Context,
        workId: String,
        workTitle: String,
        episodeKey: String,
        posterUrl: String?
    ) = withContext(Dispatchers.IO) {
        val prefs = context.applicationContext.getSharedPreferences(ANALYTICS_PREFS, Context.MODE_PRIVATE)
        if (prefs.getStringSet(KEY_TRACKED_DOWNLOADS, emptySet()).orEmpty().contains(episodeKey)) {
            return@withContext
        }
        val dayKey = formatDayKey()
        val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext
        writeMutex.withLock {
            val tracked = prefs.getStringSet(KEY_TRACKED_DOWNLOADS, emptySet()).orEmpty().toMutableSet()
            if (tracked.contains(episodeKey)) return@withLock
            runCatching {
                upsertUserDelta(db, context, dayKey, download = true)
                upsertDailyDelta(db, dayKey, downloaded = true)
                upsertWorkDelta(db, workId, workTitle, posterUrl, download = true)
                tracked.add(episodeKey)
                val trimmed = if (tracked.size > 300) tracked.toList().takeLast(300).toSet() else tracked
                prefs.edit().putStringSet(KEY_TRACKED_DOWNLOADS, trimmed).apply()
            }.onFailure { err ->
                Log.w(TAG, "trackEpisodeDownloaded failed for $episodeKey: ${err.message}", err)
            }
        }
    }

    suspend fun trackBatchEpisodesDownloaded(
        context: Context,
        workId: String,
        workTitle: String,
        episodeKeys: List<String>,
        posterUrl: String?
    ) = withContext(Dispatchers.IO) {
        if (episodeKeys.isEmpty()) return@withContext
        for (epKey in episodeKeys.distinct()) {
            trackEpisodeDownloaded(context, workId, workTitle, epKey, posterUrl)
        }
    }

    /**
     * Rattrape les épisodes déjà terminés localement qui n'ont jamais été comptabilisés
     * (ex: échecs silencieux avant le correctif PERMISSION_DENIED sur update()).
     */
    suspend fun syncCompletedDownloadsBackfill(context: Context, maxPerRun: Int = 40) =
        withContext(Dispatchers.IO) {
            val prefs = context.applicationContext.getSharedPreferences(ANALYTICS_PREFS, Context.MODE_PRIVATE)
            val alreadyTracked = prefs.getStringSet(KEY_TRACKED_DOWNLOADS, emptySet()).orEmpty()
            val allLocal = runCatching {
                com.cineflow.app.data.local.AppDatabase.getDatabase(context)
                    .downloadDao()
                    .getAllDownloadsSync()
            }.getOrDefault(emptyList())
            val pending = allLocal
                .filter {
                    it.status == com.cineflow.app.data.local.DownloadStatus.COMPLETED.name &&
                        it.id.isNotBlank() &&
                        it.id !in alreadyTracked
                }
                .take(maxPerRun.coerceAtLeast(1))
            for (entity in pending) {
                val workId = entity.id.substringBefore("::S")
                    .ifBlank { entity.filmId.ifBlank { entity.title } }
                trackEpisodeDownloaded(
                    context = context,
                    workId = workId,
                    workTitle = entity.title,
                    episodeKey = entity.id,
                    posterUrl = entity.posterUrl
                )
            }
        }

    suspend fun submitAppRating(
        context: Context,
        stars: Int,
        comment: String
    ): Unit = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase non configuré.")
        val identity = VisitorIdentityManager.getOrCreateIdentity(context)
        val safeStars = stars.coerceIn(1, 5)
        val safeComment = comment.replace("\r", "").trim().take(500)
        val payload = hashMapOf<String, Any>(
            "visitorId" to identity.visitorId,
            "visitorLabel" to cleanSingleLine(identity.visitorLabel, 40).ifBlank { "Visiteur" },
            "stars" to safeStars,
            "comment" to safeComment,
            "platform" to "android",
            "appVersion" to safeVersionName(),
            "createdAt" to FieldValue.serverTimestamp()
        )
        try {
            db.collection(COL_RATINGS).document(identity.visitorId).set(payload).awaitAnalytics()
            markRatingSubmitted(context)
        } catch (err: Throwable) {
            if (err is FirebaseFirestoreException && err.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                markRatingSubmitted(context)
                return@withContext
            }
            throw err
        }
    }

    @Volatile
    private var cachedPublishedRating: PublishedRatingConfig? = null

    @Volatile
    private var cachedPublishedRatingAtMs: Long = 0L

    private const val PUBLISHED_RATING_TTL_MS = 30L * 60L * 1000L

    suspend fun fetchPublishedRating(
        context: Context,
        forceRefresh: Boolean = false
    ): PublishedRatingConfig = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cached = cachedPublishedRating
        if (!forceRefresh && cached != null && (now - cachedPublishedRatingAtMs) in 0L until PUBLISHED_RATING_TTL_MS) {
            return@withContext cached
        }
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: return@withContext cached ?: PublishedRatingConfig()
        runCatching {
            val snap = db.collection(COL_APP_CONFIG).document(DOC_PUBLISHED_RATING).get().awaitAnalytics()
            val cfg = if (!snap.exists()) {
                PublishedRatingConfig()
            } else {
                val rawCounts = (snap.get("starCounts") as? List<*>)
                    ?.map { (it as? Number)?.toInt()?.coerceAtLeast(0) ?: 0 }
                    .orEmpty()
                val padded = List(5) { idx -> rawCounts.getOrElse(idx) { 0 } }
                PublishedRatingConfig(
                    enabled = snap.getBoolean("enabled") ?: false,
                    averageRating = (snap.getDouble("averageRating") ?: 0.0).coerceIn(0.0, 5.0),
                    totalRatings = (snap.getLong("totalRatings") ?: 0L).toInt().coerceAtLeast(0),
                    starCounts = padded,
                    message = cleanSingleLine(snap.getString("message").orEmpty(), 300),
                    publishedAt = snap.getTimestamp("publishedAt")?.toDate()?.time ?: 0L
                )
            }
            cachedPublishedRating = cfg
            cachedPublishedRatingAtMs = System.currentTimeMillis()
            cfg
        }.getOrElse { cached ?: PublishedRatingConfig() }
    }

    suspend fun fetchMonthlyAwardConfig(context: Context): MonthlyAwardConfig? = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext null
        runCatching {
            val snap = db.collection(COL_APP_CONFIG).document(DOC_MONTHLY_AWARD).get().awaitAnalytics()
            if (!snap.exists()) return@runCatching null
            val monthKey = snap.getString("monthKey").orEmpty()
            if (!Regex("^\\d{4}-\\d{2}$").matches(monthKey)) return@runCatching null
            MonthlyAwardConfig(
                monthKey = monthKey,
                winnerLabel = cleanSingleLine(snap.getString("winnerLabel").orEmpty(), 60).ifBlank { "Utilisateur" },
                winnerShortId = cleanSingleLine(snap.getString("winnerShortId").orEmpty(), 8),
                platform = if (snap.getString("platform") == "android") "android" else "web",
                winnerScore = (snap.getLong("winnerScore") ?: 0L).toInt().coerceAtLeast(0),
                message = cleanSingleLine(snap.getString("message").orEmpty(), 500),
                awardedAt = snap.getTimestamp("awardedAt")?.toDate()?.time ?: 0L
            )
        }.getOrNull()
    }

    suspend fun fetchAdminSnapshot(context: Context): AdminAnalyticsSnapshot = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase non configuré.")

        val (usersSnap, dailySnap, worksSnap, ratingsSnap, published, monthlyAward) = coroutineScope {
            val usersDef = async { db.collection(COL_USERS).limit(500).get().awaitAnalytics() }
            val dailyDef = async {
                db.collection(COL_DAILY)
                    .orderBy("dayKey", Query.Direction.DESCENDING)
                    .limit(60)
                    .get()
                    .awaitAnalytics()
            }
            val worksDef = async { db.collection(COL_WORKS).limit(250).get().awaitAnalytics() }
            val ratingsDef = async { db.collection(COL_RATINGS).limit(300).get().awaitAnalytics() }
            val publishedDef = async { fetchPublishedRating(context) }
            val monthlyAwardDef = async { fetchMonthlyAwardConfig(context) }
            AnalyticsFetchTuple(
                usersDef.await(),
                dailyDef.await(),
                worksDef.await(),
                ratingsDef.await(),
                publishedDef.await(),
                monthlyAwardDef.await()
            )
        }

        val users = usersSnap.documents.map { doc ->
            AnalyticsUserItem(
                visitorId = doc.getString("visitorId") ?: doc.id,
                visitorLabel = doc.getString("visitorLabel").orEmpty().ifBlank { "Visiteur" },
                platform = if (doc.getString("platform") == "android") "android" else "web",
                appVersion = doc.getString("appVersion").orEmpty(),
                firstSeenAt = doc.getTimestamp("firstSeenAt")?.toDate()?.time ?: 0L,
                lastActiveAt = doc.getTimestamp("lastActiveAt")?.toDate()?.time ?: 0L,
                lastDayKey = doc.getString("lastDayKey").orEmpty(),
                activeDaysCount = (doc.getLong("activeDaysCount") ?: 1L).toInt().coerceAtLeast(1),
                watchedCount = (doc.getLong("watchedCount") ?: 0L).toInt().coerceAtLeast(0),
                downloadedCount = (doc.getLong("downloadedCount") ?: 0L).toInt().coerceAtLeast(0)
            )
        }

        val daily = dailySnap.documents.map { doc ->
            AnalyticsDailyItem(
                dayKey = doc.getString("dayKey") ?: doc.id,
                activeUsers = (doc.getLong("activeUsers") ?: 0L).toInt().coerceAtLeast(0),
                newUsers = (doc.getLong("newUsers") ?: 0L).toInt().coerceAtLeast(0),
                watchedEpisodes = (doc.getLong("watchedEpisodes") ?: 0L).toInt().coerceAtLeast(0),
                downloadedEpisodes = (doc.getLong("downloadedEpisodes") ?: 0L).toInt().coerceAtLeast(0)
            )
        }

        val works = worksSnap.documents.map { doc ->
            AnalyticsWorkItem(
                workId = doc.getString("workId") ?: doc.id,
                workTitle = doc.getString("workTitle").orEmpty().ifBlank { doc.id },
                posterUrl = cleanHttpsUrl(doc.getString("posterUrl")),
                watchCount = (doc.getLong("watchCount") ?: 0L).toInt().coerceAtLeast(0),
                downloadCount = (doc.getLong("downloadCount") ?: 0L).toInt().coerceAtLeast(0)
            )
        }

        val ratings = ratingsSnap.documents.map { doc ->
            AppRatingItem(
                visitorId = doc.getString("visitorId") ?: doc.id,
                visitorLabel = doc.getString("visitorLabel").orEmpty().ifBlank { "Visiteur" },
                stars = (doc.getLong("stars") ?: 0L).toInt().coerceIn(1, 5),
                comment = doc.getString("comment").orEmpty(),
                platform = if (doc.getString("platform") == "android") "android" else "web",
                appVersion = doc.getString("appVersion").orEmpty(),
                createdAt = doc.getTimestamp("createdAt")?.toDate()?.time ?: 0L
            )
        }.sortedByDescending { it.createdAt }

        AdminAnalyticsSnapshot(
            users = users,
            daily = daily,
            works = works,
            ratings = ratings,
            publishedRating = published,
            monthlyAward = monthlyAward,
            loadedAt = System.currentTimeMillis()
        )
    }

    suspend fun publishRatingSnapshotAsAdmin(
        context: Context,
        averageRating: Double,
        totalRatings: Int,
        starCounts: List<Int>,
        message: String,
        enabled: Boolean
    ): PublishedRatingConfig = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase non configuré.")
        val safeCounts = List(5) { idx -> starCounts.getOrElse(idx) { 0 }.coerceAtLeast(0) }
        val safeAvg = ((averageRating.coerceIn(0.0, 5.0)) * 100.0).roundToInt() / 100.0
        val safeTotal = totalRatings.coerceAtLeast(0)
        val safeMsg = cleanSingleLine(message, 300)

        val payload = hashMapOf<String, Any>(
            "enabled" to enabled,
            "averageRating" to safeAvg,
            "totalRatings" to safeTotal,
            "starCounts" to safeCounts,
            "message" to safeMsg,
            "publishedAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        db.collection(COL_APP_CONFIG).document(DOC_PUBLISHED_RATING).set(payload).awaitAnalytics()
        PublishedRatingConfig(
            enabled = enabled,
            averageRating = safeAvg,
            totalRatings = safeTotal,
            starCounts = safeCounts,
            message = safeMsg,
            publishedAt = System.currentTimeMillis()
        )
    }

    suspend fun sendMonthlyAwardNotificationAsAdmin(
        context: Context,
        winner: AnalyticsUserItem,
        winnerScore: Int,
        monthKey: String,
        message: String
    ): MonthlyAwardConfig = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase non configuré.")
        val safeVisitorId = winner.visitorId.trim().replace(Regex("[^a-zA-Z0-9_\\-]"), "").take(128)
        require(safeVisitorId.length >= 16) { "Identifiant utilisateur invalide." }
        val safeMessage = cleanSingleLine(message, 500)
        require(safeMessage.isNotBlank()) { "Le message ne peut pas être vide." }

        val safeMonthKey = if (Regex("^\\d{4}-\\d{2}$").matches(monthKey)) monthKey else formatMonthKey()
        val notificationId = "monthly_award_$safeMonthKey"
        val monthLabel = formatMonthLabelFr(safeMonthKey)
        val winnerLabel = cleanSingleLine(winner.visitorLabel, 60).ifBlank { "Utilisateur" }
        val winnerShortId = safeVisitorId.takeLast(4)
        val safeScore = winnerScore.coerceAtLeast(0)
        val safePlatform = if (winner.platform == "android") "android" else "web"
        val expiresAt = com.google.firebase.Timestamp(Date(System.currentTimeMillis() + 30L * 24L * 60L * 60L * 1000L))

        val notifRef = db.collection("visitors").document(safeVisitorId).collection("notifications").document(notificationId)
        val configRef = db.collection(COL_APP_CONFIG).document(DOC_MONTHLY_AWARD)

        val notifPayload = hashMapOf<String, Any>(
            "visitorId" to safeVisitorId,
            "reportId" to notificationId,
            "workId" to "monthly_award",
            "workTitle" to "Utilisateur du mois",
            "episodeLabel" to monthLabel,
            "message" to safeMessage,
            "read" to false,
            "createdAt" to FieldValue.serverTimestamp(),
            "expiresAt" to expiresAt
        )
        val configPayload = hashMapOf<String, Any>(
            "monthKey" to safeMonthKey,
            "winnerLabel" to winnerLabel,
            "winnerShortId" to winnerShortId,
            "platform" to safePlatform,
            "winnerScore" to safeScore,
            "message" to safeMessage,
            "awardedAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )

        db.batch()
            .set(notifRef, notifPayload)
            .set(configRef, configPayload)
            .commit()
            .awaitAnalytics()

        MonthlyAwardConfig(
            monthKey = safeMonthKey,
            winnerLabel = winnerLabel,
            winnerShortId = winnerShortId,
            platform = safePlatform,
            winnerScore = safeScore,
            message = safeMessage,
            awardedAt = System.currentTimeMillis()
        )
    }

    suspend fun deleteAnalyticsUserAsAdmin(
        context: Context,
        visitorId: String
    ) = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase non configuré.")
        val safeVisitorId = visitorId.trim().replace(Regex("[^a-zA-Z0-9_\\-]"), "").take(128)
        require(safeVisitorId.length >= 16) { "Identifiant utilisateur invalide." }
        db.collection(COL_USERS)
            .document(safeVisitorId)
            .delete()
            .awaitAnalytics()
    }
}
