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
import javax.inject.Inject

data class PlayerUiState(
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
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private sealed class NavigationAction {
        data object Next : NavigationAction()
        data object Previous : NavigationAction()
        data class SeekTo(val index: Int) : NavigationAction()
    }

    companion object {
        private const val TAG = "PlayerViewModel"
    }

    // Use playback state from controller
    val playbackState: StateFlow<PlaybackState> = playbackController.playbackState

    // Expose app settings for UI (e.g., chunk font size)
    val appSettings = settingsRepository.settings

    // UI state for errors
    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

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
        viewModelScope.launch {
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
    ) {
        Log.d(TAG, "loadContent: sourceId=$sourceId, title=$title, start=$startChunkIndex, autoPlay=$autoPlay")
        // BUG-H1 Fix: StateFlow로 메타데이터 업데이트
        _contentMetadata.value = ContentMetadata(
            sourceId = sourceId,
            title = title,
            subtitle = subtitle,
            artworkUrl = artworkUrl
        )

        val loadedChunks = transcriptionRepository.getChunks(sourceId)
        _chunks.value = loadedChunks
        Log.d(TAG, "Loaded ${loadedChunks.size} chunks")

        // D2: 청크가 없으면 TranscriptionScreen으로 이동
        if (loadedChunks.isEmpty()) {
            Log.d(TAG, "D2: No chunks found, navigating to TranscriptionScreen")
            _navigationEvent.value = PlayerNavigationEvent.NavigateToTranscription(sourceId)
            return
        }

        // Get the audio file path (사라졌으면 원본에서 다시 받아옴)
        val audioFilePath = playbackController.getAudioFilePath(sourceId)
            ?: transcriptionRepository.restoreAudioFile(sourceId)
        Log.d(TAG, "Audio file path: $audioFilePath")

        if (audioFilePath == null) {
            Log.e(TAG, "Cannot set content: audioFilePath=$audioFilePath")
            _uiState.update {
                it.copy(error = "오디오 파일이 없습니다. 기기에 있던 파일이면 미디어 탭에서 다시 추가해 주십시오.")
            }
            return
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
            return
        }
        observeChunks(sourceId)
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

        viewModelScope.launch {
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
                    startChunkIndex = recentLearning.currentChunkIndex,
                    autoPlay = autoPlay
                )
                return@launch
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
                return@launch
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
                return@launch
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
            viewModelScope.launch {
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
        _playlistId.value = null
        _playlistItems.value = emptyList()
        _currentPlaylistItemIndex.value = 0
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    /**
     * D2: 네비게이션 이벤트 소비 (UI에서 처리 후 호출)
     */
    fun consumeNavigationEvent() {
        _navigationEvent.value = PlayerNavigationEvent.None
    }

    /**
     * 플레이리스트에서 항목을 열 때: 플레이리스트 모드로 전환하고 해당 항목을 로드
     * (저장된 청크 위치 복원, 이미 재생 중이면 다시 로드하지 않음 — loadBySourceId와 동일)
     */
    fun openFromPlaylist(playlistId: Long, sourceId: String) {
        viewModelScope.launch {
            val items = playlistDao.getPlaylistItemsList(playlistId)
            val index = items.indexOfFirst { it.sourceId == sourceId }
            if (index >= 0) {
                _playlistId.value = playlistId
                _playlistItems.value = items
                _currentPlaylistItemIndex.value = index
            } else {
                clearPlaylistMode()
            }
            loadBySourceId(sourceId)
        }
    }

    /**
     * 플레이리스트 밖에서 콘텐츠를 열 때: 현재 플레이리스트에 없는 항목이면 플레이리스트 모드 해제
     * (해제하지 않으면 이 콘텐츠가 끝났을 때 엉뚱한 플레이리스트 항목으로 넘어감)
     */
    fun openSingle(sourceId: String, autoPlay: Boolean = false) {
        val items = _playlistItems.value
        val index = items.indexOfFirst { it.sourceId == sourceId }
        if (index >= 0) {
            _currentPlaylistItemIndex.value = index
        } else {
            clearPlaylistMode()
        }
        loadBySourceId(sourceId, autoPlay)
    }

    private fun clearPlaylistMode() {
        _playlistId.value = null
        _playlistItems.value = emptyList()
        _currentPlaylistItemIndex.value = 0
    }

    /**
     * Start playback with a playlist context.
     * @param playlistId The playlist ID
     * @param startIndex The index of the item to start with (default 0)
     */
    fun startWithPlaylist(playlistId: Long, startIndex: Int = 0) {
        _playlistId.value = playlistId
        viewModelScope.launch {
            val items = playlistDao.getPlaylistItemsList(playlistId)
            _playlistItems.value = items
            val safeIndex = startIndex.coerceIn(0, maxOf(0, items.size - 1))
            _currentPlaylistItemIndex.value = safeIndex
            if (items.isNotEmpty()) {
                loadPlaylistItem(items[safeIndex])
            }
        }
    }

    /**
     * Navigate to the next item in the playlist.
     */
    fun nextPlaylistItem(autoPlay: Boolean = false) {
        val items = _playlistItems.value
        val currentIndex = _currentPlaylistItemIndex.value
        if (currentIndex < items.size - 1) {
            val nextIndex = currentIndex + 1
            _currentPlaylistItemIndex.value = nextIndex
            viewModelScope.launch {
                loadPlaylistItem(items[nextIndex], autoPlay)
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
            _currentPlaylistItemIndex.value = prevIndex
            viewModelScope.launch {
                loadPlaylistItem(items[prevIndex])
            }
        }
    }

    /**
     * Load content for a playlist item based on its source type.
     *
     * BUG-C4 Fix: 녹음 중이면 먼저 취소 후 새 아이템 로드
     */
    private suspend fun loadPlaylistItem(item: PlaylistItemEntity, autoPlay: Boolean = false) {
        // BUG-C4 Fix: 진행 중인 녹음/Gap 작업 취소 (고아 파일 방지)
        playbackController.cancelPendingOperations()

        // Clear previous recordings when switching items
        recordings.clear()

        when (item.sourceType) {
            "PODCAST_EPISODE" -> {
                val episode = podcastDao.getEpisode(item.sourceId)
                if (episode != null) {
                    loadContentInternal(
                        sourceId = episode.id,
                        title = episode.title,
                        subtitle = episode.description ?: "",
                        artworkUrl = null,
                        autoPlay = autoPlay
                    )
                }
            }
            "LOCAL_FILE" -> {
                val file = localFileDao.getFile(item.sourceId)
                if (file != null) {
                    loadContentInternal(
                        sourceId = file.contentHash,
                        title = file.displayName,
                        subtitle = "미디어 파일",
                        artworkUrl = null,
                        autoPlay = autoPlay
                    )
                }
            }
        }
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
