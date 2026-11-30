package com.listener.service

import android.util.Log
import com.listener.data.local.db.dao.LocalFileDao
import com.listener.data.local.db.dao.PodcastDao
import com.listener.data.local.db.dao.TranscriptionQueueDao
import com.listener.data.local.db.entity.TranscriptionQueueEntity
import com.listener.data.local.db.entity.TranscriptionQueueStatus
import com.listener.data.repository.SettingsRepository
import com.listener.domain.repository.TranscriptionRepository
import com.listener.domain.repository.TranscriptionState
import com.listener.domain.repository.TranscriptionStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

data class QueueItem(
    val id: Long,
    val sourceId: String,
    val sourceType: String,
    val title: String,
    val subtitle: String,
    val status: TranscriptionQueueStatus,
    val progress: Float,
    val errorMessage: String?,
    val orderIndex: Int
)

data class TranscriptionQueueState(
    val currentItem: QueueItem? = null,
    val pendingItems: List<QueueItem> = emptyList(),
    val completedItems: List<QueueItem> = emptyList(),
    val failedItems: List<QueueItem> = emptyList()
) {
    val allItems: List<QueueItem>
        get() = listOfNotNull(currentItem) + pendingItems + failedItems + completedItems

    val pendingCount: Int get() = pendingItems.size
    val isProcessing: Boolean get() = currentItem != null
}

@Singleton
class TranscriptionQueueManager @Inject constructor(
    private val transcriptionQueueDao: TranscriptionQueueDao,
    private val transcriptionRepository: TranscriptionRepository,
    private val podcastDao: PodcastDao,
    private val localFileDao: LocalFileDao,
    private val settingsRepository: SettingsRepository
) {
    companion object {
        private const val TAG = "TranscriptionQueue"
        private const val PROGRESS_WRITE_STEP = 0.01f
        private val IN_PROGRESS_STATUSES = listOf(
            TranscriptionQueueStatus.DOWNLOADING,
            TranscriptionQueueStatus.TRANSCRIBING,
            TranscriptionQueueStatus.PROCESSING
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _queueState = MutableStateFlow(TranscriptionQueueState())
    val queueState: StateFlow<TranscriptionQueueState> = _queueState.asStateFlow()

    // 다음 항목 시작/추가를 직렬화 (빠른 연속 추가로 두 항목이 동시에 시작되는 것 방지)
    private val queueMutex = Mutex()

    // 이 프로세스에서 마지막으로 진행 중이었던 sourceId (Idle = 취소 판단용)
    private var lastActiveSourceId: String? = null

    // 진행률 DB 쓰기 스로틀 (다운로드 버퍼마다 쓰지 않도록)
    private var lastWrittenProgress: Triple<Long, String, Float>? = null

    init {
        scope.launch {
            // 큐 DB 변경 관찰
            transcriptionQueueDao.observeAll().collect { entities ->
                updateQueueState(entities)
            }
        }

        scope.launch {
            // 프로세스 사망 후 진행 중으로 남은 항목은 실제로는 아무도 처리하지 않으므로 대기로 되돌림
            try {
                val reset = queueMutex.withLock { transcriptionQueueDao.resetInProgressToPending() }
                if (reset > 0) Log.i(TAG, "Reset $reset stale in-progress item(s) to PENDING")
                processNextItem()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to restore queue on startup", e)
            }
        }

        scope.launch {
            // 전사 상태 관찰
            transcriptionRepository.transcriptionState.collect { state ->
                try {
                    handleTranscriptionState(state)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 핸들러 오류로 앱이 죽거나 수집이 멈추지 않도록 한다
                    Log.e(TAG, "Failed to handle transcription state: $state", e)
                }
            }
        }
    }

    private fun updateQueueState(entities: List<TranscriptionQueueEntity>) {
        val items = entities.map { it.toQueueItem() }

        val currentItem = items.find { it.status in IN_PROGRESS_STATUSES }

        val pendingItems = items.filter { it.status == TranscriptionQueueStatus.PENDING }
            .sortedBy { it.orderIndex }

        val completedItems = items.filter { it.status == TranscriptionQueueStatus.COMPLETED }

        val failedItems = items.filter { it.status == TranscriptionQueueStatus.FAILED }

        _queueState.value = TranscriptionQueueState(
            currentItem = currentItem,
            pendingItems = pendingItems,
            completedItems = completedItems,
            failedItems = failedItems
        )
    }

    /**
     * Repository 상태를 큐 DB에 반영한다.
     * 메모리의 _queueState는 DB 반영이 늦을 수 있으므로 판단은 항상 DB 기준으로 한다.
     */
    private suspend fun handleTranscriptionState(state: TranscriptionState) {
        when (state) {
            is TranscriptionState.InProgress -> {
                lastActiveSourceId = state.sourceId
                val row = transcriptionQueueDao.getBySourceId(state.sourceId)
                if (row == null ||
                    row.status == TranscriptionQueueStatus.COMPLETED.name ||
                    row.status == TranscriptionQueueStatus.FAILED.name
                ) {
                    // 큐 밖에서 시작된 전사 (예: 전사 화면에서 직접 시작). 큐의 진행 중 항목이 밀려났으면 대기로 되돌림
                    transcriptionQueueDao.resetInProgressExcept(state.sourceId)
                    return
                }
                // 다른 전사에 밀려난 진행 중 항목은 대기로 되돌림 (나중에 다시 처리)
                transcriptionQueueDao.resetInProgressExcept(state.sourceId)

                val status = when (state.step) {
                    TranscriptionStep.DOWNLOADING -> TranscriptionQueueStatus.DOWNLOADING
                    TranscriptionStep.PREPROCESSING -> TranscriptionQueueStatus.DOWNLOADING // 압축도 다운로드 단계로 표시
                    TranscriptionStep.TRANSCRIBING -> TranscriptionQueueStatus.TRANSCRIBING
                    TranscriptionStep.PROCESSING -> TranscriptionQueueStatus.PROCESSING
                }
                val progress = when (state.step) {
                    TranscriptionStep.DOWNLOADING -> state.downloadProgress * 0.15f
                    TranscriptionStep.PREPROCESSING -> 0.15f + state.preprocessProgress * 0.15f
                    TranscriptionStep.TRANSCRIBING -> 0.30f + state.transcriptionProgress * 0.55f
                    TranscriptionStep.PROCESSING -> 0.95f
                }
                val last = lastWrittenProgress
                val shouldWrite = last == null || last.first != row.id || last.second != status.name ||
                    kotlin.math.abs(last.third - progress) >= PROGRESS_WRITE_STEP ||
                    row.status != status.name
                if (shouldWrite) {
                    transcriptionQueueDao.updateProgress(row.id, status.name, progress)
                    lastWrittenProgress = Triple(row.id, status.name, progress)
                }
            }

            is TranscriptionState.Complete -> {
                lastActiveSourceId = null
                val row = transcriptionQueueDao.getBySourceId(state.sourceId)
                if (row != null && row.status != TranscriptionQueueStatus.COMPLETED.name) {
                    Log.d(TAG, "Transcription complete for ${row.title}")
                    transcriptionQueueDao.markCompleted(
                        id = row.id,
                        status = TranscriptionQueueStatus.COMPLETED.name,
                        progress = 1f,
                        completedAt = System.currentTimeMillis()
                    )
                }
                // 다음 아이템 처리 (가드가 있어 중복 호출해도 안전)
                processNextItem()
            }

            is TranscriptionState.Error -> {
                lastActiveSourceId = null
                val row = transcriptionQueueDao.getBySourceId(state.sourceId)
                if (row != null && row.status != TranscriptionQueueStatus.COMPLETED.name) {
                    Log.e(TAG, "Transcription failed for ${row.title}: ${state.message}")
                    transcriptionQueueDao.updateError(
                        row.id,
                        TranscriptionQueueStatus.FAILED.name,
                        state.message
                    )
                }
                // 다음 아이템 처리 (실패해도 계속)
                processNextItem()
            }

            is TranscriptionState.Idle -> {
                // 이 프로세스에서 진행 중이던 전사가 취소된 경우에만 처리 (앱 시작 직후 Idle은 무시)
                val cancelledSourceId = lastActiveSourceId ?: return
                lastActiveSourceId = null
                val row = transcriptionQueueDao.getCurrentProcessing()
                if (row != null && row.sourceId == cancelledSourceId &&
                    transcriptionRepository.transcriptionState.value is TranscriptionState.Idle
                ) {
                    Log.d(TAG, "Transcription cancelled for ${row.title}")
                    transcriptionQueueDao.updateError(
                        row.id,
                        TranscriptionQueueStatus.FAILED.name,
                        "전사를 취소했습니다."
                    )
                }
                processNextItem()
            }
        }
    }

    private suspend fun processNextItem() {
        queueMutex.withLock { processNextItemLocked() }
    }

    /** queueMutex를 잡은 상태에서만 호출 */
    private suspend fun processNextItemLocked() {
        // 이미 큐 항목이 진행 중이면 시작하지 않음 (DB 기준)
        if (transcriptionQueueDao.getCurrentProcessing() != null) {
            Log.d(TAG, "An item is already processing")
            return
        }
        // 큐 밖에서 시작된 전사가 진행 중이면 끝날 때까지 기다림 (완료/오류 시 다시 호출됨)
        if (transcriptionRepository.transcriptionState.value is TranscriptionState.InProgress) {
            Log.d(TAG, "Another transcription is running, waiting")
            return
        }
        val nextItem = transcriptionQueueDao.getNextPending()
        if (nextItem != null) {
            Log.d(TAG, "Starting transcription for ${nextItem.title}")
            val language = settingsRepository.settings.first().transcriptionLanguage
            transcriptionQueueDao.update(
                nextItem.copy(
                    status = TranscriptionQueueStatus.DOWNLOADING.name,
                    progress = 0f,
                    errorMessage = null,
                    startedAt = System.currentTimeMillis()
                )
            )
            // startTranscription은 동기적으로 상태를 InProgress로 바꾼다
            transcriptionRepository.startTranscription(nextItem.sourceId, language)
        } else {
            Log.d(TAG, "Queue empty, nothing to process")
        }
    }

    /**
     * 미리 전사할 항목 추가
     * @param priority 0 지금 재생하려는 것 > 1 이어서 듣기 > 2 플레이리스트 (작을수록 먼저)
     */
    suspend fun addToQueue(
        sourceId: String,
        sourceType: String,
        priority: Int = TranscriptionQueueEntity.PRIORITY_PLAYLIST
    ): Long {
        val id = queueMutex.withLock {
            // 이미 큐에 있으면 우선순위만 올림 (실패했던 항목은 다시 시도)
            val existing = transcriptionQueueDao.getBySourceId(sourceId)
            if (existing != null && transcriptionRepository.getChunks(sourceId).isEmpty()) {
                transcriptionQueueDao.raisePriority(existing.id, priority)
                if (existing.status == TranscriptionQueueStatus.FAILED.name ||
                    existing.status == TranscriptionQueueStatus.COMPLETED.name
                ) {
                    transcriptionQueueDao.update(
                        existing.copy(
                            status = TranscriptionQueueStatus.PENDING.name,
                            progress = 0f,
                            errorMessage = null,
                            priority = minOf(existing.priority, priority)
                        )
                    )
                }
                Log.d(TAG, "Source $sourceId already in queue (priority=$priority)")
                processNextItemLocked()
                return existing.id
            }
            if (existing != null) {
                Log.d(TAG, "Source $sourceId already in queue")
                return existing.id
            }

            // 이미 전사가 완료된 경우 확인
            val existingChunks = transcriptionRepository.getChunks(sourceId)
            if (existingChunks.isNotEmpty()) {
                Log.d(TAG, "Source $sourceId already transcribed")
                return -1
            }

            // 제목과 부제목 가져오기
            val (title, subtitle) = getSourceInfo(sourceId, sourceType)

            val maxOrderIndex = transcriptionQueueDao.getMaxOrderIndex() ?: -1
            val entity = TranscriptionQueueEntity(
                sourceId = sourceId,
                sourceType = sourceType,
                title = title,
                subtitle = subtitle,
                orderIndex = maxOrderIndex + 1,
                priority = priority
            )

            val newId = transcriptionQueueDao.insert(entity)
            Log.d(TAG, "Added to queue: $title (id=$newId)")

            // 현재 처리 중인 게 없으면 시작 (DB/Repository 상태 기준으로 판단)
            processNextItemLocked()
            newId
        }
        return id
    }

    private suspend fun getSourceInfo(sourceId: String, sourceType: String): Pair<String, String> {
        return when (sourceType) {
            "PODCAST_EPISODE" -> {
                val episode = podcastDao.getEpisode(sourceId)
                if (episode != null) {
                    val podcast = podcastDao.getSubscription(episode.feedUrl)
                    Pair(episode.title, podcast?.title ?: "팟캐스트")
                } else {
                    Pair("알 수 없는 에피소드", "팟캐스트")
                }
            }
            "LOCAL_FILE" -> {
                val file = localFileDao.getFile(sourceId)
                Pair(file?.displayName ?: "알 수 없는 파일", "로컬 파일")
            }
            else -> Pair("알 수 없음", "알 수 없음")
        }
    }

    suspend fun removeFromQueue(id: Long) {
        val item = transcriptionQueueDao.getById(id) ?: return
        val wasProcessing = item.status in IN_PROGRESS_STATUSES.map { it.name }
        // 먼저 행을 지워야 취소(Idle) 처리에서 이 항목을 실패로 표시하지 않는다
        transcriptionQueueDao.deleteById(id)
        Log.d(TAG, "Removed from queue: ${item.title}")
        if (wasProcessing) {
            // 현재 진행 중인 아이템이면 취소 후 다음 항목 진행
            val state = transcriptionRepository.transcriptionState.value
            if (state is TranscriptionState.InProgress && state.sourceId == item.sourceId) {
                lastActiveSourceId = null
                transcriptionRepository.cancelTranscription()
            }
            processNextItem()
        }
    }

    suspend fun reorderQueue(fromIndex: Int, toIndex: Int) {
        val pendingItems = transcriptionQueueDao.getByStatus(TranscriptionQueueStatus.PENDING.name)
            .sortedBy { it.orderIndex }

        if (fromIndex < 0 || fromIndex >= pendingItems.size ||
            toIndex < 0 || toIndex >= pendingItems.size
        ) {
            return
        }

        val mutableList = pendingItems.toMutableList()
        val movedItem = mutableList.removeAt(fromIndex)
        mutableList.add(toIndex, movedItem)

        mutableList.forEachIndexed { index, item ->
            if (item.orderIndex != index) {
                transcriptionQueueDao.updateOrderIndex(item.id, index)
            }
        }
    }

    suspend fun retry(id: Long) {
        val item = transcriptionQueueDao.getById(id) ?: return
        if (item.status == TranscriptionQueueStatus.FAILED.name) {
            transcriptionQueueDao.update(
                item.copy(
                    status = TranscriptionQueueStatus.PENDING.name,
                    progress = 0f,
                    errorMessage = null
                )
            )
            // 현재 처리 중인 게 없으면 시작 (processNextItem이 직접 확인)
            processNextItem()
        }
    }

    suspend fun clearCompleted() {
        transcriptionQueueDao.deleteCompleted()
    }

    private fun TranscriptionQueueEntity.toQueueItem() = QueueItem(
        id = id,
        sourceId = sourceId,
        sourceType = sourceType,
        title = title,
        subtitle = subtitle,
        status = try {
            TranscriptionQueueStatus.valueOf(status)
        } catch (e: Exception) {
            TranscriptionQueueStatus.PENDING
        },
        progress = progress,
        errorMessage = errorMessage,
        orderIndex = orderIndex
    )
}
