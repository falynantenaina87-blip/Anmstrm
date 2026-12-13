package com.cineflow.app.data.local

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

enum class DownloadStatus {
    QUEUED,
    DETECTING,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    ERROR
}

@Entity(tableName = "downloaded_episodes")
data class DownloadedEpisodeEntity(
    @PrimaryKey val id: String,
    val filmId: String,
    val title: String,
    val episodeTitle: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val language: String,
    val serverName: String,
    val posterUrl: String,
    val iframeUrl: String,
    val fallbackLecteursJson: String = "[]",
    val targetQuality: String = "Auto",
    val streamUrl: String = "",
    val referer: String = "",
    val userAgent: String = "",
    val origin: String = "",
    val cookie: String = "",
    val localFilePath: String = "",
    val fileSize: String = "",
    val progress: Int = 0,
    val status: String = DownloadStatus.QUEUED.name,
    val errorMessage: String = "",
    val downloadDate: Long = System.currentTimeMillis(),
    val preDetectStatus: String = "IDLE",
    val detectedQualities: String = ""
)

@Entity(tableName = "playback_progress")
data class PlaybackProgressEntity(
    @PrimaryKey val episodeKey: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "watch_history")
data class WatchHistoryEntity(
    @PrimaryKey val workId: String,
    val episodeKey: String,
    val titreSerie: String,
    val posterUrl: String = "",
    val episodeTitle: String = "",
    val seasonNumber: Int = 1,
    val episodeNumber: Int = 1,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "favorite_works")
data class FavoriteWorkEntity(
    @PrimaryKey val workId: String,
    val titreSerie: String,
    val mediaType: String = "anime",
    val posterUrl: String = "",
    val releaseYear: Int = 0,
    val seasonsCount: Int = 1,
    val addedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "cached_works",
    indices = [
        Index(value = ["mediaType"]),
        Index(value = ["titreSerie"]),
        Index(value = ["mediaType", "titreSerie"]),
        Index(value = ["cleTri"])
    ]
)
data class CachedWorkEntity(
    @PrimaryKey val id: String,
    val mediaType: String,
    val titreSerie: String,
    val originalTitle: String = "",
    val posterUrl: String = "",
    val backdropUrl: String = "",
    val synopsis: String = "",
    val releaseYear: Int = 0,
    val rating: Double = 0.0,
    val genres: String = "",
    val duration: String = "",
    val tmdbId: Int? = null,
    val totalEpisodes: Int = 0,
    val seasonsCount: Int = 1,
    val cleTri: String = "",
    val hasExplicitYear: Boolean = false,
    val episodesCached: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "cached_episodes",
    indices = [Index(value = ["workId"])]
)
data class CachedEpisodeEntity(
    @PrimaryKey val key: String,
    val workId: String,
    val titreSerie: String,
    val saison: Int,
    val episode: Int,
    val cleTri: String,
    val episodeTitle: String,
    val synopsis: String = "",
    val duration: String = "",
    val availableLanguages: String = "",
    val sourceFilmIds: String = "",
    val codeEpisode: String? = null
)

@Dao
interface CachedWorkDao {
    @Query("SELECT * FROM cached_works ORDER BY titreSerie COLLATE NOCASE ASC")
    suspend fun getAllAtoZ(): List<CachedWorkEntity>

    @Query("SELECT * FROM cached_works WHERE mediaType = :mediaType ORDER BY titreSerie COLLATE NOCASE ASC")
    suspend fun getByTypeAtoZ(mediaType: String): List<CachedWorkEntity>

    @Query("SELECT * FROM cached_works ORDER BY titreSerie COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun getAllPaged(limit: Int, offset: Int): List<CachedWorkEntity>

    @Query("SELECT * FROM cached_works WHERE mediaType = :mediaType ORDER BY titreSerie COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun getByTypePaged(mediaType: String, limit: Int, offset: Int): List<CachedWorkEntity>

    @Query("SELECT * FROM cached_works WHERE titreSerie LIKE '%' || :query || '%' OR originalTitle LIKE '%' || :query || '%' ORDER BY CASE WHEN titreSerie LIKE :query || '%' THEN 0 ELSE 1 END, titreSerie COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun searchAll(query: String, limit: Int = 80, offset: Int = 0): List<CachedWorkEntity>

    @Query("SELECT * FROM cached_works WHERE mediaType = :mediaType AND (titreSerie LIKE '%' || :query || '%' OR originalTitle LIKE '%' || :query || '%') ORDER BY CASE WHEN titreSerie LIKE :query || '%' THEN 0 ELSE 1 END, titreSerie COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun searchByType(query: String, mediaType: String, limit: Int = 80, offset: Int = 0): List<CachedWorkEntity>

    @Query("SELECT * FROM cached_works WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): CachedWorkEntity?

    @Query("SELECT COUNT(*) FROM cached_works")
    suspend fun countAll(): Int

    @Query("SELECT COUNT(*) FROM cached_works WHERE mediaType = :mediaType")
    suspend fun countByType(mediaType: String): Int

    @Query("SELECT COUNT(*) FROM cached_works WHERE posterUrl != ''")
    suspend fun countWithPoster(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(works: List<CachedWorkEntity>)

    @Query("UPDATE cached_works SET totalEpisodes = :totalEpisodes, seasonsCount = :seasonsCount, episodesCached = :episodesCached, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateEpisodesCachedMeta(
        id: String,
        totalEpisodes: Int,
        seasonsCount: Int,
        episodesCached: Boolean = true,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query(
        "UPDATE cached_works SET " +
            "posterUrl = CASE WHEN :posterUrl != '' THEN :posterUrl ELSE posterUrl END, " +
            "backdropUrl = CASE WHEN :backdropUrl != '' THEN :backdropUrl ELSE backdropUrl END, " +
            "synopsis = CASE WHEN synopsis = '' AND :synopsis != '' THEN :synopsis ELSE synopsis END, " +
            "tmdbId = COALESCE(tmdbId, :tmdbId), " +
            "rating = CASE WHEN rating <= 0.0 AND :rating > 0.0 THEN :rating ELSE rating END, " +
            "releaseYear = CASE WHEN :releaseYear > 1900 THEN :releaseYear ELSE releaseYear END, " +
            "updatedAt = :updatedAt " +
            "WHERE id = :id"
    )
    suspend fun updateEnrichedMetadata(
        id: String,
        posterUrl: String,
        backdropUrl: String,
        synopsis: String,
        tmdbId: Int?,
        rating: Double,
        releaseYear: Int,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE cached_works SET originalTitle = :originalTitle WHERE id = :id AND (originalTitle = '' OR originalTitle IS NULL)")
    suspend fun updateOriginalTitleIfBlank(id: String, originalTitle: String)

    @Query("DELETE FROM cached_works WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM cached_works")
    suspend fun clearAll()
}

@Dao
interface CachedEpisodeDao {
    @Query("SELECT * FROM cached_episodes WHERE workId = :workId ORDER BY saison ASC, episode ASC, cleTri ASC")
    suspend fun getEpisodesForWork(workId: String): List<CachedEpisodeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEpisodes(episodes: List<CachedEpisodeEntity>)

    @Query("DELETE FROM cached_episodes WHERE workId = :workId")
    suspend fun deleteForWork(workId: String)

    @Query("DELETE FROM cached_episodes")
    suspend fun clearAll()
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloaded_episodes ORDER BY seasonNumber ASC, episodeNumber ASC")
    fun getAllDownloads(): Flow<List<DownloadedEpisodeEntity>>

    @Query("SELECT * FROM downloaded_episodes")
    suspend fun getAllDownloadsSync(): List<DownloadedEpisodeEntity>

    @Query("SELECT * FROM downloaded_episodes WHERE id = :id LIMIT 1")
    suspend fun getDownloadById(id: String): DownloadedEpisodeEntity?

    @Query("SELECT * FROM downloaded_episodes WHERE status IN ('QUEUED', 'DETECTING', 'DOWNLOADING') ORDER BY downloadDate ASC")
    suspend fun getPendingDownloads(): List<DownloadedEpisodeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDownload(episode: DownloadedEpisodeEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDownloads(episodes: List<DownloadedEpisodeEntity>)

    @Query("UPDATE downloaded_episodes SET status = :status, progress = :progress, streamUrl = :streamUrl, localFilePath = :localPath, referer = :referer, userAgent = :userAgent, origin = :origin, cookie = :cookie, language = CASE WHEN :language != '' THEN :language ELSE language END, serverName = CASE WHEN :serverName != '' THEN :serverName ELSE serverName END, errorMessage = '' WHERE id = :id")
    suspend fun updateDownloadState(
        id: String,
        status: String,
        progress: Int,
        streamUrl: String = "",
        localPath: String = "",
        referer: String = "",
        userAgent: String = "",
        origin: String = "",
        cookie: String = "",
        language: String = "",
        serverName: String = ""
    )

    @Query("UPDATE downloaded_episodes SET status = :status, progress = :progress, errorMessage = '' WHERE id = :id")
    suspend fun updateProgress(id: String, status: String, progress: Int)

    @Query("UPDATE downloaded_episodes SET status = :status, progress = :progress, fileSize = CASE WHEN :fileSize != '' THEN :fileSize ELSE fileSize END, errorMessage = '' WHERE id = :id")
    suspend fun updateProgressAndSize(id: String, status: String, progress: Int, fileSize: String)

    @Query("UPDATE downloaded_episodes SET status = :status, errorMessage = '' WHERE id = :id")
    suspend fun updateStatusKeepProgress(id: String, status: String)

    @Query("UPDATE downloaded_episodes SET status = :status, progress = :progress, errorMessage = :errorMessage WHERE id = :id")
    suspend fun updateError(id: String, status: String, progress: Int, errorMessage: String)

    @Query("UPDATE downloaded_episodes SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: String, status: String)

    @Query("UPDATE downloaded_episodes SET preDetectStatus = :preDetectStatus WHERE id = :id")
    suspend fun updatePreDetectStatus(id: String, preDetectStatus: String)

    @Query("UPDATE downloaded_episodes SET preDetectStatus = :preDetectStatus, detectedQualities = :detectedQualities, streamUrl = :streamUrl, referer = :referer, userAgent = :userAgent, origin = :origin, cookie = :cookie, language = CASE WHEN :language != '' THEN :language ELSE language END, serverName = CASE WHEN :serverName != '' THEN :serverName ELSE serverName END WHERE id = :id")
    suspend fun updatePreDetectionResult(
        id: String,
        preDetectStatus: String,
        detectedQualities: String,
        streamUrl: String,
        referer: String,
        userAgent: String,
        origin: String,
        cookie: String,
        language: String = "",
        serverName: String = ""
    )

    @Query("DELETE FROM downloaded_episodes WHERE id = :id")
    suspend fun deleteDownload(id: String)
}

@Dao
interface PlaybackProgressDao {
    @Query("SELECT * FROM playback_progress WHERE episodeKey = :episodeKey LIMIT 1")
    suspend fun getProgress(episodeKey: String): PlaybackProgressEntity?

    @Query("SELECT * FROM playback_progress ORDER BY updatedAt DESC")
    fun getAllProgress(): Flow<List<PlaybackProgressEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveProgress(progress: PlaybackProgressEntity)
}

@Dao
interface WatchHistoryDao {
    @Query("SELECT * FROM watch_history ORDER BY updatedAt DESC LIMIT 20")
    fun observeRecentHistory(): Flow<List<WatchHistoryEntity>>

    @Query("SELECT * FROM watch_history WHERE workId = :workId LIMIT 1")
    suspend fun getByWorkId(workId: String): WatchHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: WatchHistoryEntity)

    @Query("UPDATE watch_history SET positionMs = :positionMs, durationMs = :durationMs, updatedAt = :updatedAt WHERE episodeKey = :episodeKey")
    suspend fun updatePositionForEpisode(
        episodeKey: String,
        positionMs: Long,
        durationMs: Long,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("DELETE FROM watch_history WHERE workId = :workId")
    suspend fun deleteByWorkId(workId: String)
}

@Dao
interface FavoriteWorkDao {
    @Query("SELECT * FROM favorite_works ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<FavoriteWorkEntity>>

    @Query("SELECT workId FROM favorite_works")
    suspend fun getAllIds(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: FavoriteWorkEntity)

    @Query("DELETE FROM favorite_works WHERE workId = :workId")
    suspend fun deleteByWorkId(workId: String)
}

@Database(
    entities = [
        DownloadedEpisodeEntity::class,
        PlaybackProgressEntity::class,
        CachedWorkEntity::class,
        CachedEpisodeEntity::class,
        WatchHistoryEntity::class,
        FavoriteWorkEntity::class
    ],
    version = 10,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
    abstract fun playbackProgressDao(): PlaybackProgressDao
    abstract fun cachedWorkDao(): CachedWorkDao
    abstract fun cachedEpisodeDao(): CachedEpisodeDao
    abstract fun watchHistoryDao(): WatchHistoryDao
    abstract fun favoriteWorkDao(): FavoriteWorkDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_9_10 = object : androidx.room.migration.Migration(9, 10) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `watch_history` (" +
                        "`workId` TEXT NOT NULL PRIMARY KEY, " +
                        "`episodeKey` TEXT NOT NULL, " +
                        "`titreSerie` TEXT NOT NULL, " +
                        "`posterUrl` TEXT NOT NULL DEFAULT '', " +
                        "`episodeTitle` TEXT NOT NULL DEFAULT '', " +
                        "`seasonNumber` INTEGER NOT NULL DEFAULT 1, " +
                        "`episodeNumber` INTEGER NOT NULL DEFAULT 1, " +
                        "`positionMs` INTEGER NOT NULL DEFAULT 0, " +
                        "`durationMs` INTEGER NOT NULL DEFAULT 0, " +
                        "`updatedAt` INTEGER NOT NULL DEFAULT 0)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `favorite_works` (" +
                        "`workId` TEXT NOT NULL PRIMARY KEY, " +
                        "`titreSerie` TEXT NOT NULL, " +
                        "`mediaType` TEXT NOT NULL DEFAULT 'anime', " +
                        "`posterUrl` TEXT NOT NULL DEFAULT '', " +
                        "`releaseYear` INTEGER NOT NULL DEFAULT 0, " +
                        "`seasonsCount` INTEGER NOT NULL DEFAULT 1, " +
                        "`addedAt` INTEGER NOT NULL DEFAULT 0)"
                )
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "cineflow_local.db"
                )
                    .addMigrations(MIGRATION_9_10)
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
