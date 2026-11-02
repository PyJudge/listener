package com.listener.data.local.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "chunk_settings")
data class ChunkSettingsEntity(
    @PrimaryKey val sourceId: String,
    val sentenceOnly: Boolean,
    val minChunkMs: Long,
    @ColumnInfo(defaultValue = "0") val maxChunkMs: Long = 0L,
    val updatedAt: Long
)
