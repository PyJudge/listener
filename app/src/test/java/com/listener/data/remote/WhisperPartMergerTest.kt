package com.listener.data.remote

import com.listener.data.remote.dto.WhisperResponse
import com.listener.data.remote.dto.WhisperSegment
import com.listener.data.remote.dto.WhisperWord
import org.junit.Assert.assertEquals
import org.junit.Test

class WhisperPartMergerTest {

    private fun response(text: String, vararg words: Triple<String, Double, Double>) = WhisperResponse(
        text = text,
        segments = listOf(WhisperSegment(0, words.first().second, words.last().third, text)),
        words = words.map { WhisperWord(it.first, it.second, it.third) }
    )

    @Test
    fun `offsets each part by its start and keeps text order`() {
        val part1 = response("Hello world.", Triple("Hello", 0.0, 0.5), Triple("world.", 0.6, 1.0))
        val part2 = response("Second part.", Triple("Second", 0.2, 0.7), Triple("part.", 0.8, 1.2))

        val merged = WhisperPartMerger.merge(
            listOf(
                WhisperPartMerger.Part(part2, startOffsetMs = 60_000, durationMs = 60_000),
                WhisperPartMerger.Part(part1, startOffsetMs = 0, durationMs = 60_000)
            )
        )

        assertEquals("Hello world. Second part.", merged.text)
        assertEquals(listOf("Hello", "world.", "Second", "part."), merged.words.map { it.word })
        assertEquals(60.2, merged.words[2].start, 1e-9)
        assertEquals(61.2, merged.words[3].end, 1e-9)
        assertEquals(60.2, merged.segments[1].start, 1e-9)
        assertEquals(0.0, merged.segments[0].start, 1e-9)
    }

    @Test
    fun `timestamps beyond part duration are clamped so they never enter next part`() {
        val part1 = response("Tail.", Triple("Tail.", 9.5, 10.4))
        val merged = WhisperPartMerger.merge(
            listOf(WhisperPartMerger.Part(part1, startOffsetMs = 0, durationMs = 10_000))
        )
        assertEquals(10.0, merged.words[0].end, 1e-9)
    }

    @Test
    fun `single part without duration is not clamped`() {
        val part = response("Only.", Triple("Only.", 100.0, 101.0))
        val merged = WhisperPartMerger.merge(listOf(WhisperPartMerger.Part(part, 0)))
        assertEquals(101.0, merged.words[0].end, 1e-9)
        assertEquals("Only.", merged.text)
    }
}
