package com.listener.core.di

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.listener.data.local.db.ListenerDatabase
import com.listener.data.local.db.dao.ChunkSettingsDao
import com.listener.data.local.db.dao.FolderDao
import com.listener.data.local.db.dao.LearningProgressDao
import com.listener.data.local.db.dao.LocalFileDao
import com.listener.data.local.db.dao.PlaylistDao
import com.listener.data.local.db.dao.PodcastDao
import com.listener.data.local.db.dao.RecentLearningDao
import com.listener.data.local.db.dao.RecordingDao
import com.listener.data.local.db.dao.TranscriptionDao
import com.listener.data.local.db.dao.TranscriptionQueueDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    private val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE subscribed_podcasts ADD COLUMN description TEXT")
        }
    }

    private val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE subscribed_podcasts ADD COLUMN orderIndex INTEGER NOT NULL DEFAULT 0")
        }
    }

    private val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS folders (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    name TEXT NOT NULL,
                    createdAt INTEGER NOT NULL,
                    updatedAt INTEGER NOT NULL
                )
            """)
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS folder_items (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    folderId INTEGER NOT NULL,
                    sourceId TEXT NOT NULL,
                    sourceType TEXT NOT NULL,
                    orderIndex INTEGER NOT NULL,
                    addedAt INTEGER NOT NULL,
                    FOREIGN KEY (folderId) REFERENCES folders(id) ON DELETE CASCADE
                )
            """)
            db.execSQL("CREATE INDEX IF NOT EXISTS index_folder_items_folderId ON folder_items(folderId)")
        }
    }

    private val MIGRATION_5_6 = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS transcription_queue (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    sourceId TEXT NOT NULL,
                    sourceType TEXT NOT NULL,
                    title TEXT NOT NULL,
                    subtitle TEXT NOT NULL,
                    status TEXT NOT NULL DEFAULT 'PENDING',
                    progress REAL NOT NULL DEFAULT 0,
                    errorMessage TEXT,
                    orderIndex INTEGER NOT NULL,
                    addedAt INTEGER NOT NULL,
                    startedAt INTEGER,
                    completedAt INTEGER
                )
            """)
        }
    }

    private val MIGRATION_6_7 = object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE chunk_settings ADD COLUMN maxChunkMs INTEGER NOT NULL DEFAULT 0")
        }
    }

    private val MIGRATION_7_8 = object : Migration(7, 8) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // 이어서 듣기 목록 (지금 듣는 재생 목록)
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `listening_queue` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `sourceId` TEXT NOT NULL, " +
                    "`sourceType` TEXT NOT NULL, `orderIndex` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL)"
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_listening_queue_sourceId` ON `listening_queue` (`sourceId`)")
            // 끝까지 들은 항목 ✓
            db.execSQL("ALTER TABLE recent_learnings ADD COLUMN completed INTEGER NOT NULL DEFAULT 0")
            // 미리 전사 우선순위
            db.execSQL("ALTER TABLE transcription_queue ADD COLUMN priority INTEGER NOT NULL DEFAULT 2")
            // 예전 버전이 미디어 파일을 팟캐스트로 기록한 경우 바로잡음
            for (table in listOf("recent_learnings", "playlist_items", "folder_items")) {
                db.execSQL(
                    "UPDATE $table SET sourceType = 'LOCAL_FILE' " +
                        "WHERE sourceId IN (SELECT contentHash FROM local_audio_files)"
                )
            }
            // 기존 '이어서 학습'에 있던 항목을 최근 순으로 이어서 듣기에 옮겨 둠 (사용자 목록 유지)
            db.execSQL(
                "INSERT INTO listening_queue (sourceId, sourceType, orderIndex, addedAt) " +
                    "SELECT sourceId, sourceType, " +
                    "(SELECT COUNT(*) FROM recent_learnings r2 WHERE r2.lastAccessedAt > r.lastAccessedAt), " +
                    "lastAccessedAt FROM recent_learnings r"
            )
        }
    }

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): ListenerDatabase {
        return Room.databaseBuilder(
            context,
            ListenerDatabase::class.java,
            "listener_database"
        )
            .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
            .build()
    }

    @Provides
    fun providePodcastDao(database: ListenerDatabase): PodcastDao = database.podcastDao()

    @Provides
    fun provideLocalFileDao(database: ListenerDatabase): LocalFileDao = database.localFileDao()

    @Provides
    fun provideTranscriptionDao(database: ListenerDatabase): TranscriptionDao = database.transcriptionDao()

    @Provides
    fun provideChunkSettingsDao(database: ListenerDatabase): ChunkSettingsDao = database.chunkSettingsDao()

    @Provides
    fun provideLearningProgressDao(database: ListenerDatabase): LearningProgressDao = database.learningProgressDao()

    @Provides
    fun provideRecordingDao(database: ListenerDatabase): RecordingDao = database.recordingDao()

    @Provides
    fun providePlaylistDao(database: ListenerDatabase): PlaylistDao = database.playlistDao()

    @Provides
    fun provideRecentLearningDao(database: ListenerDatabase): RecentLearningDao = database.recentLearningDao()

    @Provides
    fun provideFolderDao(database: ListenerDatabase): FolderDao = database.folderDao()

    @Provides
    fun provideListeningQueueDao(database: ListenerDatabase): com.listener.data.local.db.dao.ListeningQueueDao =
        database.listeningQueueDao()

    @Provides
    fun provideTranscriptionQueueDao(database: ListenerDatabase): TranscriptionQueueDao = database.transcriptionQueueDao()
}
