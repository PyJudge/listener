package com.listener.presentation.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.listener.data.local.db.dao.PlaylistDao
import com.listener.data.local.db.dao.PodcastDao
import com.listener.data.local.db.dao.RecentLearningDao
import com.listener.service.TranscriptionQueueManager
import com.listener.data.local.db.entity.PlaylistEntity
import com.listener.data.local.db.entity.PlaylistItemEntity
import com.listener.data.local.db.entity.PodcastEpisodeEntity
import com.listener.data.local.db.entity.RecentLearningEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HomeUiState(
    /** 이어서 듣기 목록 (순서대로). 아직 안 들은 항목은 진행 0으로 채워 둠 */
    val recentLearnings: List<RecentLearningEntity> = emptyList(),
    /** 큰 카드로 보여줄 항목 (가장 최근에 들은 것) */
    val heroSourceId: String? = null,
    val newEpisodes: List<PodcastEpisodeEntity> = emptyList(),
    val playlists: List<PlaylistEntity> = emptyList(),
    val playlistItemCounts: Map<Long, Int> = emptyMap(),
    val podcastNames: Map<String, String> = emptyMap(), // feedUrl -> podcastName
    val podcastArtwork: Map<String, String> = emptyMap(), // feedUrl -> artworkUrl
    val isLoading: Boolean = false,
    val hasSubscriptions: Boolean = false,
    val showCreatePlaylistDialog: Boolean = false
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val recentLearningDao: RecentLearningDao,
    private val podcastDao: PodcastDao,
    private val playlistDao: PlaylistDao,
    private val transcriptionQueueManager: TranscriptionQueueManager,
    private val listeningQueue: com.listener.data.repository.ListeningQueueRepository,
    private val localFileDao: com.listener.data.local.db.dao.LocalFileDao
) : ViewModel() {

    /** 이어서 듣기 비우기 (플레이리스트·전사 결과는 그대로) */
    fun clearContinue() {
        viewModelScope.launch { listeningQueue.clear() }
    }

    /** 이어서 듣기 항목마다 제목·진행을 붙임 (들은 기록이 없으면 에피소드/파일 정보로) */
    private val continueItems = combine(
        listeningQueue.observe(),
        recentLearningDao.observeAll(),
        podcastDao.getAllSubscriptions()
    ) { queue, learnings, subscriptions ->
        val bySource = learnings.associateBy { it.sourceId }
        val artwork = subscriptions.associate { it.feedUrl to it.artworkUrl }
        queue.mapNotNull { q ->
            val episode = podcastDao.getEpisode(q.sourceId)
            bySource[q.sourceId]?.let { saved ->
                // 예전에 아트워크 없이 저장된 에피소드는 팟캐스트 아트워크로, 예전 영어 문구는 우리말로
                return@mapNotNull saved.copy(
                    thumbnailUrl = saved.thumbnailUrl ?: episode?.let { artwork[it.feedUrl] },
                    subtitle = if (saved.subtitle == "Local file") "미디어 파일" else saved.subtitle
                )
            }
            if (episode != null) {
                return@mapNotNull RecentLearningEntity(
                    sourceId = q.sourceId,
                    sourceType = "PODCAST_EPISODE",
                    title = episode.title,
                    subtitle = subscriptions.firstOrNull { it.feedUrl == episode.feedUrl }?.title ?: "",
                    currentChunkIndex = 0,
                    totalChunks = 0,
                    thumbnailUrl = artwork[episode.feedUrl],
                    lastAccessedAt = 0L
                )
            }
            val file = localFileDao.getFile(q.sourceId) ?: return@mapNotNull null
            RecentLearningEntity(
                sourceId = q.sourceId,
                sourceType = "LOCAL_FILE",
                title = file.displayName,
                subtitle = "미디어 파일",
                currentChunkIndex = 0,
                totalChunks = 0,
                thumbnailUrl = null,
                lastAccessedAt = 0L
            )
        }
    }

    fun markEpisodeAsPlayed(episodeId: String) {
        viewModelScope.launch {
            podcastDao.markAsRead(episodeId)
        }
    }

    private val _uiState = MutableStateFlow(HomeUiState(isLoading = true))
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        loadData()
    }

    private fun loadData() {
        val threeDaysAgo = System.currentTimeMillis() - (3 * 24 * 60 * 60 * 1000L)

        viewModelScope.launch {
            // Combine all data sources into a single state update
            combine(
                continueItems,
                podcastDao.getNewEpisodes(threeDaysAgo, 10),
                podcastDao.getAllSubscriptions(),
                playlistDao.getAllPlaylists(),
                // 항목 추가/삭제 시 개수가 바로 갱신되도록 playlist_items도 관찰
                playlistDao.getAllPlaylistItems()
            ) { learnings, episodes, subscriptions, playlists, allItems ->
                // Build podcast name map
                val nameMap = subscriptions.associate { it.feedUrl to it.title }
                val artworkMap = subscriptions.mapNotNull { sub -> sub.artworkUrl?.let { sub.feedUrl to it } }.toMap()

                // Calculate playlist item counts
                val countsById = allItems.groupingBy { it.playlistId }.eachCount()
                val itemCounts = playlists.associate { playlist ->
                    playlist.id to (countsById[playlist.id] ?: 0)
                }

                HomeUiState(
                    recentLearnings = learnings,
                    heroSourceId = learnings.filter { it.lastAccessedAt > 0 }
                        .maxByOrNull { it.lastAccessedAt }?.sourceId ?: learnings.firstOrNull()?.sourceId,
                    newEpisodes = episodes,
                    playlists = playlists,
                    playlistItemCounts = itemCounts,
                    podcastNames = nameMap,
                    podcastArtwork = artworkMap,
                    isLoading = false,
                    hasSubscriptions = subscriptions.isNotEmpty(),
                    showCreatePlaylistDialog = _uiState.value.showCreatePlaylistDialog
                )
            }.collect { newState ->
                _uiState.value = newState
            }
        }
    }

    fun addToPlaylist(playlistId: Long, sourceId: String, sourceType: String) {
        viewModelScope.launch {
            val maxOrder = playlistDao.getMaxOrderIndex(playlistId) ?: -1
            val item = PlaylistItemEntity(
                playlistId = playlistId,
                sourceId = sourceId,
                sourceType = sourceType,
                orderIndex = maxOrder + 1,
                addedAt = System.currentTimeMillis()
            )
            playlistDao.insertPlaylistItem(item)
            // 플레이리스트에 넣은 항목은 뒤에서 미리 전사
            transcriptionQueueManager.addToQueue(sourceId, sourceType)
        }
    }

    fun showCreatePlaylistDialog() {
        _uiState.update { it.copy(showCreatePlaylistDialog = true) }
    }

    fun dismissCreatePlaylistDialog() {
        _uiState.update { it.copy(showCreatePlaylistDialog = false) }
    }

    fun createPlaylistAndAddItem(name: String, sourceId: String, sourceType: String) {
        viewModelScope.launch {
            val playlist = PlaylistEntity(
                name = name,
                createdAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis()
            )
            val playlistId = playlistDao.insertPlaylist(playlist)
            val item = PlaylistItemEntity(
                playlistId = playlistId,
                sourceId = sourceId,
                sourceType = sourceType,
                orderIndex = 0,
                addedAt = System.currentTimeMillis()
            )
            playlistDao.insertPlaylistItem(item)
            transcriptionQueueManager.addToQueue(sourceId, sourceType)
            dismissCreatePlaylistDialog()
        }
    }

    fun addToTranscriptionQueue(sourceId: String, sourceType: String) {
        viewModelScope.launch {
            transcriptionQueueManager.addToQueue(sourceId, sourceType)
        }
    }
}
