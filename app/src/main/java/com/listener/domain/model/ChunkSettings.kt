package com.listener.domain.model

data class ChunkSettings(
    val sentenceOnly: Boolean = true,
    val minChunkMs: Long = 1200L,
    val maxChunkMs: Long = 0L  // 0 = 긴 Chunk 강제 분할 사용 안 함
) {
    companion object {
        val DEFAULT = ChunkSettings()
    }
}
