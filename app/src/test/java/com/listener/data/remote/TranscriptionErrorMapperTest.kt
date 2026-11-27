package com.listener.data.remote

import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class TranscriptionErrorMapperTest {

    private fun http(code: Int) = HttpException(Response.error<Any>(code, "".toResponseBody()))

    @Test
    fun `maps http codes to actionable korean messages`() {
        assertTrue(TranscriptionErrorMapper.toUserMessage(http(401), "Groq").contains("API 키"))
        assertTrue(TranscriptionErrorMapper.toUserMessage(http(413), "Groq").contains("25MB"))
        assertTrue(TranscriptionErrorMapper.toUserMessage(http(429), "Groq").contains("사용 한도"))
        assertTrue(TranscriptionErrorMapper.toUserMessage(http(503), "Groq").contains("서버에 문제"))
    }

    @Test
    fun `maps network failures`() {
        assertTrue(TranscriptionErrorMapper.toUserMessage(SocketTimeoutException(), "OpenAI").contains("응답하지 않습니다"))
        assertTrue(TranscriptionErrorMapper.toUserMessage(UnknownHostException(), "OpenAI").contains("인터넷"))
    }

    @Test
    fun `missing api key keeps settings hint`() {
        val msg = TranscriptionErrorMapper.toUserMessage(ApiKeyNotSetException("Groq"), "Groq")
        assertTrue(msg.contains("API 키"))
    }
}
