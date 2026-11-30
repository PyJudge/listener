package com.listener.data.repository

import com.listener.data.local.db.dao.PlaylistDao
import com.listener.data.local.db.entity.PlaylistItemEntity
import com.listener.testutil.FakeListeningQueueDao
import com.listener.testutil.testListeningQueue
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class ListeningQueueRepositoryTest {

    private val dao = FakeListeningQueueDao()
    private val playlistDao: PlaylistDao = mock()
    private val repo = testListeningQueue(playlistDao = playlistDao, dao = dao)

    private fun ids() = dao.items.value.map { it.sourceId }
    private fun item(id: String) = ListeningQueueRepository.Item(id, "PODCAST_EPISODE")

    @Test
    fun `재생은 지금 듣는 자리에 넣고 나머지는 뒤로`() = runTest {
        repo.addToEnd(item("a")); repo.addToEnd(item("b")); repo.addToEnd(item("c"))
        repo.playNow(item("x"), currentSourceId = "b")
        assertEquals(listOf("a", "x", "b", "c"), ids())
    }

    @Test
    fun `다음에 재생은 지금 듣는 것 바로 뒤에, 이미 있으면 옮김`() = runTest {
        repo.addToEnd(item("a")); repo.addToEnd(item("b")); repo.addToEnd(item("c"))
        repo.playNext(item("c"), currentSourceId = "a")
        assertEquals(listOf("a", "c", "b"), ids())
    }

    @Test
    fun `이어서 듣기에 추가는 맨 뒤, 중복 없이`() = runTest {
        repo.addToEnd(item("a")); repo.addToEnd(item("b")); repo.addToEnd(item("a"))
        assertEquals(listOf("a", "b"), ids())
    }

    @Test
    fun `플레이리스트 재생은 통째로 바꾸고 플레이리스트는 건드리지 않음`() = runTest {
        repo.addToEnd(item("old"))
        whenever(playlistDao.getPlaylistItemsList(1L)).thenReturn(
            listOf("p1", "p2").mapIndexed { i, id -> PlaylistItemEntity(i + 1L, 1L, id, "PODCAST_EPISODE", i, 0L) }
        )
        repo.replaceWithPlaylist(1L)
        assertEquals(listOf("p1", "p2"), ids())

        // 이어서 듣기를 편집해도 플레이리스트 DAO에는 쓰지 않음
        repo.remove("p1")
        repo.playNext(item("x"), "p2")
        assertEquals(listOf("p2", "x"), ids())
        org.mockito.kotlin.verify(playlistDao, org.mockito.kotlin.never()).deletePlaylistItem(org.mockito.kotlin.any())
        org.mockito.kotlin.verify(playlistDao, org.mockito.kotlin.never()).insertPlaylistItem(org.mockito.kotlin.any())
    }
}
