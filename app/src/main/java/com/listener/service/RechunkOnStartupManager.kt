package com.listener.service

import android.util.Log
import com.listener.data.local.db.dao.TranscriptionDao
import com.listener.data.repository.SettingsRepository
import com.listener.data.repository.toChunkSettings
import com.listener.domain.model.ChunkSettings
import com.listener.domain.repository.TranscriptionRepository
import com.listener.domain.usecase.RechunkUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 청크 설정(최소/최대 길이, 문장 단위)을 저장된 전사 결과에 적용
 *
 * - 앱 시작 시: 현재 설정과 다른 설정으로 만들어진 전사가 있으면 재계산
 * - 설정 화면에서 값을 바꾸면: 슬라이더 조작이 끝날 때까지 잠시 기다린 뒤 바로 재계산
 *   (예전에는 앱을 완전히 다시 켜야만 적용되어 "최대 청크 길이"가 동작하지 않는 것처럼 보였음)
 * - 재생 중인 콘텐츠는 PlayerViewModel이 DB 변경을 관찰해 새 청크로 교체
 */
@Singleton
class RechunkOnStartupManager @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val transcriptionDao: TranscriptionDao,
    private val transcriptionRepository: TranscriptionRepository,
    private val rechunkUseCase: RechunkUseCase
) {
    companion object {
        private const val TAG = "RechunkOnStartup"
        private const val SETTLE_DELAY_MS = 800L
    }

    private val _isRechunking = MutableStateFlow(false)
    val isRechunking: StateFlow<Boolean> = _isRechunking.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        scope.launch {
            var isFirst = true
            settingsRepository.settings
                .map { it.toChunkSettings() }
                .distinctUntilChanged()
                .combine(settingsRepository.pendingRechunk) { settings, pending -> settings to pending }
                .collectLatest { (chunkSettings, pending) ->
                    val startup = isFirst
                    isFirst = false
                    if (!pending && !startup) return@collectLatest
                    // 슬라이더를 끄는 동안 매 단계마다 재계산하지 않도록 잠시 대기 (새 값이 오면 취소됨)
                    if (!startup) delay(SETTLE_DELAY_MS)
                    rechunkAll(chunkSettings)
                }
        }
    }

    private suspend fun rechunkAll(chunkSettings: ChunkSettings) {
        try {
            val transcriptions = transcriptionDao.getAllTranscriptionsList()
            var changed = 0
            for (transcription in transcriptions) {
                val sourceId = transcription.sourceId
                if (transcriptionRepository.getChunkSettings(sourceId) == chunkSettings) continue

                _isRechunking.value = true
                Log.d(TAG, "Rechunking: $sourceId -> $chunkSettings")
                // 한 콘텐츠의 청크 저장과 녹음 정리는 중간에 끊기지 않도록
                withContext(NonCancellable) {
                    rechunkUseCase.execute(
                        sourceId = sourceId,
                        newSettings = chunkSettings,
                        deleteRecordings = true
                    )
                }
                changed++
            }
            settingsRepository.clearPendingRechunkIfApplied(chunkSettings)
            Log.d(TAG, "Rechunk complete: $changed of ${transcriptions.size} updated")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Rechunk failed: ${e.message}", e)
        } finally {
            _isRechunking.value = false
        }
    }
}
