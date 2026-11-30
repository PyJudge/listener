package com.listener.presentation.playlist

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.listener.data.local.db.dao.LocalFileDao
import com.listener.data.local.db.dao.PlaylistDao
import com.listener.data.local.db.dao.PodcastDao
import com.listener.data.local.db.dao.RecentLearningDao
import com.listener.data.local.db.dao.TranscriptionDao
import com.listener.data.local.db.entity.PlaylistEntity
import com.listener.data.local.db.entity.PlaylistItemEntity
import com.listener.service.RecordingManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface PlaylistDetailUiState {
    data object Loading : PlaylistDetailUiState
    data class Success(
        val playlist: PlaylistEntity,
        val items: List<PlaylistDetailItem>,
        val totalDurationMs: Long,
        val progress: Float,
        val completedCount: Int,
        val showAddContentDialog: Boolean = false,
        val availableContent: List<AvailableContentItem> = emptyList()
    ) : PlaylistDetailUiState
    data class Error(val message: String) : PlaylistDetailUiState
}

data class AvailableContentItem(
    val sourceId: String,
    val sourceType: String,
    val title: String,
    val subtitle: String,
    val durationMs: Long?,
    val isAlreadyAdded: Boolean
)

data class PlaylistDetailItem(
    val playlistItem: PlaylistItemEntity,
    val title: String,
    val subtitle: String,
    val durationMs: Long?,
    val progress: Float,
    val isCompleted: Boolean,
    val isCurrent: Boolean,
    val thumbnailUrl: String? = null
)

@HiltViewModel
class PlaylistDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val playlistDao: PlaylistDao,
    private val podcastDao: PodcastDao,
    private val localFileDao: LocalFileDao,
    private val recentLearningDao: RecentLearningDao,
    private val transcriptionDao: TranscriptionDao,
    private val recordingManager: RecordingManager
) : ViewModel() {

    val playlistId: Long = checkNotNull(savedStateHandle["playlistId"])

    private val _uiState = MutableStateFlow<PlaylistDetailUiState>(PlaylistDetailUiState.Loading)
    val uiState: StateFlow<PlaylistDetailUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    init {
        loadPlaylistDetail()
    }

    // H1: Retry function for error recovery
    fun retry() {
        _uiState.value = PlaylistDetailUiState.Loading
        loadPlaylistDetail()
    }

    private fun loadPlaylistDetail() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            // 플레이리스트 행도 Flow로 관찰해야 이름 변경이 다음 방출 때 되돌아가지 않는다
            combine(
                playlistDao.observePlaylist(playlistId),
                playlistDao.getPlaylistItems(playlistId),
                recentLearningDao.getRecentLearnings(100)
            ) { playlist, playlistItems, recentLearnings ->
                Triple(playlist, playlistItems, recentLearnings)
            }.collectLatest { (playlist, playlistItems, recentLearnings) ->
                if (playlist == null) {
                    // 삭제 직후(화면이 닫히는 중)에는 오류 화면을 깜빡이지 않는다
                    if (_uiState.value !is PlaylistDetailUiState.Success) {
                        _uiState.value = PlaylistDetailUiState.Error("플레이리스트를 찾을 수 없습니다")
                    }
                    return@collectLatest
                }
                val recentLearningsMap = recentLearnings.associateBy { it.sourceId }

                var totalDurationMs = 0L
                var completedCount = 0
                var foundCurrent = false

                val detailItems = mutableListOf<PlaylistDetailItem>()
                for (item in playlistItems) {
                    val learning = recentLearningsMap[item.sourceId]
                    val itemProgress = if (learning?.completed == true) 1f else if (learning != null && learning.totalChunks > 0) {
                        learning.currentChunkIndex.toFloat() / learning.totalChunks
                    } else {
                        0f
                    }
                    // 끝까지 들으면 재생 서비스가 표시해 둔 값 (청크 위치로는 마지막 청크도 1 미만이라 판단 불가)
                    val isCompleted = learning?.completed == true
                    if (isCompleted) completedCount++

                    // Determine if this is the current item (first incomplete)
                    val isCurrent = !isCompleted && !foundCurrent
                    if (isCurrent) foundCurrent = true

                    val (title, subtitle, durationMs) = getItemDetails(item, learning)
                    val thumbnailUrl = learning?.thumbnailUrl ?: getArtworkUrl(item)
                    totalDurationMs += durationMs ?: 0L

                    detailItems.add(
                        PlaylistDetailItem(
                            playlistItem = item,
                            title = title,
                            subtitle = subtitle,
                            durationMs = durationMs,
                            progress = itemProgress,
                            isCompleted = isCompleted,
                            isCurrent = isCurrent,
                            thumbnailUrl = thumbnailUrl
                        )
                    )
                }

                val overallProgress = if (detailItems.isNotEmpty()) {
                    completedCount.toFloat() / detailItems.size
                } else {
                    0f
                }

                // 콘텐츠 추가 대화상자 상태는 데이터 갱신으로 닫히지 않게 유지
                val previous = _uiState.value as? PlaylistDetailUiState.Success
                _uiState.value = PlaylistDetailUiState.Success(
                    playlist = playlist,
                    items = detailItems,
                    totalDurationMs = totalDurationMs,
                    progress = overallProgress,
                    completedCount = completedCount,
                    showAddContentDialog = previous?.showAddContentDialog ?: false,
                    availableContent = previous?.availableContent ?: emptyList()
                )
            }
        }
    }

    private suspend fun getArtworkUrl(item: PlaylistItemEntity): String? {
        if (item.sourceType != "PODCAST_EPISODE") return null
        val episode = podcastDao.getEpisode(item.sourceId) ?: return null
        return podcastDao.getSubscription(episode.feedUrl)?.artworkUrl
    }

    private suspend fun getItemDetails(
        item: PlaylistItemEntity,
        learning: com.listener.data.local.db.entity.RecentLearningEntity?
    ): Triple<String, String, Long?> {
        // If we have recent learning info, use it
        if (learning != null) {
            return Triple(learning.title, learning.subtitle, null)
        }

        // Otherwise, fetch from source
        return when (item.sourceType) {
            "PODCAST_EPISODE" -> {
                val episode = podcastDao.getEpisode(item.sourceId)
                if (episode != null) {
                    val podcast = podcastDao.getSubscription(episode.feedUrl)
                    Triple(
                        episode.title,
                        podcast?.title ?: "알 수 없는 팟캐스트",
                        episode.durationMs
                    )
                } else {
                    Triple("알 수 없는 에피소드", "알 수 없음", null)
                }
            }
            "LOCAL_FILE" -> {
                val file = localFileDao.getFile(item.sourceId)
                if (file != null) {
                    Triple(file.displayName, "로컬 파일", file.durationMs)
                } else {
                    Triple("알 수 없는 파일", "로컬 파일", null)
                }
            }
            else -> Triple("알 수 없음", "알 수 없음", null)
        }
    }

    fun removeItem(item: PlaylistDetailItem) {
        viewModelScope.launch {
            val sourceId = item.playlistItem.sourceId
            playlistDao.deletePlaylistItem(item.playlistItem)
            // Reorder remaining items
            reorderAfterRemoval(item.playlistItem.orderIndex)
            // H3: Clean up recordings for removed item
            recordingManager.deleteAllRecordings(sourceId)
        }
    }

    private suspend fun reorderAfterRemoval(removedIndex: Int) {
        val items = playlistDao.getPlaylistItemsList(playlistId)
        items.filter { it.orderIndex > removedIndex }.forEach { item ->
            // C5: Prevent negative orderIndex
            val newIndex = (item.orderIndex - 1).coerceAtLeast(0)
            playlistDao.updateItemOrder(item.id, newIndex)
        }
    }

    /** 다 들은 항목 빼기 (플레이리스트에서만 빠지고 전사 결과·들은 기록은 남음) */
    fun removeCompletedItems(onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val state = _uiState.value as? PlaylistDetailUiState.Success ?: return@launch
            val done = state.items.filter { it.isCompleted }
            done.forEach { playlistDao.deletePlaylistItem(it.playlistItem) }
            playlistDao.getPlaylistItemsList(playlistId).forEachIndexed { index, item ->
                if (item.orderIndex != index) playlistDao.updateItemOrder(item.id, index)
            }
            onDone(done.size)
        }
    }

    fun reorderItems(fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            val items = playlistDao.getPlaylistItemsList(playlistId).toMutableList()
            if (fromIndex < 0 || fromIndex >= items.size ||
                toIndex < 0 || toIndex >= items.size) {
                return@launch
            }

            // Move item in list
            val movedItem = items.removeAt(fromIndex)
            items.add(toIndex, movedItem)

            // Update all order indices
            items.forEachIndexed { index, item ->
                if (item.orderIndex != index) {
                    playlistDao.updateItemOrder(item.id, index)
                }
            }
        }
    }

    fun getFirstIncompleteItemIndex(): Int {
        val currentState = _uiState.value
        if (currentState is PlaylistDetailUiState.Success) {
            return currentState.items.indexOfFirst { !it.isCompleted }.takeIf { it >= 0 } ?: 0
        }
        return 0
    }

    fun updatePlaylistName(newName: String) {
        viewModelScope.launch {
            val playlist = playlistDao.getPlaylist(playlistId) ?: return@launch
            playlistDao.updatePlaylist(
                playlist.copy(
                    name = newName,
                    updatedAt = System.currentTimeMillis()
                )
            )
            // observePlaylist Flow가 새 이름을 방출하므로 별도 갱신 불필요
        }
    }

    fun deletePlaylist(onDeleted: () -> Unit) {
        viewModelScope.launch {
            val playlist = playlistDao.getPlaylist(playlistId) ?: return@launch
            playlistDao.deletePlaylist(playlist)
            onDeleted()
        }
    }

    fun showAddContentDialog() {
        viewModelScope.launch {
            val currentState = _uiState.value
            if (currentState !is PlaylistDetailUiState.Success) return@launch

            val existingSourceIds = currentState.items.map { it.playlistItem.sourceId }.toSet()
            val availableContent = loadAvailableContent(existingSourceIds)

            _uiState.update { state ->
                if (state is PlaylistDetailUiState.Success) {
                    state.copy(
                        showAddContentDialog = true,
                        availableContent = availableContent
                    )
                } else state
            }
        }
    }

    fun dismissAddContentDialog() {
        _uiState.update { state ->
            if (state is PlaylistDetailUiState.Success) {
                state.copy(showAddContentDialog = false)
            } else state
        }
    }

    private suspend fun loadAvailableContent(existingSourceIds: Set<String>): List<AvailableContentItem> {
        val availableItems = mutableListOf<AvailableContentItem>()

        // Get all transcribed content
        val transcriptions = transcriptionDao.getAllTranscriptionsList()

        for (transcription in transcriptions) {
            val sourceId = transcription.sourceId
            val isAlreadyAdded = existingSourceIds.contains(sourceId)

            // Try to get episode info
            val episode = podcastDao.getEpisode(sourceId)
            if (episode != null) {
                val podcast = podcastDao.getSubscription(episode.feedUrl)
                availableItems.add(
                    AvailableContentItem(
                        sourceId = sourceId,
                        sourceType = "PODCAST_EPISODE",
                        title = episode.title,
                        subtitle = podcast?.title ?: "알 수 없는 팟캐스트",
                        durationMs = episode.durationMs,
                        isAlreadyAdded = isAlreadyAdded
                    )
                )
                continue
            }

            // Try to get local file info
            val localFile = localFileDao.getFile(sourceId)
            if (localFile != null) {
                availableItems.add(
                    AvailableContentItem(
                        sourceId = sourceId,
                        sourceType = "LOCAL_FILE",
                        title = localFile.displayName,
                        subtitle = "로컬 파일",
                        durationMs = localFile.durationMs,
                        isAlreadyAdded = isAlreadyAdded
                    )
                )
            }
        }

        return availableItems
    }

    fun addContentToPlaylist(item: AvailableContentItem) {
        viewModelScope.launch {
            val currentState = _uiState.value
            if (currentState !is PlaylistDetailUiState.Success) return@launch

            val maxOrder = playlistDao.getMaxOrderIndex(playlistId) ?: -1
            val newItem = PlaylistItemEntity(
                playlistId = playlistId,
                sourceId = item.sourceId,
                sourceType = item.sourceType,
                orderIndex = maxOrder + 1,
                addedAt = System.currentTimeMillis()
            )
            playlistDao.insertPlaylistItem(newItem)

            // Update available content to mark as added
            _uiState.update { state ->
                if (state is PlaylistDetailUiState.Success) {
                    state.copy(
                        availableContent = state.availableContent.map {
                            if (it.sourceId == item.sourceId) it.copy(isAlreadyAdded = true)
                            else it
                        }
                    )
                } else state
            }
        }
    }
}
