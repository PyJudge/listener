package com.listener.data.local.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.listener.data.local.db.entity.PodcastEpisodeEntity
import com.listener.data.local.db.entity.SubscribedPodcastEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PodcastDao {
    @Query("SELECT * FROM subscribed_podcasts ORDER BY orderIndex ASC, addedAt DESC")
    fun getAllSubscriptions(): Flow<List<SubscribedPodcastEntity>>

    @Query("UPDATE subscribed_podcasts SET orderIndex = :orderIndex WHERE feedUrl = :feedUrl")
    suspend fun updateOrderIndex(feedUrl: String, orderIndex: Int)

    @Query("SELECT MAX(orderIndex) FROM subscribed_podcasts")
    suspend fun getMaxOrderIndex(): Int?

    @Query("SELECT * FROM subscribed_podcasts WHERE feedUrl = :feedUrl")
    suspend fun getSubscription(feedUrl: String): SubscribedPodcastEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSubscription(podcast: SubscribedPodcastEntity)

    @Delete
    suspend fun deleteSubscription(podcast: SubscribedPodcastEntity)

    @Query("DELETE FROM subscribed_podcasts WHERE feedUrl = :feedUrl")
    suspend fun deleteSubscriptionByFeedUrl(feedUrl: String)

    @Query("SELECT * FROM podcast_episodes WHERE feedUrl = :feedUrl ORDER BY pubDate DESC")
    fun getEpisodes(feedUrl: String): Flow<List<PodcastEpisodeEntity>>

    @Query("SELECT * FROM podcast_episodes WHERE id = :id")
    suspend fun getEpisode(id: String): PodcastEpisodeEntity?

    @Query("""
        SELECT * FROM podcast_episodes
        WHERE isNew = 1
          AND pubDate >= :threeDaysAgo
        ORDER BY pubDate DESC
        LIMIT :limit
    """)
    fun getNewEpisodes(threeDaysAgo: Long, limit: Int = 10): Flow<List<PodcastEpisodeEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEpisodes(episodes: List<PodcastEpisodeEntity>)

    @Query("UPDATE podcast_episodes SET isNew = 0 WHERE id = :id")
    suspend fun markAsRead(id: String)

    @Query("UPDATE subscribed_podcasts SET description = :description WHERE feedUrl = :feedUrl")
    suspend fun updateDescription(feedUrl: String, description: String?)

    @Query("DELETE FROM podcast_episodes")
    suspend fun deleteAllEpisodes()

    // 구독 취소 시 FK CASCADE로 에피소드가 지워지므로, FK가 없는 참조 행을 먼저 정리한다
    @Query("DELETE FROM playlist_items WHERE sourceId IN (SELECT id FROM podcast_episodes WHERE feedUrl = :feedUrl)")
    suspend fun deletePlaylistItemsForFeed(feedUrl: String)

    @Query("DELETE FROM folder_items WHERE sourceId IN (SELECT id FROM podcast_episodes WHERE feedUrl = :feedUrl)")
    suspend fun deleteFolderItemsForFeed(feedUrl: String)

    @Query("DELETE FROM recent_learnings WHERE sourceId IN (SELECT id FROM podcast_episodes WHERE feedUrl = :feedUrl)")
    suspend fun deleteRecentLearningsForFeed(feedUrl: String)

    /**
     * 미리보기에서 구독: 구독 행과 미리 읽어 둔 에피소드를 한 번에 저장.
     * 이미 구독 중이면 구독 행은 건드리지 않는다 (REPLACE 시 CASCADE로 에피소드가 지워지므로).
     */
    @Transaction
    suspend fun insertSubscriptionWithEpisodes(
        podcast: SubscribedPodcastEntity,
        episodes: List<PodcastEpisodeEntity>
    ) {
        if (getSubscription(podcast.feedUrl) == null) {
            insertSubscription(podcast)
        }
        if (episodes.isNotEmpty()) {
            insertEpisodes(episodes)
        }
    }

    /**
     * 구독 취소 + 의존 행 정리를 한 트랜잭션으로 수행.
     * playlist_items/folder_items/recent_learnings는 에피소드와 FK가 없어서
     * 그대로 두면 "알 수 없는 에피소드" 유령 항목이 남는다.
     */
    @Transaction
    suspend fun unsubscribeWithCleanup(feedUrl: String) {
        deletePlaylistItemsForFeed(feedUrl)
        deleteFolderItemsForFeed(feedUrl)
        deleteRecentLearningsForFeed(feedUrl)
        deleteSubscriptionByFeedUrl(feedUrl)
    }
}
