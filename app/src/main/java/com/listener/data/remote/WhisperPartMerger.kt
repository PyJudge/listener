package com.listener.data.remote

import com.listener.data.remote.dto.WhisperResponse
import com.listener.domain.model.Segment
import com.listener.domain.model.WhisperResult
import com.listener.domain.model.Word

/**
 * 25MB 초과로 여러 조각으로 나눠 전사한 결과를 하나의 WhisperResult로 합친다.
 *
 * - 각 조각의 타임스탬프(초)는 조각 내부 기준이므로 startOffsetMs만큼 더해 원본 기준으로 바꾼다
 * - 조각 길이(durationMs)를 알면 그 범위를 넘는 타임스탬프는 조각 끝으로 잘라
 *   다음 조각 구간을 침범하지 않게 한다 (청크 텍스트-음성 싱크 보호)
 * - 텍스트는 조각 순서대로 이어 붙인다
 */
object WhisperPartMerger {

    data class Part(
        val response: WhisperResponse,
        val startOffsetMs: Long,
        val durationMs: Long = 0L
    )

    fun merge(parts: List<Part>): WhisperResult {
        val sorted = parts.sortedBy { it.startOffsetMs }
        val texts = mutableListOf<String>()
        val segments = mutableListOf<Segment>()
        val words = mutableListOf<Word>()

        for (part in sorted) {
            val offsetSec = part.startOffsetMs / 1000.0
            val maxLocalSec = if (part.durationMs > 0) part.durationMs / 1000.0 else Double.MAX_VALUE
            fun shift(localSec: Double): Double = offsetSec + localSec.coerceIn(0.0, maxLocalSec)

            part.response.text.trim().takeIf { it.isNotEmpty() }?.let { texts += it }
            part.response.segments?.forEach {
                segments += Segment(shift(it.start), shift(it.end), it.text)
            }
            part.response.words?.forEach {
                words += Word(it.word, shift(it.start), shift(it.end))
            }
        }

        return WhisperResult(
            text = texts.joinToString(" "),
            segments = segments,
            words = words
        )
    }
}
