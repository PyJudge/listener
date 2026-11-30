package com.listener.data.local.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.listener.data.local.db.entity.LocalAudioFileEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface LocalFileDao {
    @Query("SELECT * FROM local_audio_files ORDER BY addedAt DESC")
    fun getAllFiles(): Flow<List<LocalAudioFileEntity>>

    @Query("SELECT * FROM local_audio_files WHERE contentHash = :hash")
    suspend fun getFile(hash: String): LocalAudioFileEntity?

    @Query("SELECT * FROM local_audio_files")
    suspend fun getAllFilesOnce(): List<LocalAudioFileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFile(file: LocalAudioFileEntity)

    @Delete
    suspend fun deleteFile(file: LocalAudioFileEntity)

    @Query("DELETE FROM local_audio_files WHERE contentHash = :hash")
    suspend fun deleteFileByHash(hash: String)

    // 로컬 파일 삭제 시 함께 지울 의존 행 (FK가 없어 자동 정리되지 않음)
    @Query("DELETE FROM playlist_items WHERE sourceId = :hash")
    suspend fun deletePlaylistItemsFor(hash: String)

    @Query("DELETE FROM folder_items WHERE sourceId = :hash")
    suspend fun deleteFolderItemsFor(hash: String)

    @Query("DELETE FROM recent_learnings WHERE sourceId = :hash")
    suspend fun deleteRecentLearningFor(hash: String)

    @Query("DELETE FROM transcription_results WHERE sourceId = :hash")
    suspend fun deleteTranscriptionFor(hash: String)

    @Query("DELETE FROM chunks WHERE sourceId = :hash")
    suspend fun deleteChunksFor(hash: String)

    /** 파일과 그 파일을 가리키는 플레이리스트/폴더 항목, 전사, 청크, 최근 학습을 한 트랜잭션으로 삭제 */
    @Transaction
    suspend fun deleteFileWithDependents(hash: String) {
        deletePlaylistItemsFor(hash)
        deleteFolderItemsFor(hash)
        deleteRecentLearningFor(hash)
        deleteChunksFor(hash)
        deleteTranscriptionFor(hash)
        deleteFileByHash(hash)
    }
}
