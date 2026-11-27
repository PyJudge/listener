package com.listener.domain.repository

import com.listener.data.local.db.entity.PodcastEpisodeEntity
import com.listener.data.local.db.entity.SubscribedPodcastEntity
import com.listener.data.remote.RssFeedResult
import kotlinx.coroutines.flow.Flow

interface PodcastRepository {
    fun getSubscriptions(): Flow<List<SubscribedPodcastEntity>>
    suspend fun getSubscription(feedUrl: String): SubscribedPodcastEntity?
    suspend fun subscribe(podcast: SubscribedPodcastEntity)

    /** 미리보기 화면에서 구독: 구독 행과 이미 읽어 둔 에피소드를 함께 저장 */
    suspend fun subscribeWithEpisodes(podcast: SubscribedPodcastEntity, episodes: List<PodcastEpisodeEntity>)
    suspend fun unsubscribe(feedUrl: String)

    /** 구독하지 않은 피드의 미리보기 (DB에 저장하지 않음) */
    suspend fun fetchFeedPreview(feedUrl: String): Result<RssFeedResult>

    fun getEpisodes(feedUrl: String): Flow<List<PodcastEpisodeEntity>>
    suspend fun getEpisode(id: String): PodcastEpisodeEntity?
    suspend fun refreshEpisodes(feedUrl: String): Result<List<PodcastEpisodeEntity>>
    suspend fun markEpisodeAsRead(id: String)
}
