package com.listener.data.repository

import com.listener.data.local.db.dao.ListeningQueueDao
import com.listener.data.local.db.dao.LocalFileDao
import com.listener.data.local.db.dao.PlaylistDao
import com.listener.data.local.db.entity.ListeningQueueEntity
import com.listener.data.local.db.entity.TranscriptionQueueEntity
import com.listener.service.TranscriptionQueueManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 이어서 듣기(지금 듣는 재생 목록) 관리
 *
 * - 플레이리스트 재생 → 이어서 듣기를 그 플레이리스트로 통째로 바꿈
 * - "다음에 재생" → 지금 듣는 것 바로 뒤에, "이어서 듣기에 추가" → 맨 뒤에
 * - 바로 "재생" → 지금 듣는 자리에 넣고 원래 목록은 그 뒤에 유지
 * - 여기를 어떻게 편집해도 플레이리스트는 바뀌지 않음 (항목을 복사해 둘 뿐)
 * - 이어서 듣기에 들어온 항목은 플레이리스트 항목보다 먼저 미리 전사
 */
@Singleton
class ListeningQueueRepository @Inject constructor(
    private val queueDao: ListeningQueueDao,
    private val playlistDao: PlaylistDao,
    private val localFileDao: LocalFileDao,
    private val transcriptionQueueManager: TranscriptionQueueManager
) {
    data class Item(val sourceId: String, val sourceType: String)

    private val mutex = Mutex()

    fun observe(): Flow<List<ListeningQueueEntity>> = queueDao.observeAll()

    suspend fun getAll(): List<ListeningQueueEntity> = queueDao.getAll()

    /** 바로 재생: 지금 듣는 항목 자리에 넣는다 (지금 듣던 것과 나머지는 그 뒤로) */
    suspend fun playNow(item: Item, currentSourceId: String?) = edit { list ->
        list.removeAll { it.sourceId == item.sourceId }
        val at = list.indexOfFirst { it.sourceId == currentSourceId }.takeIf { it >= 0 } ?: 0
        list.add(at, entityOf(item))
    }.also { prepare(listOf(item), TranscriptionQueueEntity.PRIORITY_QUEUE) }

    /** 다음에 재생: 지금 듣는 항목 바로 뒤에 */
    suspend fun playNext(item: Item, currentSourceId: String?) = edit { list ->
        list.removeAll { it.sourceId == item.sourceId }
        val current = list.indexOfFirst { it.sourceId == currentSourceId }
        list.add(if (current >= 0) current + 1 else 0, entityOf(item))
    }.also { prepare(listOf(item), TranscriptionQueueEntity.PRIORITY_QUEUE) }

    /** 이어서 듣기에 추가: 맨 뒤에 (이미 있으면 그 자리 유지) */
    suspend fun addToEnd(item: Item) = edit { list ->
        if (list.none { it.sourceId == item.sourceId }) list.add(entityOf(item))
    }.also { prepare(listOf(item), TranscriptionQueueEntity.PRIORITY_QUEUE) }

    /** 플레이리스트 재생: 이어서 듣기를 그 플레이리스트 항목으로 통째로 바꾼다 */
    suspend fun replaceWithPlaylist(playlistId: Long): List<Item> {
        val items = playlistDao.getPlaylistItemsList(playlistId)
            .map { Item(it.sourceId, normalizeType(it.sourceId, it.sourceType)) }
            .distinctBy { it.sourceId }
        edit { list ->
            list.clear()
            items.forEach { list.add(entityOf(it)) }
        }
        prepare(items, TranscriptionQueueEntity.PRIORITY_QUEUE)
        return items
    }

    suspend fun remove(sourceId: String) = mutex.withLock { queueDao.delete(sourceId) }

    /** 비우기: 전부 지움 (플레이리스트·전사 결과에는 영향 없음) */
    suspend fun clear() = mutex.withLock { queueDao.deleteAll() }

    suspend fun contains(sourceId: String): Boolean = queueDao.getAll().any { it.sourceId == sourceId }

    private suspend fun edit(block: (MutableList<ListeningQueueEntity>) -> Unit) = mutex.withLock {
        val list = queueDao.getAll().toMutableList()
        block(list)
        queueDao.replaceAll(list)
    }

    private fun entityOf(item: Item) =
        ListeningQueueEntity(sourceId = item.sourceId, sourceType = item.sourceType, orderIndex = 0)

    /** 예전 버전이 미디어 파일을 팟캐스트로 기록한 경우가 있어 실제 종류로 바로잡음 */
    private suspend fun normalizeType(sourceId: String, type: String): String =
        if (localFileDao.getFile(sourceId) != null) "LOCAL_FILE" else type

    /** 이어서 듣기에 들어온 항목은 플레이리스트보다 먼저 미리 전사 (이미 전사된 건 대기열이 건너뜀) */
    private suspend fun prepare(items: List<Item>, priority: Int) {
        items.forEach { item ->
            runCatching { transcriptionQueueManager.addToQueue(item.sourceId, item.sourceType, priority) }
        }
    }
}
