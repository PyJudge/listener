package com.listener.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.listener.data.local.db.entity.ListeningQueueEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ListeningQueueDao {
    @Query("SELECT * FROM listening_queue ORDER BY orderIndex ASC")
    fun observeAll(): Flow<List<ListeningQueueEntity>>

    @Query("SELECT * FROM listening_queue ORDER BY orderIndex ASC")
    suspend fun getAll(): List<ListeningQueueEntity>

    @Query("SELECT sourceId FROM listening_queue")
    suspend fun getAllSourceIds(): List<String>

    @Query("DELETE FROM listening_queue")
    suspend fun deleteAll()

    @Query("DELETE FROM listening_queue WHERE sourceId = :sourceId")
    suspend fun delete(sourceId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<ListeningQueueEntity>)

    /** 목록 전체를 주어진 순서로 다시 씀 (순서·중복을 한 곳에서 관리하기 위해) */
    @Transaction
    suspend fun replaceAll(items: List<ListeningQueueEntity>) {
        deleteAll()
        insertAll(items.mapIndexed { i, it -> it.copy(id = 0, orderIndex = i) })
    }
}
