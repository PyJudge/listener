package com.listener.domain.usecase.chunking

import com.listener.domain.model.Chunk
import com.listener.domain.model.Segment
import com.listener.domain.model.Word
import com.listener.domain.usecase.chunking.aligner.AlignOp
import com.listener.domain.usecase.chunking.aligner.PhraseAligner
import kotlin.math.abs

/**
 * 마침표 없이 너무 길어진 Chunk를 강제로 분할합니다.
 *
 * Whisper가 마침표를 빠뜨리면 문장 경계가 없어 Chunk가 수십 초로 길어집니다.
 * maxChunkMs를 넘는 Chunk는 단어 사이마다 점수를 매겨 가장 높은 곳에서 재귀적으로 분할합니다.
 *
 * - 단어 사이 공백(실제 숨 쉬는 지점)이 길수록 높음
 * - 다음 단어가 대문자로 시작하면 가산 (마침표만 빠진 문장 시작일 가능성)
 *   단, "I"와 고유명사("Salk Institute", "on a Sunday")로 보이는 경우는 제외
 * - 쉼표(, ; :) 뒤면 가산
 * - Whisper 세그먼트 경계면 소폭 가산 (문장 중간에 걸리는 경우가 있어 약하게)
 * - Chunk 가운데에서 멀수록 감점 (한쪽만 짧아지는 분할 방지)
 *
 * 자르는 위치는 항상 다음 단어의 실제 시작 타임스탬프이므로
 * 오른쪽 Chunk의 첫 단어와 startMs가 일치합니다 (싱크 유지).
 */
class LongChunkSplitter(private val aligner: PhraseAligner) {

    private data class CutCandidate(
        val tokenIdx: Int,      // 이 토큰 뒤에서 자름
        val cutMs: Long,        // 다음 토큰(단어)의 시작 시간
        val gapMs: Long,
        val afterComma: Boolean,
        val nextCapitalized: Boolean
    )

    fun split(
        chunks: List<Chunk>,
        words: List<Word>,
        segments: List<Segment>,
        maxChunkMs: Long,
        minChunkMs: Long
    ): List<Chunk> {
        if (maxChunkMs <= 0L) return chunks

        val segmentStartsMs = segments.map { (it.start * 1000).toLong() }
        return chunks
            .flatMap { splitRecursive(it, words, segmentStartsMs, maxChunkMs, minChunkMs) }
            .mapIndexed { index, chunk -> chunk.copy(orderIndex = index) }
    }

    private fun splitRecursive(
        chunk: Chunk,
        words: List<Word>,
        segmentStartsMs: List<Long>,
        maxChunkMs: Long,
        minChunkMs: Long
    ): List<Chunk> {
        if (chunk.durationMs <= maxChunkMs) return listOf(chunk)

        val (left, right) = findCut(chunk, words, segmentStartsMs, minChunkMs)
            ?: return listOf(chunk)

        return splitRecursive(left, words, segmentStartsMs, maxChunkMs, minChunkMs) +
            splitRecursive(right, words, segmentStartsMs, maxChunkMs, minChunkMs)
    }

    private fun findCut(
        chunk: Chunk,
        words: List<Word>,
        segmentStartsMs: List<Long>,
        minChunkMs: Long
    ): Pair<Chunk, Chunk>? {
        val tokens = chunk.displayText.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.size < 2) return null

        val chunkWords = words.filter {
            val startMs = (it.start * 1000).toLong()
            startMs >= chunk.startMs - WORD_MARGIN_MS && startMs < chunk.endMs
        }
        if (chunkWords.size < 2) return null

        // 토큰 → 단어 매핑 (MATCH된 토큰만 타임스탬프를 신뢰)
        val tokenToWord = arrayOfNulls<Int>(tokens.size)
        aligner.align(tokens, chunkWords)
            .filter { it.op == AlignOp.MATCH && it.phraseIdx != null && it.wordIdx != null }
            .forEach { tokenToWord[it.phraseIdx!!] = it.wordIdx }

        val candidates = mutableListOf<CutCandidate>()
        for (k in 0 until tokens.size - 1) {
            val leftWord = tokenToWord[k] ?: continue
            val rightWord = tokenToWord[k + 1] ?: continue
            if (rightWord <= leftWord) continue

            val leftEndMs = (chunkWords[leftWord].end * 1000).toLong()
            val cutMs = (chunkWords[rightWord].start * 1000).toLong()
            if (cutMs - chunk.startMs < minChunkMs || chunk.endMs - cutMs < minChunkMs) continue

            candidates.add(
                CutCandidate(
                    tokenIdx = k,
                    cutMs = cutMs,
                    gapMs = cutMs - leftEndMs,
                    afterComma = tokens[k].trimEnd('"', '\'').let {
                        it.endsWith(',') || it.endsWith(';') || it.endsWith(':')
                    },
                    nextCapitalized = startsSentenceLike(tokens[k], tokens[k + 1])
                )
            )
        }
        if (candidates.isEmpty()) return null

        val midMs = (chunk.startMs + chunk.endMs) / 2
        val balanced = candidates.filter {
            minOf(it.cutMs - chunk.startMs, chunk.endMs - it.cutMs) >= chunk.durationMs * BALANCE_RATIO
        }

        // 세그먼트 시작마다 가장 가까운 후보를 세그먼트 경계로 간주
        val segmentBoundaries = segmentStartsMs
            .filter { it > chunk.startMs && it < chunk.endMs }
            .mapNotNull { segStart ->
                candidates.minByOrNull { abs(it.cutMs - segStart) }
                    ?.takeIf { abs(it.cutMs - segStart) <= SEGMENT_MATCH_TOLERANCE_MS }
            }
            .toSet()

        val halfDurationMs = maxOf(1L, chunk.durationMs / 2)
        fun score(c: CutCandidate): Double {
            var score = minOf(c.gapMs, GAP_SCORE_CAP_MS).toDouble()
            if (c.nextCapitalized) score += CAPITAL_BONUS
            if (c.afterComma) score += COMMA_BONUS
            if (c in segmentBoundaries) score += SEGMENT_BONUS
            score -= CENTER_PENALTY * abs(c.cutMs - midMs) / halfDurationMs
            return score
        }

        val best = balanced.maxByOrNull(::score)
            ?: candidates.maxByOrNull(::score)
            ?: return null

        val left = Chunk(
            orderIndex = chunk.orderIndex,
            startMs = chunk.startMs,
            endMs = best.cutMs,
            displayText = tokens.subList(0, best.tokenIdx + 1).joinToString(" ")
        )
        val right = Chunk(
            orderIndex = chunk.orderIndex,
            startMs = best.cutMs,
            endMs = chunk.endMs,
            displayText = tokens.subList(best.tokenIdx + 1, tokens.size).joinToString(" ")
        )
        return left to right
    }

    /**
     * 다음 단어가 문장 시작처럼 보이는지 (대문자 시작)
     * - 대명사 "I", "I'm" 등은 문장 중간에도 대문자라 제외
     * - 앞 단어도 대문자면 고유명사 연속("Rusty Gage")으로 보고 제외
     * - 앞 단어가 관사/전치사/접속사면 고유명사("on a Sunday", "and Erickson")로 보고 제외
     */
    private fun startsSentenceLike(prevToken: String, token: String): Boolean {
        val word = token.trimStart('"', '\'', '(', '[')
        val first = word.firstOrNull() ?: return false
        if (!first.isUpperCase()) return false
        val bare = word.trimEnd { !it.isLetterOrDigit() }
        if (bare == "I" || bare.startsWith("I'") || bare.startsWith("I’")) return false

        val prev = prevToken.trimStart('"', '\'', '(', '[')
        val prevEndsClause = prev.endsWith(',') || prev.endsWith(';') || prev.endsWith(':')
        if (!prevEndsClause && prev.firstOrNull()?.isUpperCase() == true) return false
        val prevBare = prev.trimEnd { !it.isLetterOrDigit() }.lowercase()
        return prevBare !in FUNCTION_WORDS
    }

    companion object {
        private const val WORD_MARGIN_MS = 300L
        private const val BALANCE_RATIO = 0.2
        private const val SEGMENT_MATCH_TOLERANCE_MS = 1000L

        // 분할 지점 점수 (공백 ms와 같은 단위)
        private const val GAP_SCORE_CAP_MS = 1000L
        private const val CAPITAL_BONUS = 500.0
        private const val COMMA_BONUS = 300.0
        private const val SEGMENT_BONUS = 150.0
        private const val CENTER_PENALTY = 300.0

        // 뒤에 고유명사가 자주 오는 기능어
        private val FUNCTION_WORDS = setOf(
            "a", "an", "the", "and", "or", "of", "on", "in", "at", "to", "for", "from",
            "by", "with", "as", "than", "about", "into", "like", "called", "named", "mr", "mrs", "ms", "dr"
        )
    }
}
