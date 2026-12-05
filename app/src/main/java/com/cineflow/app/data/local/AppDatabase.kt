package com.cineflow.app.data.local

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

enum class DownloadStatus {
    QUEUED,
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
    val downloadDate: Long = System.currentTimeMillis()
)

@Entity(tableName = "playback_progress")
data class PlaybackProgressEntity(
    @PrimaryKey val episodeKey: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long = System.currentTimeMillis()
)

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloaded_episodes ORDER BY seasonNumber ASC, episodeNumber ASC")
    fun getAllDownloads(): Flow<List<DownloadedEpisodeEntity>>

    @Query("SELECT * FROM downloaded_episodes")
    suspend fun getAllDownloadsSync(): List<DownloadedEpisodeEntity>

    @Query("SELECT * FROM downloaded_episodes WHERE id = :id LIMIT 1")
    suspend fun getDownloadById(id: String): DownloadedEpisodeEntity?

    @Query("SELECT * FROM downloaded_episodes WHERE status IN ('QUEUED', 'DOWNLOADING') ORDER BY downloadDate ASC")
    suspend fun getPendingDownloads(): List<DownloadedEpisodeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDownload(episode: DownloadedEpisodeEntity)

    @Query("UPDATE downloaded_episodes SET status = :status, progress = :progress, streamUrl = :streamUrl, localFilePath = :localPath, referer = :referer, userAgent = :userAgent, origin = :origin, cookie = :cookie, errorMessage = '' WHERE id = :id")
    suspend fun updateDownloadState(
        id: String,
        status: String,
        progress: Int,
        streamUrl: String = "",
        localPath: String = "",
        referer: String = "",
        userAgent: String = "",
        origin: String = "",
        cookie: String = ""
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

    @Query("DELETE FROM downloaded_episodes WHERE id = :id")
    suspend fun deleteDownload(id: String)
}

@Dao
interface PlaybackProgressDao {
    @Query("SELECT * FROM playback_progress WHERE episodeKey = :episodeKey LIMIT 1")
    suspend fun getProgress(episodeKey: String): PlaybackProgressEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveProgress(progress: PlaybackProgressEntity)
}

@Database(
    entities = [DownloadedEpisodeEntity::class, PlaybackProgressEntity::class],
    version = 6,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
    abstract fun playbackProgressDao(): PlaybackProgressDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "cineflow_local.db"
                ).fallbackToDestructiveMigration().build()
                INSTANCE = instance
                instance
            }
        }
    }
}
