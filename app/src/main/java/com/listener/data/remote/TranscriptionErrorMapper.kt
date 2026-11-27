package com.listener.data.remote

import retrofit2.HttpException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * 전사 실패 원인을 사용자가 조치할 수 있는 한국어 메시지로 바꾼다.
 *
 * 주의: CancellationException은 여기로 넘기지 말 것 (호출부에서 다시 던져야 함)
 */
object TranscriptionErrorMapper {

    fun toUserMessage(error: Throwable, providerName: String): String = when (error) {
        is ApiKeyNotSetException -> error.message ?: "$providerName API 키가 없습니다. 설정에서 키를 넣으면 전사할 수 있습니다."
        is HttpException -> forHttpCode(error.code(), providerName)
        is InterruptedIOException ->
            "서버가 응답하지 않습니다. 잠시 뒤 다시 시도해 주십시오."
        is UnknownHostException, is ConnectException ->
            "인터넷에 연결되어 있지 않습니다."
        is SSLException ->
            "서버에 안전하게 연결하지 못했습니다. 다른 네트워크에서 다시 시도해 주십시오."
        is IOException ->
            "연결이 끊겼습니다. 인터넷 연결을 확인해 주십시오."
        else -> error.message?.takeIf { it.isNotBlank() } ?: "전사하지 못했습니다."
    }

    fun forHttpCode(code: Int, providerName: String): String = when (code) {
        401, 403 -> "$providerName API 키가 맞지 않습니다. 설정에서 키를 확인해 주십시오."
        413 -> "파일이 25MB를 넘어 전사할 수 없습니다."
        429 -> "$providerName 사용 한도에 걸렸습니다. 잠시 뒤 다시 시도해 주십시오."
        400 -> "이 오디오 형식은 전사할 수 없습니다."
        in 500..599 -> "$providerName 서버에 문제가 있습니다($code). 잠시 뒤 다시 시도해 주십시오."
        else -> "전사하지 못했습니다(HTTP $code)."
    }
}
