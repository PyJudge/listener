package com.listener.testutil

import com.listener.data.local.db.dao.ListeningQueueDao
import com.listener.data.local.db.dao.LocalFileDao
import com.listener.data.local.db.dao.PlaylistDao
import com.listener.data.local.db.entity.ListeningQueueEntity
import com.listener.data.repository.ListeningQueueRepository
import com.listener.service.TranscriptionQueueManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.mockito.kotlin.mock

/** 메모리에만 두는 이어서 듣기 DAO (테스트용) */
class FakeListeningQueueDao : ListeningQueueDao {
    val items = MutableStateFlow<List<ListeningQueueEntity>>(emptyList())
    private var nextId = 1L

    override fun observeAll(): Flow<List<ListeningQueueEntity>> = items
    override suspend fun getAll(): List<ListeningQueueEntity> = items.value
    override suspend fun getAllSourceIds(): List<String> = items.value.map { it.sourceId }
    override suspend fun deleteAll() { items.value = emptyList() }
    override suspend fun delete(sourceId: String) { items.value = items.value.filter { it.sourceId != sourceId } }
    override suspend fun insertAll(items: List<ListeningQueueEntity>) {
        val incoming = items.map { if (it.id == 0L) it.copy(id = nextId++) else it }
        this.items.value = (this.items.value.filter { old -> incoming.none { it.sourceId == old.sourceId } } + incoming)
            .sortedBy { it.orderIndex }
    }
    override suspend fun replaceAll(items: List<ListeningQueueEntity>) {
        this.items.value = items.mapIndexed { i, it -> it.copy(id = nextId++, orderIndex = i) }
    }
}

fun testListeningQueue(
    playlistDao: PlaylistDao = mock(),
    localFileDao: LocalFileDao = mock(),
    dao: ListeningQueueDao = FakeListeningQueueDao(),
    transcriptionQueueManager: TranscriptionQueueManager = mock()
) = ListeningQueueRepository(dao, playlistDao, localFileDao, transcriptionQueueManager)
