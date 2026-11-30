package com.listener.data.local.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "recent_learnings",
    indices = [
        Index(value = ["lastAccessedAt"], orders = [Index.Order.DESC])
    ]
)
data class RecentLearningEntity(
    @PrimaryKey val sourceId: String,
    val sourceType: String, // "PODCAST_EPISODE" or "LOCAL_FILE"
    val title: String,
    val subtitle: String,
    val currentChunkIndex: Int,
    val totalChunks: Int,
    val thumbnailUrl: String?,
    val lastAccessedAt: Long,
    /** 끝까지 들었으면 true (✓ 표시). 다시 처음부터 들어도 남음 */
    @ColumnInfo(defaultValue = "0") val completed: Boolean = false
)
