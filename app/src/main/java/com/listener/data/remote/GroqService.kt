package com.listener.data.remote

import com.listener.data.remote.api.GroqApi
import com.listener.data.remote.dto.WhisperResponse
import com.listener.data.repository.SettingsRepository
import com.listener.domain.service.TranscriptionService
import kotlinx.coroutines.flow.first
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Groq Whisper API 서비스
 *
 * - 모델: whisper-large-v3-turbo (216x 실시간 속도)
 * - 가격: $0.04/hour (OpenAI 대비 9x 저렴)
 */
@Singleton
class GroqService @Inject constructor(
    private val groqApi: GroqApi,
    private val settingsRepository: SettingsRepository
) : TranscriptionService {

    override val providerName = "Groq"
    override val modelName = "whisper-large-v3-turbo"

    override suspend fun transcribe(
        audioFile: File,
        language: String?
    ): WhisperResponse {
        val apiKey = getApiKey()
        if (apiKey.isBlank()) {
            throw ApiKeyNotSetException(providerName)
        }

        val filePart = MultipartBody.Part.createFormData(
            "file",
            audioFile.name,
            audioFile.asRequestBody("audio/*".toMediaType())
        )

        val modelPart = modelName.toRequestBody("text/plain".toMediaType())
        val formatPart = "verbose_json".toRequestBody("text/plain".toMediaType())
        val segmentPart = "segment".toRequestBody("text/plain".toMediaType())
        val wordPart = "word".toRequestBody("text/plain".toMediaType())
        val languagePart = language?.toRequestBody("text/plain".toMediaType())
        val promptPart = promptForLanguage(language).toRequestBody("text/plain".toMediaType())

        return groqApi.transcribe(
            authorization = "Bearer $apiKey",
            file = filePart,
            model = modelPart,
            responseFormat = formatPart,
            timestampGranularity1 = segmentPart,
            timestampGranularity2 = wordPart,
            language = languagePart,
            prompt = promptPart
        )
    }

    override suspend fun hasApiKey(): Boolean = getApiKey().isNotBlank()

    private suspend fun getApiKey(): String {
        return settingsRepository.settings.first().groqApiKey
    }

    private fun promptForLanguage(language: String?): String {
        return when (language) {
            "en" -> "Hello. Welcome to the show. Today we talk about a few things. Let's begin."
            "ko" -> "안녕하세요. 오늘 방송에 오신 것을 환영합니다. 몇 가지 이야기를 나눠 보겠습니다. 시작하겠습니다."
            "ja" -> "こんにちは。番組へようこそ。今日はいくつかの話をします。始めましょう。"
            "zh" -> "你好。欢迎收听本节目。今天我们聊几件事。我们开始吧。"
            "es" -> "Hola. Bienvenidos al programa. Hoy hablamos de varias cosas. Empecemos."
            "fr" -> "Bonjour. Bienvenue dans l'émission. Aujourd'hui, nous parlons de plusieurs sujets. Commençons."
            "de" -> "Hallo. Willkommen in der Sendung. Heute sprechen wir über einige Dinge. Fangen wir an."
            else -> "Hello. Welcome. Let's begin."
        }
    }
}
