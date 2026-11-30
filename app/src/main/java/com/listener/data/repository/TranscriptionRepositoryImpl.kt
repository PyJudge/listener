package com.listener.data.repository

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.google.gson.Gson
import com.listener.data.local.db.dao.ChunkSettingsDao
import com.listener.data.local.db.dao.LocalFileDao
import com.listener.data.local.db.dao.TranscriptionDao
import com.listener.data.local.db.entity.ChunkEntity
import com.listener.data.local.db.entity.ChunkSettingsEntity
import com.listener.data.local.db.entity.TranscriptionResultEntity
import com.listener.data.remote.TranscriptionErrorMapper
import com.listener.data.remote.TranscriptionServiceFactory
import com.listener.data.remote.WhisperPartMerger
import com.listener.domain.model.Chunk
import com.listener.domain.model.ChunkSettings
import com.listener.domain.model.Segment
import com.listener.domain.model.WhisperResult
import com.listener.domain.model.Word
import com.listener.domain.repository.PodcastRepository
import com.listener.domain.repository.TranscriptionRepository
import com.listener.domain.repository.TranscriptionState
import com.listener.domain.repository.TranscriptionStep
import com.listener.domain.usecase.FFmpegPreprocessUseCase
import com.listener.domain.usecase.chunking.ChunkingUseCase
import com.listener.service.TranscriptionForegroundService
import kotlinx.coroutines.flow.first
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.exp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.room.withTransaction
import com.listener.data.local.db.ListenerDatabase
import javax.inject.Inject
import javax.inject.Singleton

@OptIn(UnstableApi::class)
@Singleton
class TranscriptionRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: ListenerDatabase,
    private val transcriptionDao: TranscriptionDao,
    private val chunkSettingsDao: ChunkSettingsDao,
    private val localFileDao: LocalFileDao,
    private val podcastRepository: PodcastRepository,
    private val transcriptionServiceFactory: TranscriptionServiceFactory,
    private val settingsRepository: SettingsRepository,
    private val chunkingUseCase: ChunkingUseCase,
    private val ffmpegPreprocessUseCase: FFmpegPreprocessUseCase,
    private val gson: Gson
) : TranscriptionRepository {

    companion object {
        private const val TAG = "TranscriptionRepo"
        private const val TRANSCRIPTION_TIMEOUT_MS = 900_000L // 조각당 15분 (긴 오디오 처리 시간 고려)
        private const val WHISPER_MAX_UPLOAD_MB = 25

        // 전사 단계 추정 진행률 파라미터 (업로드 + 서버 처리 시간 대략치)
        private const val ESTIMATE_BASE_SEC = 10.0
        private const val ESTIMATE_SEC_PER_MB = 4.0
        private const val ESTIMATE_TICK_MS = 1_000L
        private val SUPPORTED_LANGUAGES = setOf(
            "en", "ko", "ja", "zh", "es", "fr", "de", "it", "pt", "ru",
            "ar", "hi", "nl", "pl", "tr", "vi", "th", "id", "cs", "sv"
        )

        /**
         * Generate a safe filename from sourceId using SHA-256.
         * This prevents hash collisions that can occur with hashCode().
         */
        fun safeFileName(sourceId: String): String {
            val bytes = MessageDigest.getInstance("SHA-256").digest(sourceId.toByteArray())
            return bytes.take(16).joinToString("") { "%02x".format(it) }
        }

        private const val AUDIO_DIR_NAME = "audio_downloads"

        // 오디오는 OS가 임의로 비울 수 있는 cacheDir 대신 filesDir에 보관
        fun audioDir(context: Context): File = File(context.filesDir, AUDIO_DIR_NAME)

        // 이전 버전의 저장 위치 (마이그레이션용)
        fun legacyAudioDir(context: Context): File = File(context.cacheDir, AUDIO_DIR_NAME)
    }

    // Application 레벨 스코프 - 화면 이동해도 유지됨
    private val transcriptionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var currentJob: Job? = null

    private val _transcriptionState = MutableStateFlow<TranscriptionState>(TranscriptionState.Idle)
    override val transcriptionState: StateFlow<TranscriptionState> = _transcriptionState.asStateFlow()

    private val okHttpClient = OkHttpClient()
    private val audioDir: File get() = audioDir(context)

    // 실행 세대 번호: 취소된 이전 실행이 늦게 상태를 덮어쓰지 못하게 한다
    @Volatile
    private var runGeneration = 0L

    /** 현재 세대의 실행일 때만 상태를 갱신 */
    private fun emitState(generation: Long, state: TranscriptionState) {
        if (generation == runGeneration) {
            _transcriptionState.value = state
        } else {
            Log.d(TAG, "Ignoring state from stale run (gen=$generation): $state")
        }
    }

    @Synchronized
    override fun startTranscription(sourceId: String, language: String) {
        // 이미 동일 sourceId로 진행 중이면 무시
        val currentState = _transcriptionState.value
        if (currentState is TranscriptionState.InProgress && currentState.sourceId == sourceId) {
            Log.d(TAG, "Transcription already in progress for $sourceId")
            return
        }

        // 이전 작업 취소 (세대를 올려 이전 실행의 상태 갱신을 무효화)
        currentJob?.cancel()
        val generation = ++runGeneration

        // 서비스 시작 "전에" InProgress로 바꿔 둔다.
        // 그래야 서비스가 StateFlow에서 이전 실행의 Complete/Error를 보고 바로 종료하지 않는다.
        _transcriptionState.value = TranscriptionState.InProgress(
            sourceId = sourceId,
            step = TranscriptionStep.DOWNLOADING,
            downloadProgress = 0f
        )

        // Start Foreground Service for background protection
        startForegroundService(sourceId, language)

        // Run transcription in protected scope
        currentJob = transcriptionScope.launch {
            runTranscription(generation, sourceId, language)
        }
    }

    private fun startForegroundService(sourceId: String, language: String) {
        try {
            val intent = TranscriptionForegroundService.createStartIntent(context, sourceId, language)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
            Log.d(TAG, "Started TranscriptionForegroundService")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start foreground service: ${e.message}", e)
            // Continue without foreground service - transcription will still run
            // but may be killed in background
        }
    }

    private fun stopForegroundService() {
        try {
            val intent = Intent(context, TranscriptionForegroundService::class.java)
            context.stopService(intent)
            Log.d(TAG, "Stopped TranscriptionForegroundService")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to stop foreground service: ${e.message}")
        }
    }

    @Synchronized
    override fun cancelTranscription() {
        currentJob?.cancel()
        currentJob = null
        runGeneration++
        _transcriptionState.value = TranscriptionState.Idle
        stopForegroundService()
    }

    private suspend fun runTranscription(generation: Long, sourceId: String, language: String) {
        val emit: (TranscriptionState) -> Unit = { emitState(generation, it) }
        fun fail(message: String) {
            emit(TranscriptionState.Error(sourceId = sourceId, message = message))
        }
        var providerName = "전사 서비스"
        try {
            Log.d(TAG, "Starting transcription for $sourceId")

            // Validate language
            if (language !in SUPPORTED_LANGUAGES) {
                fail("지원하지 않는 언어입니다: $language")
                return
            }

            // 이미 전사된 chunks가 있으면 스킵
            val existingChunks = getChunks(sourceId)
            if (existingChunks.isNotEmpty()) {
                Log.d(TAG, "Already transcribed, skipping: $sourceId")
                // 이미 전사된 에피소드를 다시 열어도 new 표시를 지운다 (새 전사 성공 경로와 동일)
                podcastRepository.markEpisodeAsRead(sourceId)
                emit(TranscriptionState.Complete(sourceId = sourceId, chunkCount = existingChunks.size))
                return
            }

            // 전사 서비스 가져오기 및 API 키 확인
            val transcriptionService = transcriptionServiceFactory.getService()
            providerName = transcriptionService.providerName
            if (!transcriptionService.hasApiKey()) {
                fail("${transcriptionService.providerName} API 키가 없습니다. 설정에서 키를 넣으면 전사할 수 있습니다.")
                return
            }

            // 설정 가져오기
            val settings = settingsRepository.settings.first()

            // 오디오 소스 찾기
            val audioSource = findAudioSource(sourceId)
            if (audioSource == null) {
                fail("오디오 주소를 찾지 못했습니다.")
                return
            }

            // Download phase
            emit(TranscriptionState.InProgress(
                sourceId = sourceId,
                step = TranscriptionStep.DOWNLOADING,
                downloadProgress = 0f
            ))

            val audioFile = when (audioSource) {
                is AudioSource.Remote -> downloadAudioFile(sourceId, audioSource.url, generation)
                is AudioSource.Local -> getLocalFile(sourceId, audioSource.uri, generation)
            }

            if (audioFile == null || !audioFile.exists()) {
                ffmpegPreprocessUseCase.cleanupTempFiles()
                fail("오디오 파일을 준비하지 못했습니다. 인터넷 연결이나 원본 파일을 확인해 주십시오.")
                return
            }

            // Preprocess audio (FFmpeg 압축 - 스킵 로직 포함)
            emit(TranscriptionState.InProgress(
                sourceId = sourceId,
                step = TranscriptionStep.PREPROCESSING,
                downloadProgress = 1f,
                preprocessProgress = 0f
            ))

            val preprocessResult = try {
                // 스킵 가능 여부 확인
                if (settings.skipPreprocessingForSmallFiles &&
                    ffmpegPreprocessUseCase.canSkipPreprocessing(audioFile)) {
                    Log.i(TAG, "Skipping preprocessing - file already optimized")
                    emit(TranscriptionState.InProgress(
                        sourceId = sourceId,
                        step = TranscriptionStep.PREPROCESSING,
                        downloadProgress = 1f,
                        preprocessProgress = 1f
                    ))
                    FFmpegPreprocessUseCase.PreprocessResult(
                        chunks = listOf(FFmpegPreprocessUseCase.AudioChunk(
                            path = audioFile.absolutePath,
                            startOffsetMs = 0,
                            durationMs = 0
                        )),
                        originalSizeMb = audioFile.length() / (1024f * 1024f),
                        processedSizeMb = audioFile.length() / (1024f * 1024f),
                        skipped = true
                    )
                } else {
                    ffmpegPreprocessUseCase.preprocess(audioFile) { progress ->
                        emit(TranscriptionState.InProgress(
                            sourceId = sourceId,
                            step = TranscriptionStep.PREPROCESSING,
                            downloadProgress = 1f,
                            preprocessProgress = progress
                        ))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Preprocessing failed, using original: ${e.message}")
                null
            }

            val parts: List<FFmpegPreprocessUseCase.AudioChunk> =
                preprocessResult?.chunks?.takeIf { it.isNotEmpty() }
                    ?: run {
                        // 전처리 실패 → 원본 그대로 전송. 25MB를 넘으면 서버가 413으로 거절하므로 미리 실패
                        val sizeMb = audioFile.length() / (1024f * 1024f)
                        if (sizeMb > WHISPER_MAX_UPLOAD_MB) {
                            ffmpegPreprocessUseCase.cleanupTempFiles()
                            fail(
                                "오디오를 압축하지 못했고, 원본(${"%.1f".format(sizeMb)}MB)은 " +
                                    "전사 한도 ${WHISPER_MAX_UPLOAD_MB}MB를 넘습니다."
                            )
                            return
                        }
                        listOf(FFmpegPreprocessUseCase.AudioChunk(audioFile.absolutePath, 0, 0))
                    }

            // Transcription phase with timeout
            emit(TranscriptionState.InProgress(
                sourceId = sourceId,
                step = TranscriptionStep.TRANSCRIBING,
                downloadProgress = 1f,
                preprocessProgress = 1f,
                transcriptionProgress = 0f
            ))

            Log.i(TAG, "Using ${transcriptionService.providerName} (${transcriptionService.modelName}), parts=${parts.size}")

            // 모든 조각을 순서대로 전사 (한 조각이라도 실패하면 전체 실패)
            val transcribedParts = mutableListOf<WhisperPartMerger.Part>()
            for ((index, part) in parts.withIndex()) {
                val partFile = File(part.path)
                val response = try {
                    transcribeWithEstimatedProgress(
                        generation = generation,
                        sourceId = sourceId,
                        partIndex = index,
                        partCount = parts.size,
                        partSizeMb = partFile.length() / (1024f * 1024f)
                    ) {
                        withTimeout(TRANSCRIPTION_TIMEOUT_MS) {
                            transcriptionService.transcribe(partFile, language)
                        }
                    }
                } catch (e: TimeoutCancellationException) {
                    ffmpegPreprocessUseCase.cleanupTempFiles()
                    fail(
                        "15분 안에 전사가 끝나지 않았습니다" +
                            (if (parts.size > 1) " - ${index + 1}/${parts.size} 조각" else "") +
                            ". 인터넷 연결을 확인해 주십시오."
                    )
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Transcription part ${index + 1}/${parts.size} failed: ${e.message}", e)
                    ffmpegPreprocessUseCase.cleanupTempFiles()
                    val base = TranscriptionErrorMapper.toUserMessage(e, transcriptionService.providerName)
                    fail(if (parts.size > 1) "$base (${index + 1}/${parts.size} 조각)" else base)
                    return
                }
                transcribedParts += WhisperPartMerger.Part(
                    response = response,
                    startOffsetMs = part.startOffsetMs,
                    durationMs = if (parts.size > 1) part.durationMs else 0L
                )
                emit(TranscriptionState.InProgress(
                    sourceId = sourceId,
                    step = TranscriptionStep.TRANSCRIBING,
                    downloadProgress = 1f,
                    preprocessProgress = 1f,
                    transcriptionProgress = (index + 1).toFloat() / parts.size
                ))
            }

            // Convert to domain model (조각별 타임스탬프를 원본 기준으로 보정해 병합)
            val whisperResult = WhisperPartMerger.merge(transcribedParts)

            // 전처리 임시 파일 정리 (원본 오디오는 재생용이므로 유지)
            ffmpegPreprocessUseCase.cleanupTempFiles()

            // Save transcription
            saveTranscription(sourceId, language, whisperResult)

            // Processing phase
            emit(TranscriptionState.InProgress(
                sourceId = sourceId,
                step = TranscriptionStep.PROCESSING,
                downloadProgress = 1f,
                preprocessProgress = 1f,
                transcriptionProgress = 1f
            ))

            val chunkSettings = settings.toChunkSettings()
            val chunks = chunkingUseCase.process(
                whisperResult = whisperResult,
                sentenceOnly = chunkSettings.sentenceOnly,
                minChunkMs = chunkSettings.minChunkMs,
                maxChunkMs = chunkSettings.maxChunkMs
            )

            saveChunks(sourceId, chunks)
            saveChunkSettings(sourceId, chunkSettings)

            // 전사 성공 시 에피소드를 읽음 처리 (new 표시 제거)
            podcastRepository.markEpisodeAsRead(sourceId)

            Log.d(TAG, "Transcription complete: $sourceId, ${chunks.size} chunks")
            emit(TranscriptionState.Complete(sourceId = sourceId, chunkCount = chunks.size))

        } catch (e: CancellationException) {
            // 취소는 실패가 아님: 상태/파일을 건드리지 않고 그대로 전파
            Log.d(TAG, "Transcription cancelled: $sourceId")
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Transcription failed: ${e.message}", e)
            // 다운로드한 오디오는 지우지 않는다 (재시도 시 재다운로드 방지, 재생에도 사용)
            ffmpegPreprocessUseCase.cleanupTempFiles()
            fail(TranscriptionErrorMapper.toUserMessage(e, providerName))
        }
    }

    /**
     * 전사 API는 진행률을 알려주지 않으므로, 응답을 기다리는 동안 경과 시간 기반 추정 진행률을 낸다.
     * 조각 크기로 예상 시간을 잡고 1 - e^(-t/예상) 곡선으로 올리되 조각 몫의 95%를 넘지 않는다.
     */
    private suspend fun <T> transcribeWithEstimatedProgress(
        generation: Long,
        sourceId: String,
        partIndex: Int,
        partCount: Int,
        partSizeMb: Float,
        block: suspend () -> T
    ): T = coroutineScope {
        val expectedSec = (ESTIMATE_BASE_SEC + partSizeMb * ESTIMATE_SEC_PER_MB).coerceAtLeast(ESTIMATE_BASE_SEC)
        val ticker = launch {
            val startedAt = System.currentTimeMillis()
            while (isActive) {
                delay(ESTIMATE_TICK_MS)
                val elapsedSec = (System.currentTimeMillis() - startedAt) / 1000.0
                val partFraction = (1.0 - exp(-elapsedSec / expectedSec)).toFloat().coerceAtMost(0.95f)
                emitState(generation, TranscriptionState.InProgress(
                    sourceId = sourceId,
                    step = TranscriptionStep.TRANSCRIBING,
                    downloadProgress = 1f,
                    preprocessProgress = 1f,
                    transcriptionProgress = (partIndex + partFraction) / partCount
                ))
            }
        }
        try {
            block()
        } finally {
            ticker.cancel()
        }
    }

    private sealed class AudioSource {
        data class Remote(val url: String) : AudioSource()
        data class Local(val uri: String) : AudioSource()
    }

    private suspend fun findAudioSource(sourceId: String): AudioSource? {
        // 1. 팟캐스트 에피소드에서 찾기
        val episode = podcastRepository.getEpisode(sourceId)
        if (episode != null) {
            return AudioSource.Remote(episode.audioUrl)
        }

        // 2. 로컬 파일에서 찾기
        val localFile = localFileDao.getFile(sourceId)
        if (localFile != null) {
            return AudioSource.Local(localFile.uri)
        }

        return null
    }

    private suspend fun downloadAudioFile(
        sourceId: String,
        url: String,
        generation: Long = runGeneration,
        onProgress: ((Float) -> Unit)? = null
    ): File? = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "downloadAudioFile: $url")
            audioDir.mkdirs()
            val fileName = "${safeFileName(sourceId)}.mp3"
            val targetFile = File(audioDir, fileName)

            // 캐시된 파일 재사용
            if (targetFile.exists() && targetFile.length() > 0) {
                Log.d(TAG, "Using cached file")
                updateDownloadProgress(sourceId, 1f, generation)
                return@withContext targetFile
            }

            val request = Request.Builder().url(url).build()
            // 중단된 다운로드가 완성 파일로 남지 않도록 임시 파일에 쓴 뒤 이동
            val partFile = File(audioDir, "$fileName.part")
            val ok = okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.e(TAG, "Download failed: ${response.code}")
                    return@use false
                }
                val body = response.body ?: return@use false
                val contentLength = body.contentLength()
                var downloadedBytes = 0L

                body.byteStream().use { inputStream ->
                    partFile.outputStream().use { outputStream ->
                        val buffer = ByteArray(8192)
                        var bytesRead: Int
                        while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                            ensureActive()
                            outputStream.write(buffer, 0, bytesRead)
                            downloadedBytes += bytesRead
                            if (contentLength > 0) {
                                val progress = downloadedBytes.toFloat() / contentLength
                                updateDownloadProgress(sourceId, progress, generation)
                                onProgress?.invoke(progress)
                            }
                        }
                    }
                }
                true
            }
            if (!ok) {
                partFile.delete()
                return@withContext null
            }

            if (!partFile.renameTo(targetFile)) {
                partFile.delete()
                return@withContext null
            }
            Log.d(TAG, "Download complete: ${targetFile.length()} bytes")
            updateDownloadProgress(sourceId, 1f, generation)
            targetFile
        } catch (e: CancellationException) {
            File(audioDir, "${safeFileName(sourceId)}.mp3.part").delete()
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Download error: ${e.message}", e)
            File(audioDir, "${safeFileName(sourceId)}.mp3.part").delete()
            null
        }
    }

    private fun updateDownloadProgress(sourceId: String, progress: Float, generation: Long) {
        if (generation != runGeneration) return
        val current = _transcriptionState.value
        if (current is TranscriptionState.InProgress && current.sourceId == sourceId) {
            emitState(generation, current.copy(downloadProgress = progress))
        }
    }

    private fun getLocalFile(sourceId: String, uri: String, generation: Long = runGeneration): File? {
        return try {
            if (uri.startsWith("content://")) {
                val inputStream = context.contentResolver.openInputStream(android.net.Uri.parse(uri))
                    ?: return null

                audioDir.mkdirs()
                val fileName = "${safeFileName(sourceId)}.mp3"
                val targetFile = File(audioDir, fileName)

                val partFile = File(audioDir, "$fileName.part")
                inputStream.use { input ->
                    partFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                if (!partFile.renameTo(targetFile)) {
                    partFile.delete()
                    return null
                }
                updateDownloadProgress(sourceId, 1f, generation)
                targetFile
            } else {
                updateDownloadProgress(sourceId, 1f, generation)
                File(uri)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Local file copy failed: ${e.message}", e)
            null
        }
    }

    override suspend fun restoreAudioFile(sourceId: String): String? = withContext(Dispatchers.IO) {
        Log.d(TAG, "restoreAudioFile: $sourceId")
        AudioRestoreTracker.progress.value = AudioRestoreTracker.Progress(sourceId, null)
        try {
            val audioFile = when (val audioSource = findAudioSource(sourceId)) {
                is AudioSource.Remote -> downloadAudioFile(sourceId, audioSource.url, onProgress = { p ->
                    AudioRestoreTracker.progress.value = AudioRestoreTracker.Progress(sourceId, p)
                })
                is AudioSource.Local -> getLocalFile(sourceId, audioSource.uri)
                null -> null
            }
            audioFile?.takeIf { it.exists() && it.length() > 0 }?.absolutePath
        } finally {
            // 다른 항목의 다시 받기 진행률은 건드리지 않음
            if (AudioRestoreTracker.progress.value?.sourceId == sourceId) {
                AudioRestoreTracker.progress.value = null
            }
        }
    }

    // 기존 Repository 메서드들

    override suspend fun hasTranscription(sourceId: String, language: String): Boolean {
        return transcriptionDao.hasTranscription(sourceId, language)
    }

    override suspend fun getTranscription(sourceId: String): WhisperResult? {
        val entity = transcriptionDao.getTranscription(sourceId) ?: return null
        return WhisperResult(
            text = entity.fullText,
            segments = gson.fromJson(entity.segmentsJson, Array<Segment>::class.java).toList(),
            words = gson.fromJson(entity.wordsJson, Array<Word>::class.java).toList()
        )
    }

    override suspend fun saveTranscription(sourceId: String, language: String, result: WhisperResult) {
        val entity = TranscriptionResultEntity(
            sourceId = sourceId,
            language = language,
            fullText = result.text,
            segmentsJson = gson.toJson(result.segments),
            wordsJson = gson.toJson(result.words),
            createdAt = System.currentTimeMillis()
        )
        transcriptionDao.insertTranscription(entity)
    }

    override suspend fun getChunks(sourceId: String): List<Chunk> {
        return transcriptionDao.getChunksList(sourceId).map { it.toDomain() }
    }

    override fun observeChunks(sourceId: String): Flow<List<Chunk>> {
        return transcriptionDao.getChunks(sourceId).map { entities ->
            entities.map { it.toDomain() }
        }
    }

    override suspend fun saveChunks(sourceId: String, chunks: List<Chunk>) {
        val entities = chunks.map { chunk ->
            ChunkEntity(
                sourceId = sourceId,
                orderIndex = chunk.orderIndex,
                startMs = chunk.startMs,
                endMs = chunk.endMs,
                displayText = chunk.displayText
            )
        }
        // Use transaction to ensure atomicity - concurrent readers will either see
        // all old chunks or all new chunks, but never an empty list
        database.withTransaction {
            transcriptionDao.deleteChunks(sourceId)
            transcriptionDao.insertChunks(entities)
        }
    }

    override suspend fun deleteChunks(sourceId: String) {
        transcriptionDao.deleteChunks(sourceId)
    }

    override suspend fun getChunkSettings(sourceId: String): ChunkSettings? {
        val entity = chunkSettingsDao.getSettings(sourceId) ?: return null
        return ChunkSettings(
            sentenceOnly = entity.sentenceOnly,
            minChunkMs = entity.minChunkMs,
            maxChunkMs = entity.maxChunkMs
        )
    }

    override suspend fun saveChunkSettings(sourceId: String, settings: ChunkSettings) {
        val entity = ChunkSettingsEntity(
            sourceId = sourceId,
            sentenceOnly = settings.sentenceOnly,
            minChunkMs = settings.minChunkMs,
            maxChunkMs = settings.maxChunkMs,
            updatedAt = System.currentTimeMillis()
        )
        chunkSettingsDao.insertSettings(entity)
    }

    private fun ChunkEntity.toDomain() = Chunk(
        orderIndex = orderIndex,
        startMs = startMs,
        endMs = endMs,
        displayText = displayText
    )
}
