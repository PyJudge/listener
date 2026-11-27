package com.listener.presentation.podcast

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.listener.data.local.db.entity.PodcastEpisodeEntity
import com.listener.data.local.db.entity.SubscribedPodcastEntity
import com.listener.domain.repository.PodcastRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.URLDecoder
import javax.inject.Inject

sealed interface PodcastDetailUiState {
    data object Loading : PodcastDetailUiState
    data class Success(
        val podcast: SubscribedPodcastEntity,
        val episodes: List<PodcastEpisodeEntity>,
        val isRefreshing: Boolean = false,
        /** false면 RSS에서 바로 읽은 미리보기 (DB에 없음) */
        val isSubscribed: Boolean = true,
        val isSubscribing: Boolean = false
    ) : PodcastDetailUiState
    data class Error(val message: String) : PodcastDetailUiState
}

@HiltViewModel
class PodcastDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val podcastRepository: PodcastRepository
) : ViewModel() {

    private val encodedFeedUrl: String = checkNotNull(savedStateHandle["feedUrl"])
    val feedUrl: String = URLDecoder.decode(encodedFeedUrl, "UTF-8")

    private val _uiState = MutableStateFlow<PodcastDetailUiState>(PodcastDetailUiState.Loading)
    val uiState: StateFlow<PodcastDetailUiState> = _uiState.asStateFlow()

    private var episodesJob: Job? = null
    private var refreshJob: Job? = null

    init {
        loadPodcastDetail()
    }

    /** 구독 여부를 확인해 구독 중이면 DB를 관찰하고, 아니면 RSS 미리보기를 만든다. */
    private fun loadPodcastDetail() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val podcast = podcastRepository.getSubscription(feedUrl)
            if (podcast != null) {
                observeEpisodes(podcast)
                refreshSubscribed()
            } else {
                loadPreview()
            }
        }
    }

    private fun observeEpisodes(podcast: SubscribedPodcastEntity) {
        if (episodesJob?.isActive == true) return
        episodesJob = viewModelScope.launch {
            // Load local episodes first (offline-first)
            podcastRepository.getEpisodes(feedUrl).collect { episodes ->
                _uiState.update { currentState ->
                    when (currentState) {
                        is PodcastDetailUiState.Success -> {
                            // 미리보기에서 막 구독한 직후 DB가 아직 비어 있으면 미리보기 목록을 유지
                            if (episodes.isEmpty() && currentState.episodes.isNotEmpty()) currentState
                            else currentState.copy(episodes = episodes, isSubscribed = true)
                        }
                        else -> PodcastDetailUiState.Success(
                            podcast = podcast,
                            episodes = episodes,
                            isRefreshing = true
                        )
                    }
                }
            }
        }
    }

    /** 구독하지 않은 팟캐스트: RSS에서 제목·아트워크·에피소드를 읽어 보여준다 (저장하지 않음). */
    private suspend fun loadPreview() {
        podcastRepository.fetchFeedPreview(feedUrl)
            .onSuccess { feed ->
                val current = (_uiState.value as? PodcastDetailUiState.Success)?.podcast
                val preview = SubscribedPodcastEntity(
                    feedUrl = feedUrl,
                    collectionId = current?.collectionId,
                    title = feed.channelTitle?.takeIf { it.isNotBlank() } ?: current?.title ?: "팟캐스트",
                    description = feed.channelDescription ?: current?.description,
                    artworkUrl = feed.channelArtworkUrl ?: current?.artworkUrl,
                    lastCheckedAt = System.currentTimeMillis(),
                    addedAt = 0L
                )
                _uiState.value = PodcastDetailUiState.Success(
                    podcast = preview,
                    episodes = feed.episodes.sortedByDescending { it.pubDate },
                    isRefreshing = false,
                    isSubscribed = false
                )
            }
            .onFailure { error ->
                _uiState.update { currentState ->
                    when (currentState) {
                        is PodcastDetailUiState.Success -> currentState.copy(isRefreshing = false)
                        else -> PodcastDetailUiState.Error(
                            error.message ?: "에피소드를 불러오지 못했습니다"
                        )
                    }
                }
            }
    }

    private suspend fun refreshSubscribed() {
        podcastRepository.refreshEpisodes(feedUrl)
            .onSuccess {
                // Reload podcast to get updated description from RSS
                val updatedPodcast = podcastRepository.getSubscription(feedUrl)
                _uiState.update { currentState ->
                    when (currentState) {
                        is PodcastDetailUiState.Success -> currentState.copy(
                            podcast = updatedPodcast ?: currentState.podcast,
                            isRefreshing = false
                        )
                        else -> if (updatedPodcast != null) {
                            PodcastDetailUiState.Success(
                                podcast = updatedPodcast,
                                episodes = it,
                                isRefreshing = false
                            )
                        } else {
                            PodcastDetailUiState.Error("팟캐스트를 찾을 수 없습니다")
                        }
                    }
                }
            }
            .onFailure { error ->
                _uiState.update { currentState ->
                    when (currentState) {
                        is PodcastDetailUiState.Success -> currentState.copy(isRefreshing = false)
                        else -> PodcastDetailUiState.Error(
                            error.message ?: "에피소드를 불러오지 못했습니다"
                        )
                    }
                }
            }
    }

    /** 새로고침/다시 시도. Error 상태에서도 처음부터 다시 불러온다. */
    fun refresh() {
        when (val state = _uiState.value) {
            is PodcastDetailUiState.Success -> {
                if (state.isRefreshing) return
                _uiState.value = state.copy(isRefreshing = true)
                refreshJob?.cancel()
                refreshJob = viewModelScope.launch {
                    if (state.isSubscribed) refreshSubscribed() else loadPreview()
                }
            }
            is PodcastDetailUiState.Error -> {
                _uiState.value = PodcastDetailUiState.Loading
                loadPodcastDetail()
            }
            is PodcastDetailUiState.Loading -> Unit
        }
    }

    /** 미리보기 상태에서 구독. 이미 읽어 둔 에피소드를 함께 저장해 바로 학습할 수 있게 한다. */
    fun subscribe(onSubscribed: () -> Unit = {}) {
        val state = _uiState.value as? PodcastDetailUiState.Success ?: return
        if (state.isSubscribed) {
            onSubscribed()
            return
        }
        if (state.isSubscribing) return
        _uiState.value = state.copy(isSubscribing = true)
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val entity = state.podcast.copy(lastCheckedAt = now, addedAt = now)
            runCatching { podcastRepository.subscribeWithEpisodes(entity, state.episodes) }
                .onSuccess {
                    _uiState.update { current ->
                        if (current is PodcastDetailUiState.Success) {
                            current.copy(podcast = entity, isSubscribed = true, isSubscribing = false)
                        } else current
                    }
                    observeEpisodes(entity)
                    onSubscribed()
                }
                .onFailure {
                    _uiState.update { current ->
                        if (current is PodcastDetailUiState.Success) current.copy(isSubscribing = false) else current
                    }
                }
        }
    }

    fun markAsRead(episodeId: String) {
        viewModelScope.launch {
            podcastRepository.markEpisodeAsRead(episodeId)
        }
    }

    fun unsubscribe(onComplete: () -> Unit) {
        viewModelScope.launch {
            episodesJob?.cancel()
            podcastRepository.unsubscribe(feedUrl)
            onComplete()
        }
    }
}
