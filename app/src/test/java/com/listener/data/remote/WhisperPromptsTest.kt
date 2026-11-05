package com.listener.data.remote

import org.junit.Assert.assertTrue
import org.junit.Test

class WhisperPromptsTest {

    private val terminal = setOf('.', '?', '!', '。', '？', '！')

    @Test
    fun `every prompt ends with terminal punctuation`() {
        WhisperPrompts.supportedLanguages.forEach { lang ->
            val prompt = WhisperPrompts.forLanguage(lang)
            assertTrue("$lang prompt must end with punctuation", prompt.trim().last() in terminal)
        }
    }

    @Test
    fun `every prompt has several punctuated sentences`() {
        WhisperPrompts.supportedLanguages.forEach { lang ->
            val prompt = WhisperPrompts.forLanguage(lang)
            val sentenceEnds = prompt.count { it in terminal }
            assertTrue("$lang prompt should show at least 5 sentence ends, was $sentenceEnds", sentenceEnds >= 5)
        }
    }
}
