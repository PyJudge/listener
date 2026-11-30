package com.listener.presentation.playlist

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.listener.data.local.db.dao.FolderDao
import com.listener.data.local.db.dao.LocalFileDao
import com.listener.data.local.db.dao.PodcastDao
import com.listener.data.local.db.dao.RecentLearningDao
import com.listener.data.local.db.entity.FolderEntity
import com.listener.data.local.db.entity.FolderItemEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface FolderDetailUiState {
    data object Loading : FolderDetailUiState
    data class Success(
        val folder: FolderEntity,
        val items: List<FolderDetailItem>,
        val totalDurationMs: Long,
        val progress: Float,
        val completedCount: Int
    ) : FolderDetailUiState
    data class Error(val message: String) : FolderDetailUiState
}

data class FolderDetailItem(
    val folderItem: FolderItemEntity,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val durationMs: Long?,
    val progress: Float,
    val isCompleted: Boolean,
    val isCurrent: Boolean
)

@HiltViewModel
class FolderDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val folderDao: FolderDao,
    private val podcastDao: PodcastDao,
    private val localFileDao: LocalFileDao,
    private val recentLearningDao: RecentLearningDao
) : ViewModel() {

    val folderId: Long = checkNotNull(savedStateHandle["folderId"])

    private val _uiState = MutableStateFlow<FolderDetailUiState>(FolderDetailUiState.Loading)
    val uiState: StateFlow<FolderDetailUiState> = _uiState.asStateFlow()

    init {
        loadFolderDetail()
    }

    private fun loadFolderDetail() {
        viewModelScope.launch {
            // 폴더 행도 Flow로 관찰해야 이름 변경이 다음 방출 때 되돌아가지 않는다
            combine(
                folderDao.observeFolder(folderId),
                folderDao.getFolderItems(folderId),
                recentLearningDao.getRecentLearnings(100)
            ) { folder, folderItems, recentLearnings ->
                Triple(folder, folderItems, recentLearnings)
            }.collectLatest { (folder, folderItems, recentLearnings) ->
                if (folder == null) {
                    // 삭제 직후(화면이 닫히는 중)에는 오류 화면을 깜빡이지 않는다
                    if (_uiState.value !is FolderDetailUiState.Success) {
                        _uiState.value = FolderDetailUiState.Error("폴더를 찾을 수 없습니다")
                    }
                    return@collectLatest
                }
                val recentLearningsMap = recentLearnings.associateBy { it.sourceId }

                var totalDurationMs = 0L
                var completedCount = 0
                var foundCurrent = false

                val detailItems = mutableListOf<FolderDetailItem>()
                for (item in folderItems) {
                    val learning = recentLearningsMap[item.sourceId]
                    val itemProgress = if (learning?.completed == true) 1f else if (learning != null && learning.totalChunks > 0) {
                        learning.currentChunkIndex.toFloat() / learning.totalChunks
                    } else {
                        0f
                    }
                    // 끝까지 들으면 재생 서비스가 표시해 둔 값 (청크 위치로는 마지막 청크도 1 미만이라 판단 불가)
                    val isCompleted = learning?.completed == true
                    if (isCompleted) completedCount++

                    val isCurrent = !isCompleted && !foundCurrent
                    if (isCurrent) foundCurrent = true

                    val (title, subtitle, thumbnailUrl, durationMs) = getItemDetails(item, learning)
                    totalDurationMs += durationMs ?: 0L

                    detailItems.add(
                        FolderDetailItem(
                            folderItem = item,
                            title = title,
                            subtitle = subtitle,
                            thumbnailUrl = thumbnailUrl,
                            durationMs = durationMs,
                            progress = itemProgress,
                            isCompleted = isCompleted,
                            isCurrent = isCurrent
                        )
                    )
                }

                val overallProgress = if (detailItems.isNotEmpty()) {
                    completedCount.toFloat() / detailItems.size
                } else {
                    0f
                }

                _uiState.value = FolderDetailUiState.Success(
                    folder = folder,
                    items = detailItems,
                    totalDurationMs = totalDurationMs,
                    progress = overallProgress,
                    completedCount = completedCount
                )
            }
        }
    }

    private data class ItemDetails(
        val title: String,
        val subtitle: String,
        val thumbnailUrl: String?,
        val durationMs: Long?
    )

    private suspend fun getItemDetails(
        item: FolderItemEntity,
        learning: com.listener.data.local.db.entity.RecentLearningEntity?
    ): ItemDetails {
        if (learning != null) {
            return ItemDetails(learning.title, learning.subtitle, learning.thumbnailUrl, null)
        }

        return when (item.sourceType) {
            "PODCAST_EPISODE" -> {
                val episode = podcastDao.getEpisode(item.sourceId)
                if (episode != null) {
                    val podcast = podcastDao.getSubscription(episode.feedUrl)
                    ItemDetails(
                        episode.title,
                        podcast?.title ?: "알 수 없는 팟캐스트",
                        podcast?.artworkUrl,
                        episode.durationMs
                    )
                } else {
                    ItemDetails("알 수 없는 에피소드", "알 수 없음", null, null)
                }
            }
            "LOCAL_FILE" -> {
                val file = localFileDao.getFile(item.sourceId)
                if (file != null) {
                    ItemDetails(file.displayName, "로컬 파일", null, file.durationMs)
                } else {
                    ItemDetails("알 수 없는 파일", "로컬 파일", null, null)
                }
            }
            else -> ItemDetails("알 수 없음", "알 수 없음", null, null)
        }
    }

    fun removeItem(item: FolderDetailItem) {
        viewModelScope.launch {
            folderDao.deleteFolderItem(item.folderItem)
            reorderAfterRemoval(item.folderItem.orderIndex)
        }
    }

    private suspend fun reorderAfterRemoval(removedIndex: Int) {
        val items = folderDao.getFolderItemsList(folderId)
        items.filter { it.orderIndex > removedIndex }.forEach { item ->
            folderDao.updateFolderItemOrder(item.id, item.orderIndex - 1)
        }
    }

    fun reorderItems(fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            val items = folderDao.getFolderItemsList(folderId).toMutableList()
            if (fromIndex < 0 || fromIndex >= items.size ||
                toIndex < 0 || toIndex >= items.size) {
                return@launch
            }

            val movedItem = items.removeAt(fromIndex)
            items.add(toIndex, movedItem)

            items.forEachIndexed { index, item ->
                if (item.orderIndex != index) {
                    folderDao.updateFolderItemOrder(item.id, index)
                }
            }
        }
    }

    fun getFirstIncompleteItemIndex(): Int {
        val currentState = _uiState.value
        if (currentState is FolderDetailUiState.Success) {
            return currentState.items.indexOfFirst { !it.isCompleted }.takeIf { it >= 0 } ?: 0
        }
        return 0
    }

    fun updateFolderName(newName: String) {
        viewModelScope.launch {
            val folder = folderDao.getFolder(folderId) ?: return@launch
            folderDao.updateFolder(
                folder.copy(
                    name = newName,
                    updatedAt = System.currentTimeMillis()
                )
            )
            // observeFolder Flow가 새 이름을 방출하므로 별도 갱신 불필요
        }
    }

    fun deleteFolder(onDeleted: () -> Unit) {
        viewModelScope.launch {
            val folder = folderDao.getFolder(folderId) ?: return@launch
            folderDao.deleteFolder(folder)
            onDeleted()
        }
    }
}
