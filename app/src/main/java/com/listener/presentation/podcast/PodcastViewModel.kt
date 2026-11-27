package com.listener.presentation.podcast

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.listener.data.local.db.dao.PodcastDao
import com.listener.data.local.db.entity.SubscribedPodcastEntity
import com.listener.data.remote.api.ITunesApi
import com.listener.data.remote.dto.ITunesPodcast
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PodcastUiState(
    val subscriptions: List<SubscribedPodcastEntity> = emptyList(),
    val searchResults: List<ITunesPodcast> = emptyList(),
    val isLoading: Boolean = true,
    val isSearching: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class PodcastViewModel @Inject constructor(
    private val podcastDao: PodcastDao,
    private val iTunesApi: ITunesApi
) : ViewModel() {

    private val _uiState = MutableStateFlow(PodcastUiState())
    val uiState: StateFlow<PodcastUiState> = _uiState.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    init {
        loadSubscriptions()
        observeSearchQuery()
    }

    private fun loadSubscriptions() {
        viewModelScope.launch {
            podcastDao.getAllSubscriptions().collect { subscriptions ->
                _uiState.update { it.copy(subscriptions = subscriptions, isLoading = false) }
            }
        }
    }

    @OptIn(FlowPreview::class)
    private fun observeSearchQuery() {
        viewModelScope.launch {
            _searchQuery
                .debounce(300)
                .map { it.trim() }
                // 짧은 검색어도 흘려보내야 "ab" → "a" → "ab" 재입력 시 다시 검색된다
                .distinctUntilChanged()
                .collectLatest { query ->
                    if (query.length >= 2) {
                        searchPodcasts(query)
                    } else {
                        _uiState.update { it.copy(searchResults = emptyList(), isSearching = false, error = null) }
                    }
                }
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
        // 2자 미만은 검색하지 않으므로 이전 결과/오류도 지운다
        if (query.trim().length < 2) {
            _uiState.update { it.copy(searchResults = emptyList(), isSearching = false, error = null) }
        }
    }

    private suspend fun searchPodcasts(query: String) {
        _uiState.update { it.copy(isSearching = true, error = null) }
        try {
            val response = iTunesApi.searchPodcasts(term = query)
            // 응답 사이에 검색어가 바뀌었으면 오래된 결과는 버린다
            if (_searchQuery.value.trim() != query) return
            _uiState.update {
                it.copy(
                    searchResults = response.results,
                    isSearching = false
                )
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (_searchQuery.value.trim() != query) return
            _uiState.update {
                it.copy(
                    error = e.message,
                    isSearching = false
                )
            }
        }
    }

    fun subscribe(podcast: ITunesPodcast) {
        viewModelScope.launch {
            val feedUrl = podcast.feedUrl ?: return@launch
            val maxOrder = podcastDao.getMaxOrderIndex() ?: -1
            val entity = SubscribedPodcastEntity(
                feedUrl = feedUrl,
                collectionId = podcast.collectionId,
                title = podcast.collectionName,
                description = podcast.description,
                artworkUrl = podcast.artworkUrl600 ?: podcast.artworkUrl100,
                lastCheckedAt = System.currentTimeMillis(),
                addedAt = System.currentTimeMillis(),
                orderIndex = maxOrder + 1
            )
            podcastDao.insertSubscription(entity)
        }
    }

    fun unsubscribe(feedUrl: String) {
        viewModelScope.launch {
            // 플레이리스트/폴더의 참조 항목까지 함께 정리
            podcastDao.unsubscribeWithCleanup(feedUrl)
        }
    }

    fun reorderPodcasts(fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            val currentList = _uiState.value.subscriptions.toMutableList()
            if (fromIndex < 0 || fromIndex >= currentList.size ||
                toIndex < 0 || toIndex >= currentList.size) {
                return@launch
            }

            val movedItem = currentList.removeAt(fromIndex)
            currentList.add(toIndex, movedItem)

            // Update order indices in database
            currentList.forEachIndexed { index, podcast ->
                podcastDao.updateOrderIndex(podcast.feedUrl, index)
            }
        }
    }

    fun isSubscribed(feedUrl: String?): Boolean {
        return feedUrl != null && _uiState.value.subscriptions.any { it.feedUrl == feedUrl }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }
}
