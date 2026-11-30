package com.listener.presentation.player

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.listener.data.local.db.dao.LocalFileDao
import com.listener.data.local.db.dao.PlaylistDao
import com.listener.data.local.db.dao.PodcastDao
import com.listener.data.local.db.dao.RecentLearningDao
import com.listener.data.local.db.entity.PlaylistItemEntity
import com.listener.domain.model.Chunk
import com.listener.domain.model.LearningSettings
import com.listener.domain.model.PlaybackState
import com.listener.domain.model.PlayMode
import com.listener.domain.repository.TranscriptionRepository
import com.listener.data.repository.SettingsRepository
import com.listener.service.PlaybackController
import com.listener.service.TranscriptionQueueManager
import com.listener.data.repository.ListeningQueueRepository
import com.listener.data.local.db.entity.TranscriptionQueueEntity
import com.listener.domain.repository.TranscriptionState
import com.listener.domain.repository.TranscriptionStep
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.combine
import javax.inject.Inject

data class PlayerUiState(
    val error: String? = null,
    /** 잠깐 띄울 안내 (예: 오디오를 다시 받는 중) */
    val info: String? = null,
    /** 아직 전사 안 된 항목을 재생하려 해서 준비(다운로드·전사) 중이면 그 상태 */
    val preparing: PreparingUi? = null
)

data class PreparingUi(
    val sourceId: String,
    val title: String,
    /** 진행 단계 문구 (예: "오디오 받는 중", "전사 중") */
    val step: String,
    /** 0..1, 모르면 null */
    val fraction: Float? = null,
    /** 실패했으면 그 이유 (화면에 남겨 두고 다시 시도 버튼을 보여줌) */
    val error: String? = null
)

/**
 * D2: 네비게이션 이벤트 (전사 미완료 시 TranscriptionScreen으로 이동)
 */
sealed class PlayerNavigationEvent {
    data object None : PlayerNavigationEvent()
    data class NavigateToTranscription(val sourceId: String) : PlayerNavigationEvent()
}

@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val transcriptionRepository: TranscriptionRepository,
    private val playlistDao: PlaylistDao,
    private val podcastDao: PodcastDao,
    private val localFileDao: LocalFileDao,
    private val recentLearningDao: RecentLearningDao,
    private val playbackController: PlaybackController,
    private val settingsRepository: SettingsRepository,
    private val listeningQueue: ListeningQueueRepository,
    private val transcriptionQueueManager: TranscriptionQueueManager
) : ViewModel() {

    private sealed class NavigationAction {
        data object Next : NavigationAction()
        data object Previous : NavigationAction()
        data class SeekTo(val index: Int) : NavigationAction()
    }

    companion object {
        private const val TAG = "PlayerViewModel"
        /** 플레이어의 '목록'은 항상 이어서 듣기 — playlistItems의 playlistId 자리에 쓰는 표시값 */
        const val LISTENING_QUEUE_ID = -1L
    }

    // Use playback state from controller
    val playbackState: StateFlow<PlaybackState> = playbackController.playbackState

    // Expose app settings for UI (e.g., chunk font size)
    val appSettings = settingsRepository.settings

    // UI state for errors
    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    /** 지금 불러오는 중인 항목 (sourceId, 제목) — 오디오 다시 받기 진행률을 이 항목 것만 보여주기 위해 */
    private val loadingTarget = MutableStateFlow<Pair<String, String>?>(null)

    data class AudioRestoreUi(val title: String, val fraction: Float?)

    /** 오디오 파일을 다시 받는 중이면 진행률 (플레이어에 표시) */
    val audioRestore: StateFlow<AudioRestoreUi?> = combine(
        com.listener.data.repository.AudioRestoreTracker.progress,
        loadingTarget
    ) { progress, target ->
        if (progress != null && target != null && progress.sourceId == target.first) {
            AudioRestoreUi(target.second, progress.fraction)
        } else null
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 항목 불러오기는 한 번에 하나만 — 새로 고르면 이전 불러오기(오래 걸리는 다시 받기 포함)를 취소 */
    private var loadJob: Job? = null

    private fun launchLoad(block: suspend () -> Unit) {
        loadJob?.cancel()
        // 다른 항목을 고르면 이전 항목의 준비(전사 대기) 표시도 지움 — 전사 자체는 뒤에서 계속됨
        _uiState.update { it.copy(preparing = null) }
        loadJob = viewModelScope.launch { block() }
    }

    private enum class LoadResult { LOADED, NEEDS_TRANSCRIPTION, FAILED }

    private val _chunks = MutableStateFlow<List<Chunk>>(emptyList())
    val chunks: StateFlow<List<Chunk>> = _chunks.asStateFlow()

    // Playlist state
    private val _playlistId = MutableStateFlow<Long?>(null)
    val playlistId: StateFlow<Long?> = _playlistId.asStateFlow()

    private val _playlistItems = MutableStateFlow<List<PlaylistItemEntity>>(emptyList())
    val playlistItems: StateFlow<List<PlaylistItemEntity>> = _playlistItems.asStateFlow()

    private val _currentPlaylistItemIndex = MutableStateFlow(0)
    val currentPlaylistItemIndex: StateFlow<Int> = _currentPlaylistItemIndex.asStateFlow()

    // Track recordings per chunk index
    private val recordings = mutableMapOf<Int, String>()

    private val navigationChannel = Channel<NavigationAction>(Channel.UNLIMITED)

    // A1: seekToChunk debounce - 300ms 내 마지막 요청만 처리
    private var seekJob: Job? = null

    // 설정 변경으로 청크가 재계산되면 재생 중인 콘텐츠에도 반영
    private var chunkObserveJob: Job? = null

    // 플레이리스트 자동 전환 중복 방지 (contentComplete가 남아 있는 동안 여러 번 넘어가지 않도록)
    private var isAdvancingPlaylist = false

    // D2: 네비게이션 이벤트 (전사 미완료 시 TranscriptionScreen으로 이동)
    private val _navigationEvent = MutableStateFlow<PlayerNavigationEvent>(PlayerNavigationEvent.None)
    val navigationEvent: StateFlow<PlayerNavigationEvent> = _navigationEvent.asStateFlow()

    // BUG-H1 Fix: Current content metadata as StateFlow for MiniPlayer
    data class ContentMetadata(
        val sourceId: String = "",
        val title: String = "",
        val subtitle: String = "",
        val artworkUrl: String? = null
    )

    private val _contentMetadata = MutableStateFlow(ContentMetadata())
    val contentMetadata: StateFlow<ContentMetadata> = _contentMetadata.asStateFlow()

    // 하위 호환성을 위한 프로퍼티 (기존 코드에서 사용)
    private val currentSourceId: String get() = _contentMetadata.value.sourceId
    private val currentTitle: String get() = _contentMetadata.value.title
    private val currentSubtitle: String get() = _contentMetadata.value.subtitle
    private val currentArtworkUrl: String? get() = _contentMetadata.value.artworkUrl

    init {
        // Bind to PlaybackService when ViewModel is created
        playbackController.bindService()

        // 저장된 PlayMode 로드 및 동기화
        viewModelScope.launch {
            settingsRepository.settings.collect { appSettings ->
                try {
                    val savedPlayMode = PlayMode.valueOf(appSettings.playMode)
                    val currentSettings = playbackState.value.settings
                    if (currentSettings.playMode != savedPlayMode) {
                        playbackController.updateSettings(currentSettings.copy(playMode = savedPlayMode))
                    }
                } catch (e: IllegalArgumentException) {
                    // Invalid play mode value, ignore
                }
            }
        }

        // 네비게이션 큐 - 순차 실행으로 레이스 컨디션 방지
        // Note: SeekTo는 debounce 패턴 사용 (seekJob)
        viewModelScope.launch {
            navigationChannel.consumeAsFlow().collect { action ->
                when (action) {
                    is NavigationAction.Next -> playbackController.nextChunk()
                    is NavigationAction.Previous -> playbackController.previousChunk()
                    is NavigationAction.SeekTo -> { /* A1: debounce로 직접 처리됨 */ }
                }
            }
        }

        // 이어서 듣기 목록 → 플레이어의 이전/다음 항목 목록
        // 현재 항목 = 지금 불러오는 항목(준비 중 포함) 또는 화면에 떠 있는 항목
        viewModelScope.launch {
            combine(listeningQueue.observe(), loadingTarget, _contentMetadata) { queue, target, meta ->
                queue to (target?.first ?: meta.sourceId)
            }.collect { (queue, current) ->
                _playlistItems.value = queue.map {
                    PlaylistItemEntity(
                        id = it.id,
                        playlistId = LISTENING_QUEUE_ID,
                        sourceId = it.sourceId,
                        sourceType = it.sourceType,
                        orderIndex = it.orderIndex,
                        addedAt = it.addedAt
                    )
                }
                _playlistId.value = if (queue.isEmpty()) null else LISTENING_QUEUE_ID
                _currentPlaylistItemIndex.value = queue.indexOfFirst { it.sourceId == current }
            }
        }

        // D1: 플레이리스트 자동 전환 - contentComplete 관찰
        viewModelScope.launch {
            playbackController.playbackState.collect { state ->
                if (!state.contentComplete) {
                    isAdvancingPlaylist = false
                } else if (!isAdvancingPlaylist && isInPlaylistMode() && hasNextPlaylistItem()) {
                    Log.d(TAG, "D1: Auto-advancing to next playlist item")
                    isAdvancingPlaylist = true
                    nextPlaylistItem(autoPlay = true)
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        // Note: We don't unbind here since the controller is a singleton
        // and might be used by other ViewModels
    }

    fun loadContent(
        sourceId: String,
        title: String,
        subtitle: String,
        artworkUrl: String? = null
    ) {
        launchLoad {
            loadContentInternal(sourceId, title, subtitle, artworkUrl)
        }
    }

    private suspend fun loadContentInternal(
        sourceId: String,
        title: String,
        subtitle: String,
        artworkUrl: String? = null,
        startChunkIndex: Int = 0,
        autoPlay: Boolean = false
    ): LoadResult {
        loadingTarget.value = sourceId to title
        try {
            // 아트워크가 없으면 팟캐스트 아트워크로 (플레이어·미니 플레이어·알림·홈 카드에 쓰임)
            val artworkUrl = artworkUrl ?: podcastArtwork(sourceId)
            val result = loadContentInternalImpl(sourceId, title, subtitle, artworkUrl, startChunkIndex, autoPlay)
            if (result != LoadResult.NEEDS_TRANSCRIPTION) return result
            // 아직 전사 안 된 항목: 여기서 바로 준비(다운로드·전사)하고 끝나면 재생
            if (!prepareTranscription(sourceId, title)) return LoadResult.FAILED
            return loadContentInternalImpl(sourceId, title, subtitle, artworkUrl, startChunkIndex, autoPlay = true)
                .also { if (it == LoadResult.NEEDS_TRANSCRIPTION) showPrepareError(sourceId, title, "전사 결과가 비어 있습니다. 다시 시도해 주십시오.") }
        } finally {
            if (loadingTarget.value?.first == sourceId) loadingTarget.value = null
        }
    }

    private suspend fun loadContentInternalImpl(
        sourceId: String,
        title: String,
        subtitle: String,
        artworkUrl: String?,
        startChunkIndex: Int,
        autoPlay: Boolean
    ): LoadResult {
        Log.d(TAG, "loadContent: sourceId=$sourceId, title=$title, start=$startChunkIndex, autoPlay=$autoPlay")
        // 제목·청크·오디오는 모두 준비된 뒤 한꺼번에 바꾼다
        // (중간에 실패하면 화면은 새 항목, 소리는 이전 항목인 채로 어긋났음)

        val loadedChunks = transcriptionRepository.getChunks(sourceId)
        Log.d(TAG, "Loaded ${loadedChunks.size} chunks")

        // 청크가 없으면 전사부터 (호출한 쪽에서 준비 후 다시 불러옴)
        if (loadedChunks.isEmpty()) {
            Log.d(TAG, "No chunks yet for $sourceId, preparing")
            return LoadResult.NEEDS_TRANSCRIPTION
        }

        // 오디오 파일 (사라졌으면 원본에서 다시 받아옴 — 팟캐스트는 다운로드라 오래 걸릴 수 있음)
        val audioFilePath = playbackController.getAudioFilePath(sourceId) ?: run {
            transcriptionRepository.restoreAudioFile(sourceId)
        }
        Log.d(TAG, "Audio file path: $audioFilePath")

        if (audioFilePath == null) {
            Log.e(TAG, "Cannot set content: audio file missing for $sourceId")
            _uiState.update { it.copy(error = missingAudioMessage(sourceId, title)) }
            return LoadResult.FAILED
        }

        val ok = playbackController.setContent(
            sourceId = sourceId,
            audioUri = audioFilePath,
            chunks = loadedChunks,
            settings = resolveLearningSettings(),
            title = title,
            subtitle = subtitle,
            artworkUrl = artworkUrl,
            startChunkIndex = startChunkIndex,
            autoPlay = autoPlay
        )
        if (!ok) {
            _uiState.update { it.copy(error = "재생을 시작하지 못했습니다. 다시 눌러 주십시오.") }
            return LoadResult.FAILED
        }
        // 재생 서비스가 새 항목을 맡은 뒤에 화면도 바꾼다
        _contentMetadata.value = ContentMetadata(
            sourceId = sourceId,
            title = title,
            subtitle = subtitle,
            artworkUrl = artworkUrl
        )
        _chunks.value = loadedChunks
        observeChunks(sourceId)
        return LoadResult.LOADED
    }

    /**
     * 아직 전사 안 된 항목을 준비한다. 지금 재생하려는 것이므로 가장 먼저 처리
     * (뒤에서 이미 이 항목을 전사 중이면 그 진행을 그대로 이어서 기다림)
     * @return 전사가 끝나 재생할 수 있으면 true
     */
    private suspend fun prepareTranscription(sourceId: String, title: String): Boolean {
        val isLocal = localFileDao.getFile(sourceId) != null
        if (!isLocal && podcastDao.getEpisode(sourceId) == null) {
            showPrepareError(sourceId, title, "원본 에피소드가 삭제되어 재생할 수 없습니다.")
            return false
        }
        // 준비하는 동안 이전 항목 소리가 계속 나지 않도록 멈춤
        if (playbackController.playbackState.value.isPlaying) playbackController.togglePlayPause()
        _uiState.update { it.copy(preparing = PreparingUi(sourceId, title, step = "준비 중")) }

        runCatching {
            transcriptionQueueManager.addToQueue(
                sourceId, if (isLocal) "LOCAL_FILE" else "PODCAST_EPISODE", TranscriptionQueueEntity.PRIORITY_NOW
            )
        }
        val now = transcriptionRepository.transcriptionState.value
        if (!(now is TranscriptionState.InProgress && now.sourceId == sourceId)) {
            // 다른 항목을 미리 전사하던 중이면 그걸 잠시 미루고 이 항목부터 (밀린 항목은 대기열로 돌아감)
            val language = settingsRepository.settings.first().transcriptionLanguage
            transcriptionRepository.startTranscription(sourceId, language)
        }

        var started = false
        val end = transcriptionRepository.transcriptionState.first { state ->
            when (state) {
                is TranscriptionState.InProgress -> {
                    if (state.sourceId == sourceId) {
                        started = true
                        _uiState.update { ui ->
                            if (ui.preparing?.sourceId != sourceId) ui
                            else ui.copy(preparing = ui.preparing.copy(step = stepLabel(state), fraction = overallFraction(state)))
                        }
                        false
                    } else {
                        // 끝나자마자 대기열이 다음 항목을 시작하면 '완료' 상태를 못 보고 지나칠 수 있어 청크로 확인
                        started && transcriptionRepository.getChunks(sourceId).isNotEmpty()
                    }
                }
                is TranscriptionState.Complete -> state.sourceId == sourceId
                is TranscriptionState.Error -> state.sourceId == sourceId
                // 전사가 취소됨
                TranscriptionState.Idle -> started
            }
        }
        return when (end) {
            is TranscriptionState.Complete, is TranscriptionState.InProgress -> {
                _uiState.update { if (it.preparing?.sourceId == sourceId) it.copy(preparing = null) else it }
                true
            }
            is TranscriptionState.Error -> { showPrepareError(sourceId, title, end.message); false }
            else -> { showPrepareError(sourceId, title, "전사가 취소되었습니다."); false }
        }
    }

    private fun showPrepareError(sourceId: String, title: String, message: String) {
        _uiState.update {
            it.copy(preparing = PreparingUi(sourceId, title, step = "", error = message))
        }
    }

    private fun stepLabel(state: TranscriptionState.InProgress): String = when (state.step) {
        TranscriptionStep.DOWNLOADING -> "오디오 받는 중"
        TranscriptionStep.PREPROCESSING -> "오디오 정리 중"
        TranscriptionStep.TRANSCRIBING -> "전사 중"
        TranscriptionStep.PROCESSING -> "문장 나누는 중"
    }

    private fun overallFraction(state: TranscriptionState.InProgress): Float = when (state.step) {
        TranscriptionStep.DOWNLOADING -> state.downloadProgress * 0.15f
        TranscriptionStep.PREPROCESSING -> 0.15f + state.preprocessProgress * 0.15f
        TranscriptionStep.TRANSCRIBING -> 0.30f + state.transcriptionProgress * 0.65f
        TranscriptionStep.PROCESSING -> 0.95f
    }.coerceIn(0f, 1f)

    private suspend fun podcastArtwork(sourceId: String): String? =
        podcastDao.getEpisode(sourceId)?.let { podcastDao.getSubscription(it.feedUrl)?.artworkUrl }

    /** 준비에 실패한 항목을 다시 시도 */
    fun retryPreparing() {
        val target = _uiState.value.preparing ?: return
        loadBySourceId(target.sourceId, autoPlay = true)
    }

    /** 준비 실패 안내를 닫음 */
    fun dismissPreparing() {
        _uiState.update { it.copy(preparing = null) }
    }

    /** 플레이어 상단을 눌렀을 때 갈 곳 */
    sealed class SourceDestination {
        data class PodcastEpisode(val feedUrl: String, val episodeId: String) : SourceDestination()
        data object MediaFiles : SourceDestination()
    }

    /** 지금 재생 중인 항목의 원래 화면 (팟캐스트 에피소드 또는 미디어 탭) */
    suspend fun currentSourceDestination(): SourceDestination? {
        val sourceId = playbackController.playbackState.value.sourceId.ifEmpty { currentSourceId }
        if (sourceId.isEmpty()) return null
        podcastDao.getEpisode(sourceId)?.let { return SourceDestination.PodcastEpisode(it.feedUrl, it.id) }
        if (localFileDao.getFile(sourceId) != null) return SourceDestination.MediaFiles
        return null
    }

    /** 오디오를 준비하지 못한 이유를 원본 종류에 맞게 알려줌 */
    private suspend fun missingAudioMessage(sourceId: String, title: String): String {
        val name = title.takeIf { it.isNotBlank() }?.let { "'$it'" } ?: "이 항목"
        return when {
            podcastDao.getEpisode(sourceId) != null ->
                "$name 오디오를 다시 받지 못했습니다. 인터넷 연결을 확인해 주십시오."
            localFileDao.getFile(sourceId) != null ->
                "$name 원본 파일을 열 수 없습니다. 미디어 탭에서 파일을 다시 추가해 주십시오."
            else -> "$name 원본이 삭제되어 재생할 수 없습니다."
        }
    }

    /**
     * 콘텐츠에 적용할 학습 설정
     * - 이미 재생 중이던 세션이 있으면 그 설정(플레이어에서 바꾼 반복 횟수 등)을 이어감
     * - 앱을 막 켰으면 저장된 설정(재생 모드, 반복 횟수, 공백 비율)을 사용
     *   (콜드 스타트엔 서비스 연결 전이라 init의 모드 동기화가 적용되지 않음)
     */
    private suspend fun resolveLearningSettings(): LearningSettings {
        val current = playbackState.value
        if (current.sourceId.isNotEmpty()) return current.settings
        val saved = settingsRepository.settings.first()
        val mode = runCatching { PlayMode.valueOf(saved.playMode) }.getOrDefault(current.settings.playMode)
        return LearningSettings(
            repeatCount = saved.defaultRepeatCount.coerceIn(1, 5),
            gapRatio = saved.defaultGapRatio.coerceIn(0.2f, 1.0f),
            playMode = mode
        )
    }

    fun observeChunks(sourceId: String) {
        chunkObserveJob?.cancel()
        chunkObserveJob = viewModelScope.launch {
            transcriptionRepository.observeChunks(sourceId)
                .distinctUntilChanged()
                .collect { loadedChunks ->
                    // 빈 목록은 재계산 중 순간값일 수 있으므로 무시
                    if (loadedChunks.isEmpty() || loadedChunks == _chunks.value) return@collect
                    if (playbackController.playbackState.value.sourceId != sourceId) return@collect
                    Log.d(TAG, "Chunks changed in DB (${_chunks.value.size} -> ${loadedChunks.size}), updating player")
                    _chunks.value = loadedChunks
                    playbackController.updateChunks(loadedChunks)
                }
        }
    }

    /**
     * Load content by sourceId, fetching metadata from recent learnings or searching in podcasts/local files.
     */
    fun loadBySourceId(sourceId: String, autoPlay: Boolean = false) {
        Log.d(TAG, "loadBySourceId: $sourceId")
        if (sourceId.isEmpty()) return

        // 이미 같은 sourceId가 재생 중이면 스킵
        val current = playbackController.playbackState.value
        if (current.sourceId == sourceId && current.error == null) {
            Log.d(TAG, "Same sourceId already playing, skipping")
            // 이 항목을 다시 골랐으므로 다른 항목을 불러오던 중이면 취소
            loadJob?.cancel()
            viewModelScope.launch {
                val latest = transcriptionRepository.getChunks(sourceId)
                if (latest.isNotEmpty() && latest != _chunks.value) {
                    _chunks.value = latest
                    playbackController.updateChunks(latest)
                }
                observeChunks(sourceId)
                if (autoPlay && !playbackController.playbackState.value.isPlaying) {
                    playbackController.togglePlayPause()
                }
            }
            return
        }

        launchLoad {
            // First try to find in recent learnings for quick metadata
            val recentLearning = recentLearningDao.getRecentLearning(sourceId)
            if (recentLearning != null) {
                Log.d(TAG, "Found in recent learnings: ${recentLearning.title}, chunkIndex=${recentLearning.currentChunkIndex}")
                // 저장된 위치로 복원 (콘텐츠를 세팅할 때 시작 청크로 지정 — 지연 후 seek하면 로드가 느릴 때 유실됨)
                loadContentInternal(
                    sourceId = recentLearning.sourceId,
                    title = recentLearning.title,
                    subtitle = recentLearning.subtitle,
                    artworkUrl = recentLearning.thumbnailUrl,
                    // 끝까지 들은 항목을 다시 열면 처음부터
                    startChunkIndex = if (recentLearning.completed &&
                        recentLearning.currentChunkIndex >= recentLearning.totalChunks - 1
                    ) 0 else recentLearning.currentChunkIndex,
                    autoPlay = autoPlay
                )
                return@launchLoad
            }

            // Try podcast episodes
            val episode = podcastDao.getEpisode(sourceId)
            if (episode != null) {
                Log.d(TAG, "Found episode: ${episode.title}")
                loadContentInternal(
                    sourceId = episode.id,
                    title = episode.title,
                    subtitle = episode.description ?: "",
                    artworkUrl = null,
                    autoPlay = autoPlay
                )
                return@launchLoad
            }

            // Try local files
            val localFile = localFileDao.getFile(sourceId)
            if (localFile != null) {
                Log.d(TAG, "Found local file: ${localFile.displayName}")
                loadContentInternal(
                    sourceId = localFile.contentHash,
                    title = localFile.displayName,
                    subtitle = "미디어 파일",
                    artworkUrl = null,
                    autoPlay = autoPlay
                )
                return@launchLoad
            }

            // Fallback: just load chunks without metadata
            Log.d(TAG, "No metadata found, loading with sourceId only")
            loadContentInternal(
                sourceId = sourceId,
                title = "제목 없음",
                subtitle = "",
                artworkUrl = null,
                autoPlay = autoPlay
            )
        }
    }

    /** 이 ViewModel 인스턴스 식별자 — 프로세스가 죽었다 복원되면 바뀌므로 화면이 콘텐츠를 다시 열지 판단하는 데 사용 */
    val instanceKey: String = java.util.UUID.randomUUID().toString()

    fun togglePlayPause() {
        Log.d(TAG, "togglePlayPause()")
        val sourceId = currentSourceId
        // 화면에는 콘텐츠가 있는데 재생 서비스가 그 콘텐츠를 잃었으면(서비스 재시작, 연결 끊김 등)
        // 버튼이 아무 반응 없이 끝나므로 저장된 위치에서 다시 불러와 재생한다
        if (sourceId.isNotEmpty() &&
            (!playbackController.isServiceConnected.value ||
                playbackController.playbackState.value.sourceId != sourceId)
        ) {
            Log.w(TAG, "togglePlayPause: service lost content, reloading $sourceId")
            launchLoad {
                val saved = recentLearningDao.getRecentLearning(sourceId)?.currentChunkIndex ?: 0
                val meta = _contentMetadata.value
                loadContentInternal(
                    sourceId = sourceId,
                    title = meta.title,
                    subtitle = meta.subtitle,
                    artworkUrl = meta.artworkUrl,
                    startChunkIndex = saved,
                    autoPlay = true
                )
            }
            return
        }
        playbackController.togglePlayPause()
    }

    fun nextChunk() {
        Log.d(TAG, "nextChunk()")
        navigationChannel.trySend(NavigationAction.Next)
    }

    fun previousChunk() {
        Log.d(TAG, "previousChunk()")
        navigationChannel.trySend(NavigationAction.Previous)
    }

    fun seekToChunk(index: Int) {
        Log.d(TAG, "seekToChunk($index)")
        // A1: Debounce pattern - 300ms 내 마지막 요청만 처리
        // seekBar 드래그나 청크 연타 시 최종 위치로만 이동
        seekJob?.cancel()
        seekJob = viewModelScope.launch {
            delay(300)
            playbackController.seekToChunk(index)
        }
    }

    /**
     * 청크 목록에서 탭한 청크로 즉시 이동 (debounce 없음)
     * - seekBar 드래그처럼 연속 입력이 아니므로 바로 반응해야 함
     */
    fun jumpToChunk(index: Int) {
        Log.d(TAG, "jumpToChunk($index)")
        seekJob?.cancel()
        playbackController.seekToChunk(index)
    }

    fun setRepeatCount(count: Int) {
        Log.d(TAG, "setRepeatCount($count)")
        val newSettings = playbackState.value.settings.copy(repeatCount = count.coerceIn(1, 5))
        playbackController.updateSettings(newSettings)
    }

    fun setGapRatio(ratio: Float) {
        Log.d(TAG, "setGapRatio($ratio)")
        val newSettings = playbackState.value.settings.copy(gapRatio = ratio.coerceIn(0.2f, 1.0f))
        playbackController.updateSettings(newSettings)
    }

    fun togglePlayMode() {
        Log.d(TAG, "togglePlayMode()")
        val currentSettings = playbackState.value.settings
        val nextMode = when (currentSettings.playMode) {
            PlayMode.NORMAL -> PlayMode.LR
            PlayMode.LR -> PlayMode.LRLR
            PlayMode.LRLR -> PlayMode.NORMAL
        }
        val newSettings = currentSettings.copy(playMode = nextMode)
        playbackController.updateSettings(newSettings)

        // PlayMode를 DataStore에 저장
        viewModelScope.launch {
            settingsRepository.setPlayMode(nextMode.name)
        }
    }

    fun updateSettings(settings: LearningSettings) {
        Log.d(TAG, "updateSettings()")
        playbackController.updateSettings(settings)
    }

    fun hasRecording(chunkIndex: Int): Boolean {
        return recordings.containsKey(chunkIndex)
    }

    fun saveRecording(chunkIndex: Int, filePath: String) {
        recordings[chunkIndex] = filePath
    }

    fun playRecording(chunkIndex: Int) {
        val filePath = recordings[chunkIndex] ?: return
        // Actual playback implementation would go here
        Log.d(TAG, "playRecording: $filePath")
    }

    fun deleteRecording(chunkIndex: Int) {
        recordings.remove(chunkIndex)
    }

    fun stop() {
        chunkObserveJob?.cancel()
        playbackController.stop()
        _contentMetadata.value = ContentMetadata()
        _chunks.value = emptyList()
        recordings.clear()
        _uiState.update { it.copy(preparing = null) }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    fun clearInfo() {
        _uiState.update { it.copy(info = null) }
    }

    /**
     * D2: 네비게이션 이벤트 소비 (UI에서 처리 후 호출)
     */
    fun consumeNavigationEvent() {
        _navigationEvent.value = PlayerNavigationEvent.None
    }

    /**
     * 플레이리스트에서 재생: 이어서 듣기를 그 플레이리스트로 통째로 바꾸고 해당 항목을 연다
     * (이어서 듣기는 항목을 복사해 둘 뿐이라 이후 편집해도 플레이리스트는 그대로)
     */
    fun openFromPlaylist(playlistId: Long, sourceId: String, autoPlay: Boolean = false) {
        viewModelScope.launch {
            listeningQueue.replaceWithPlaylist(playlistId)
            loadBySourceId(sourceId, autoPlay)
        }
    }

    /**
     * 플레이리스트 밖에서 재생
     * - 이미 이어서 듣기에 있는 항목이면 그 자리로 이동만 (목록 순서 그대로)
     * - 없으면 지금 듣는 자리에 넣고 원래 목록은 그 뒤에 유지
     */
    fun openSingle(sourceId: String, autoPlay: Boolean = false) {
        if (sourceId.isEmpty()) return
        // 미니 플레이어를 키운 경우: 이미 재생 중인 항목이면 할 일 없음 (청크 변경은 관찰 중)
        val current = playbackController.playbackState.value
        if (!autoPlay && current.sourceId == sourceId && current.error == null &&
            _contentMetadata.value.sourceId == sourceId
        ) return
        viewModelScope.launch {
            if (!listeningQueue.contains(sourceId)) {
                listeningQueue.playNow(
                    ListeningQueueRepository.Item(sourceId, sourceTypeOf(sourceId)),
                    currentItemSourceId()
                )
            }
            loadBySourceId(sourceId, autoPlay)
        }
    }

    /** 다음에 재생: 지금 듣는 것 바로 뒤에 */
    fun playNext(sourceId: String) {
        viewModelScope.launch {
            listeningQueue.playNext(
                ListeningQueueRepository.Item(sourceId, sourceTypeOf(sourceId)),
                currentItemSourceId()
            )
            _uiState.update { it.copy(info = "다음에 재생합니다") }
        }
    }

    private fun currentItemSourceId(): String? =
        (loadingTarget.value?.first ?: currentSourceId).ifEmpty { null }

    private suspend fun sourceTypeOf(sourceId: String): String =
        if (localFileDao.getFile(sourceId) != null) "LOCAL_FILE" else "PODCAST_EPISODE"

    /**
     * 플레이리스트를 처음(또는 지정한 항목)부터 재생 — 이어서 듣기를 그 플레이리스트로 바꿈
     */
    fun startWithPlaylist(playlistId: Long, startIndex: Int = 0, autoPlay: Boolean = false) {
        viewModelScope.launch {
            val items = listeningQueue.replaceWithPlaylist(playlistId)
            if (items.isEmpty()) return@launch
            val safeIndex = startIndex.coerceIn(0, items.size - 1)
            loadBySourceId(items[safeIndex].sourceId, autoPlay)
        }
    }

    /**
     * Navigate to the next item in the playlist.
     */
    fun nextPlaylistItem(autoPlay: Boolean = false) {
        val items = _playlistItems.value
        // 현재 항목이 목록에 없으면(-1) 맨 앞 항목이 다음
        val currentIndex = _currentPlaylistItemIndex.value
        if (currentIndex < items.size - 1) {
            val nextIndex = currentIndex + 1
            launchLoad {
                // 불러오기에 성공했을 때만 현재 항목을 옮김 (실패하면 화면·재생은 이전 항목 그대로)
                // 현재 항목 표시는 이어서 듣기 관찰에서 실제 불러온 항목 기준으로 맞춰짐
                if (!loadPlaylistItem(items[nextIndex], autoPlay)) {
                    isAdvancingPlaylist = false
                }
            }
        }
    }

    /**
     * Navigate to the previous item in the playlist.
     */
    fun previousPlaylistItem() {
        val items = _playlistItems.value
        val currentIndex = _currentPlaylistItemIndex.value
        if (currentIndex > 0) {
            val prevIndex = currentIndex - 1
            launchLoad {
                loadPlaylistItem(items[prevIndex])
            }
        }
    }

    /**
     * Load content for a playlist item based on its source type.
     *
     * BUG-C4 Fix: 녹음 중이면 먼저 취소 후 새 아이템 로드
     */
    private suspend fun loadPlaylistItem(item: PlaylistItemEntity, autoPlay: Boolean = false): Boolean {
        // 원본이 없으면 재생 중인 항목은 건드리지 않고 알림만
        // 저장된 종류를 믿지 않고 둘 다 찾아봄 (예전 버전이 미디어 파일을 팟캐스트로 기록한 경우가 있음)
        val target: Triple<String, String, String>? =
            podcastDao.getEpisode(item.sourceId)?.let { Triple(it.id, it.title, it.description ?: "") }
                ?: localFileDao.getFile(item.sourceId)?.let { Triple(it.contentHash, it.displayName, "미디어 파일") }
        if (target == null) {
            _uiState.update { it.copy(error = "이 항목은 원본이 삭제되어 재생할 수 없습니다.") }
            return false
        }

        // BUG-C4 Fix: 진행 중인 녹음/Gap 작업 취소 (고아 파일 방지)
        playbackController.cancelPendingOperations()
        // Clear previous recordings when switching items
        recordings.clear()

        val result = loadContentInternal(
            sourceId = target.first,
            title = target.second,
            subtitle = target.third,
            artworkUrl = null,
            autoPlay = autoPlay
        )
        // 전사가 안 된 항목은 전사 화면으로 넘어가므로 그 항목을 현재 항목으로 본다
        return result != LoadResult.FAILED
    }

    /**
     * Check if there is a next item in the playlist.
     */
    fun hasNextPlaylistItem(): Boolean {
        return _currentPlaylistItemIndex.value < _playlistItems.value.size - 1
    }

    /**
     * Check if there is a previous item in the playlist.
     */
    fun hasPreviousPlaylistItem(): Boolean {
        return _currentPlaylistItemIndex.value > 0
    }

    /**
     * Check if currently playing from a playlist.
     */
    fun isInPlaylistMode(): Boolean {
        return _playlistId.value != null
    }

    /**
     * Check if the app has RECORD_AUDIO permission.
     */
    fun hasRecordPermission(): Boolean {
        return playbackController.hasRecordPermission()
    }

    /**
     * Get the next play mode in the cycle.
     */
    fun getNextPlayMode(): PlayMode {
        val current = playbackState.value.settings.playMode
        return when (current) {
            PlayMode.NORMAL -> PlayMode.LR
            PlayMode.LR -> PlayMode.LRLR
            PlayMode.LRLR -> PlayMode.NORMAL
        }
    }

    /**
     * Called when RECORD_AUDIO permission is granted.
     * Proceeds with switching to LRLR mode.
     */
    fun onRecordPermissionGranted() {
        togglePlayMode()
    }
}
