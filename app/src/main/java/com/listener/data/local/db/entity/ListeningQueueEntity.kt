package com.listener.data.local.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 이어서 듣기 = 지금 듣고 있는 재생 목록 (하나뿐)
 * - 플레이리스트를 재생하면 그 항목들로 통째로 바뀜
 * - "다음에 재생"/"이어서 듣기에 추가"로 일회성 항목을 끼우거나 붙임
 * - 여기를 편집해도 플레이리스트는 절대 바뀌지 않음
 */
@Entity(
    tableName = "listening_queue",
    indices = [Index(value = ["sourceId"], unique = true)]
)
data class ListeningQueueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceId: String,
    val sourceType: String, // "PODCAST_EPISODE" | "LOCAL_FILE"
    val orderIndex: Int,
    val addedAt: Long = System.currentTimeMillis()
)
