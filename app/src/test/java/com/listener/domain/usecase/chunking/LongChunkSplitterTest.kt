package com.listener.domain.usecase.chunking

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.listener.domain.model.Chunk
import com.listener.domain.model.Segment
import com.listener.domain.model.WhisperResult
import com.listener.domain.model.Word
import com.listener.domain.usecase.chunking.aligner.TimestampAssigner
import com.listener.domain.usecase.chunking.aligner.TwoPointerAligner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStreamReader

class LongChunkSplitterTest {

    private val aligner = TwoPointerAligner()
    private val splitter = LongChunkSplitter(aligner)

    /**
     * 단어 i는 i초에 시작해 0.8초 길이. gapAfter 뒤 단어들은 extraGapSec만큼 밀림.
     */
    private fun buildWords(
        count: Int,
        gapAfter: Int? = null,
        extraGapSec: Double = 2.0,
        names: Map<Int, String> = emptyMap()
    ): List<Word> =
        (0 until count).map { i ->
            val start = i * 1.0 + if (gapAfter != null && i > gapAfter) extraGapSec else 0.0
            Word(names[i] ?: "w$i", start, start + 0.8)
        }

    private fun chunkOf(words: List<Word>, commaAfter: Set<Int> = emptySet()) = Chunk(
        orderIndex = 0,
        startMs = (words.first().start * 1000).toLong(),
        endMs = (words.last().end * 1000).toLong(),
        displayText = words.mapIndexed { i, w -> if (i in commaAfter) "${w.word}," else w.word }
            .joinToString(" ")
    )

    private fun firstWordStartMs(chunk: Chunk, words: List<Word>): Long {
        val first = chunk.displayText.split(" ").first().trimEnd(',')
        return (words.first { it.word == first }.start * 1000).toLong()
    }

    @Test
    fun `maxChunkMs 0 leaves chunks unchanged`() {
        val words = buildWords(40)
        val chunks = listOf(chunkOf(words))

        val result = splitter.split(chunks, words, emptyList(), maxChunkMs = 0L, minChunkMs = 1200L)

        assertEquals(chunks, result)
    }

    @Test
    fun `long chunk without punctuation is split under maxChunkMs and stays in sync`() {
        val words = buildWords(40)

        val result = splitter.split(listOf(chunkOf(words)), words, emptyList(), 15_000L, 1200L)

        assertTrue("expected split, got ${result.size}", result.size >= 3)
        result.forEach { chunk ->
            assertTrue("chunk too long: ${chunk.durationMs}", chunk.durationMs <= 15_000L)
            assertTrue("chunk too short: ${chunk.durationMs}", chunk.durationMs >= 1200L)
            assertEquals(firstWordStartMs(chunk, words), chunk.startMs)
        }
        // 텍스트 손실/중복 없음
        assertEquals(words.joinToString(" ") { it.word }, result.joinToString(" ") { it.displayText })
        assertEquals((0 until result.size).toList(), result.map { it.orderIndex })
        // 연속성: 앞 청크 끝 = 다음 청크 시작
        result.zipWithNext().forEach { (a, b) -> assertEquals(a.endMs, b.startMs) }
    }

    @Test
    fun `long pause is preferred over comma, capital and segment boundary`() {
        val words = buildWords(20, gapAfter = 11, names = mapOf(8 to "W8"))
        val chunk = chunkOf(words, commaAfter = setOf(9))
        val segments = listOf(Segment(0.0, 6.9, "seg1"), Segment(words[7].start, words.last().end, "seg2"))

        val result = splitter.split(listOf(chunk), words, segments, 15_000L, 1200L)

        assertEquals("w12", result[1].displayText.split(" ").first())
        assertEquals((words[12].start * 1000).toLong(), result[1].startMs)
    }

    @Test
    fun `capitalized next word is preferred when pauses are equal`() {
        val words = buildWords(20, names = mapOf(13 to "Then"))
        val chunk = chunkOf(words, commaAfter = setOf(9))

        val result = splitter.split(listOf(chunk), words, emptyList(), 15_000L, 1200L)

        assertEquals("Then", result[1].displayText.split(" ").first())
        assertEquals((words[13].start * 1000).toLong(), result[1].startMs)
    }

    @Test
    fun `pronoun I is not treated as a sentence start`() {
        val words = buildWords(20, names = mapOf(10 to "I"))
        val chunk = chunkOf(words, commaAfter = setOf(12))

        val result = splitter.split(listOf(chunk), words, emptyList(), 15_000L, 1200L)

        assertEquals("w13", result[1].displayText.split(" ").first())
    }

    @Test
    fun `capitalized word after a function word or another capital is not a sentence start`() {
        val words = buildWords(20, names = mapOf(7 to "the", 8 to "Rusty", 9 to "Gage", 11 to "a", 12 to "Sunday"))
        val chunk = chunkOf(words, commaAfter = setOf(5))

        val result = splitter.split(listOf(chunk), words, emptyList(), 15_000L, 1200L)

        assertEquals("w6", result[1].displayText.split(" ").first())
    }

    @Test
    fun `comma is preferred over plain cut`() {
        val words = buildWords(20)
        val chunk = chunkOf(words, commaAfter = setOf(12))

        val result = splitter.split(listOf(chunk), words, emptyList(), 15_000L, 1200L)

        assertEquals("w13", result[1].displayText.split(" ").first())
        assertTrue(result[0].displayText.endsWith("w12,"))
        assertEquals((words[13].start * 1000).toLong(), result[1].startMs)
    }

    @Test
    fun `segment boundary breaks ties when nothing else differs`() {
        val words = buildWords(20)
        val segments = listOf(Segment(0.0, 6.9, "seg1"), Segment(words[7].start, words.last().end, "seg2"))

        val result = splitter.split(listOf(chunkOf(words)), words, segments, 15_000L, 1200L)

        assertEquals("w7", result[1].displayText.split(" ").first())
    }

    @Test
    fun `largest gap is used when no other hint`() {
        val words = buildWords(20, gapAfter = 9)

        val result = splitter.split(listOf(chunkOf(words)), words, emptyList(), 15_000L, 1200L)

        assertEquals("w10", result[1].displayText.split(" ").first())
        assertEquals((words[10].start * 1000).toLong(), result[1].startMs)
    }

    @Test
    fun `cut never leaves a side shorter than minChunkMs`() {
        // 맨 끝 바로 앞에 큰 공백 → minChunkMs 때문에 그 위치에서 자르면 안 됨
        val words = buildWords(20, gapAfter = 18, extraGapSec = 5.0)

        val result = splitter.split(listOf(chunkOf(words)), words, emptyList(), 15_000L, 3000L)

        result.forEach { assertTrue("chunk too short: ${it.durationMs}", it.durationMs >= 3000L) }
    }

    @Test
    fun `short chunks are not touched`() {
        val words = buildWords(5)
        val chunks = listOf(chunkOf(words))

        assertEquals(chunks, splitter.split(chunks, words, emptyList(), 15_000L, 1200L))
    }

    @Test
    fun `ChunkingUseCase splits a single unpunctuated segment`() {
        val words = buildWords(40)
        val text = words.joinToString(" ") { it.word }
        val useCase = ChunkingUseCase(
            SentenceSplitter(), ChunkMerger(), DuplicateRemover(), TwoPointerAligner(), TimestampAssigner()
        )
        val whisper = WhisperResult(text, listOf(Segment(0.0, words.last().end, text)), words)

        val off = useCase.process(whisper, maxChunkMs = 0L)
        val on = useCase.process(whisper, maxChunkMs = 15_000L)

        assertEquals(1, off.size)
        assertTrue(on.size >= 3)
        on.forEach {
            assertTrue(it.durationMs <= 15_000L)
            assertEquals(firstWordStartMs(it, words), it.startMs)
        }
    }

    @Test
    fun `real episode data - max length and first-word sync`() {
        val whisper = loadRealEpisodeData()
        val useCase = ChunkingUseCase(
            SentenceSplitter(), ChunkMerger(), DuplicateRemover(), TwoPointerAligner(), TimestampAssigner()
        )

        val before = useCase.process(whisper, maxChunkMs = 0L)
        val after = useCase.process(whisper, maxChunkMs = 15_000L)

        val over = after.filter { it.durationMs > 15_000L }
        println(
            "RealData: before=${before.size} chunks max=${before.maxOf { it.durationMs }}ms, " +
                "after=${after.size} chunks max=${after.maxOf { it.durationMs }}ms, over15s=${over.size}, " +
                "syncMismatch before=${syncMismatches(before, whisper.words)} after=${syncMismatches(after, whisper.words)}"
        )

        assertTrue("chunks still over 30s: ${after.filter { it.durationMs > 30_000L }}",
            after.all { it.durationMs <= 30_000L })
        assertTrue(after.size >= before.size)
        // 분할로 싱크가 나빠지면 안 됨
        assertTrue(syncMismatches(after, whisper.words) <= syncMismatches(before, whisper.words))
        // 텍스트 손실 없음
        assertEquals(
            before.joinToString(" ") { it.displayText }.split(Regex("\\s+")),
            after.joinToString(" ") { it.displayText }.split(Regex("\\s+"))
        )
    }

    /** 청크 첫 토큰이 startMs 근처(±300ms)에서 시작하는 단어와 다르면 불일치로 센다. */
    private fun syncMismatches(chunks: List<Chunk>, words: List<Word>): Int = chunks.count { chunk ->
        val first = aligner.normalize(chunk.displayText.split(Regex("\\s+")).first())
        words.none {
            kotlin.math.abs((it.start * 1000).toLong() - chunk.startMs) <= 300 && aligner.normalize(it.word) == first
        }
    }

    private fun loadRealEpisodeData(): WhisperResult {
        val gson = Gson()
        fun read(name: String) = InputStreamReader(javaClass.classLoader!!.getResourceAsStream(name)).use { it.readText() }
        val segments: List<Segment> = gson.fromJson(read("test_segments.json"), object : TypeToken<List<Segment>>() {}.type)
        val words: List<Word> = gson.fromJson(read("test_words.json"), object : TypeToken<List<Word>>() {}.type)
        return WhisperResult(segments.joinToString(" ") { it.text.trim() }, segments, words)
    }
}
