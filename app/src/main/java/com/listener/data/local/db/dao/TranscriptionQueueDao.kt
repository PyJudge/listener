package com.listener.data.local.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.listener.data.local.db.entity.TranscriptionQueueEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TranscriptionQueueDao {

    @Query("SELECT * FROM transcription_queue ORDER BY orderIndex ASC")
    fun observeAll(): Flow<List<TranscriptionQueueEntity>>

    @Query("SELECT * FROM transcription_queue ORDER BY orderIndex ASC")
    suspend fun getAll(): List<TranscriptionQueueEntity>

    @Query("SELECT * FROM transcription_queue WHERE id = :id")
    suspend fun getById(id: Long): TranscriptionQueueEntity?

    @Query("SELECT * FROM transcription_queue WHERE sourceId = :sourceId LIMIT 1")
    suspend fun getBySourceId(sourceId: String): TranscriptionQueueEntity?

    @Query("SELECT * FROM transcription_queue WHERE status = :status ORDER BY orderIndex ASC")
    suspend fun getByStatus(status: String): List<TranscriptionQueueEntity>

    @Query("SELECT * FROM transcription_queue WHERE status = 'PENDING' ORDER BY priority ASC, orderIndex ASC LIMIT 1")
    suspend fun getNextPending(): TranscriptionQueueEntity?

    @Query("SELECT * FROM transcription_queue WHERE status IN ('DOWNLOADING', 'TRANSCRIBING', 'PROCESSING') LIMIT 1")
    suspend fun getCurrentProcessing(): TranscriptionQueueEntity?

    /**
     * 프로세스가 죽어 진행 중 상태로 남은 항목을 대기로 되돌린다 (앱 시작 시 1회).
     * @return 되돌린 행 수
     */
    @Query(
        "UPDATE transcription_queue SET status = 'PENDING', progress = 0, startedAt = NULL " +
            "WHERE status IN ('DOWNLOADING', 'TRANSCRIBING', 'PROCESSING')"
    )
    suspend fun resetInProgressToPending(): Int

    /** 지정한 sourceId 외의 진행 중 항목을 대기로 되돌린다 (다른 전사에 밀려난 경우) */
    @Query(
        "UPDATE transcription_queue SET status = 'PENDING', progress = 0 " +
            "WHERE status IN ('DOWNLOADING', 'TRANSCRIBING', 'PROCESSING') AND sourceId != :sourceId"
    )
    suspend fun resetInProgressExcept(sourceId: String): Int

    @Query("UPDATE transcription_queue SET status = :status, progress = :progress, completedAt = :completedAt WHERE id = :id")
    suspend fun markCompleted(id: Long, status: String, progress: Float, completedAt: Long)

    @Query("SELECT MAX(orderIndex) FROM transcription_queue")
    suspend fun getMaxOrderIndex(): Int?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: TranscriptionQueueEntity): Long

    @Update
    suspend fun update(entity: TranscriptionQueueEntity)

    @Delete
    suspend fun delete(entity: TranscriptionQueueEntity)

    @Query("DELETE FROM transcription_queue WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM transcription_queue WHERE status = 'COMPLETED'")
    suspend fun deleteCompleted()

    @Query("UPDATE transcription_queue SET status = :status, progress = :progress WHERE id = :id")
    suspend fun updateProgress(id: Long, status: String, progress: Float)

    @Query("UPDATE transcription_queue SET status = :status, errorMessage = :errorMessage WHERE id = :id")
    suspend fun updateError(id: Long, status: String, errorMessage: String)

    @Query("UPDATE transcription_queue SET orderIndex = :newIndex WHERE id = :id")
    suspend fun updateOrderIndex(id: Long, newIndex: Int)

    @Query("DELETE FROM transcription_queue")
    suspend fun deleteAll()

    @Query("UPDATE transcription_queue SET priority = :priority WHERE id = :id AND priority > :priority")
    suspend fun raisePriority(id: Long, priority: Int)
}
