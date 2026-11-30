package com.listener.service

import com.listener.data.local.db.dao.LocalFileDao
import com.listener.data.local.db.dao.PodcastDao
import com.listener.data.local.db.dao.TranscriptionQueueDao
import com.listener.data.local.db.entity.TranscriptionQueueEntity
import com.listener.data.local.db.entity.TranscriptionQueueStatus
import com.listener.data.repository.AppSettings
import com.listener.data.repository.SettingsRepository
import com.listener.domain.model.Chunk
import com.listener.domain.model.ChunkSettings
import com.listener.domain.model.WhisperResult
import com.listener.domain.repository.TranscriptionRepository
import com.listener.domain.repository.TranscriptionState
import com.listener.domain.repository.TranscriptionStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class TranscriptionQueueManagerTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var dao: FakeQueueDao
    private lateinit var repo: FakeTranscriptionRepository
    private lateinit var settingsRepository: SettingsRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        dao = FakeQueueDao()
        repo = FakeTranscriptionRepository()
        settingsRepository = mock()
        whenever(settingsRepository.settings).thenReturn(flowOf(AppSettings()))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun manager() = TranscriptionQueueManager(
        transcriptionQueueDao = dao,
        transcriptionRepository = repo,
        podcastDao = mock<PodcastDao>(),
        localFileDao = mock<LocalFileDao>(),
        settingsRepository = settingsRepository
    )

    private fun entity(sourceId: String, status: TranscriptionQueueStatus, order: Int) =
        TranscriptionQueueEntity(
            sourceId = sourceId, sourceType = "LOCAL_FILE", title = sourceId,
            subtitle = "", status = status.name, orderIndex = order
        )

    @Test
    fun `stale in-progress rows are reset on init and processing resumes`() = runTest(dispatcher) {
        dao.seed(entity("a", TranscriptionQueueStatus.TRANSCRIBING, 0))
        dao.seed(entity("b", TranscriptionQueueStatus.PENDING, 1))

        manager()
        advanceUntilIdle()

        assertEquals(listOf("a"), repo.started)
        assertEquals(TranscriptionQueueStatus.DOWNLOADING.name, dao.bySource("a")!!.status)
        assertEquals(TranscriptionQueueStatus.PENDING.name, dao.bySource("b")!!.status)
    }

    @Test
    fun `two quick adds start only one item`() = runTest(dispatcher) {
        val m = manager()
        advanceUntilIdle()

        launch { m.addToQueue("a", "LOCAL_FILE") }
        launch { m.addToQueue("b", "LOCAL_FILE") }
        advanceUntilIdle()

        assertEquals(listOf("a"), repo.started)
        assertEquals(TranscriptionQueueStatus.PENDING.name, dao.bySource("b")!!.status)
    }

    @Test
    fun `complete moves to next item and missing row does not crash`() = runTest(dispatcher) {
        val m = manager()
        advanceUntilIdle()
        m.addToQueue("a", "LOCAL_FILE")
        m.addToQueue("b", "LOCAL_FILE")
        advanceUntilIdle()

        repo.state.value = TranscriptionState.Complete("a", 3)
        advanceUntilIdle()
        assertEquals(TranscriptionQueueStatus.COMPLETED.name, dao.bySource("a")!!.status)
        assertEquals(listOf("a", "b"), repo.started)

        // 큐에 없는 소스의 완료: 예외 없이 무시
        repo.state.value = TranscriptionState.Complete("ghost", 1)
        advanceUntilIdle()
    }

    @Test
    fun `removing the current item cancels and starts next`() = runTest(dispatcher) {
        val m = manager()
        advanceUntilIdle()
        val idA = m.addToQueue("a", "LOCAL_FILE")
        m.addToQueue("b", "LOCAL_FILE")
        advanceUntilIdle()

        m.removeFromQueue(idA)
        advanceUntilIdle()

        assertEquals(1, repo.cancelCount)
        assertEquals(listOf("a", "b"), repo.started)
        assertEquals(null, dao.bySource("a"))
        assertEquals(TranscriptionQueueStatus.DOWNLOADING.name, dao.bySource("b")!!.status)
    }

    @Test
    fun `error marks failed and continues`() = runTest(dispatcher) {
        val m = manager()
        advanceUntilIdle()
        m.addToQueue("a", "LOCAL_FILE")
        m.addToQueue("b", "LOCAL_FILE")
        advanceUntilIdle()

        repo.state.value = TranscriptionState.Error("a", "요청 한도를 초과했습니다.")
        advanceUntilIdle()

        val a = dao.bySource("a")!!
        assertEquals(TranscriptionQueueStatus.FAILED.name, a.status)
        assertEquals("요청 한도를 초과했습니다.", a.errorMessage)
        assertEquals(listOf("a", "b"), repo.started)
    }

    // --- fakes ---

    private class FakeTranscriptionRepository : TranscriptionRepository {
        val state = MutableStateFlow<TranscriptionState>(TranscriptionState.Idle)
        override val transcriptionState: StateFlow<TranscriptionState> = state
        val started = mutableListOf<String>()
        var cancelCount = 0

        override fun startTranscription(sourceId: String, language: String) {
            started += sourceId
            state.value = TranscriptionState.InProgress(sourceId, TranscriptionStep.DOWNLOADING)
        }

        override fun cancelTranscription() {
            cancelCount++
            state.value = TranscriptionState.Idle
        }

        override suspend fun hasTranscription(sourceId: String, language: String) = false
        override suspend fun getTranscription(sourceId: String): WhisperResult? = null
        override suspend fun restoreAudioFile(sourceId: String): String? = null
        override suspend fun saveTranscription(sourceId: String, language: String, result: WhisperResult) {}
        override suspend fun getChunks(sourceId: String): List<Chunk> = emptyList()
        override fun observeChunks(sourceId: String): Flow<List<Chunk>> = emptyFlow()
        override suspend fun saveChunks(sourceId: String, chunks: List<Chunk>) {}
        override suspend fun deleteChunks(sourceId: String) {}
        override suspend fun getChunkSettings(sourceId: String): ChunkSettings? = null
        override suspend fun saveChunkSettings(sourceId: String, settings: ChunkSettings) {}
    }

    private class FakeQueueDao : TranscriptionQueueDao {
        private val rows = MutableStateFlow<List<TranscriptionQueueEntity>>(emptyList())
        private var nextId = 1L
        private val inProgress = setOf("DOWNLOADING", "TRANSCRIBING", "PROCESSING")

        fun seed(e: TranscriptionQueueEntity) {
            rows.value = rows.value + e.copy(id = nextId++)
        }

        fun bySource(sourceId: String) = rows.value.find { it.sourceId == sourceId }

        private fun mutate(id: Long, f: (TranscriptionQueueEntity) -> TranscriptionQueueEntity) {
            rows.value = rows.value.map { if (it.id == id) f(it) else it }
        }

        override fun observeAll() = rows
        override suspend fun getAll() = rows.value.sortedBy { it.orderIndex }
        override suspend fun getById(id: Long) = rows.value.find { it.id == id }
        override suspend fun getBySourceId(sourceId: String) = bySource(sourceId)
        override suspend fun getByStatus(status: String) = rows.value.filter { it.status == status }
        override suspend fun getNextPending() =
            rows.value.filter { it.status == "PENDING" }.sortedWith(compareBy({ it.priority }, { it.orderIndex })).firstOrNull()
        override suspend fun raisePriority(id: Long, priority: Int) =
            mutate(id) { if (it.priority > priority) it.copy(priority = priority) else it }
        override suspend fun getCurrentProcessing() = rows.value.find { it.status in inProgress }
        override suspend fun resetInProgressToPending(): Int {
            val n = rows.value.count { it.status in inProgress }
            rows.value = rows.value.map {
                if (it.status in inProgress) it.copy(status = "PENDING", progress = 0f, startedAt = null) else it
            }
            return n
        }
        override suspend fun resetInProgressExcept(sourceId: String): Int {
            val n = rows.value.count { it.status in inProgress && it.sourceId != sourceId }
            rows.value = rows.value.map {
                if (it.status in inProgress && it.sourceId != sourceId) it.copy(status = "PENDING", progress = 0f) else it
            }
            return n
        }
        override suspend fun markCompleted(id: Long, status: String, progress: Float, completedAt: Long) =
            mutate(id) { it.copy(status = status, progress = progress, completedAt = completedAt) }
        override suspend fun getMaxOrderIndex() = rows.value.maxOfOrNull { it.orderIndex }
        override suspend fun insert(entity: TranscriptionQueueEntity): Long {
            val id = nextId++
            rows.value = rows.value + entity.copy(id = id)
            return id
        }
        override suspend fun update(entity: TranscriptionQueueEntity) = mutate(entity.id) { entity }
        override suspend fun delete(entity: TranscriptionQueueEntity) = deleteById(entity.id)
        override suspend fun deleteById(id: Long) {
            rows.value = rows.value.filterNot { it.id == id }
        }
        override suspend fun deleteCompleted() {
            rows.value = rows.value.filterNot { it.status == "COMPLETED" }
        }
        override suspend fun updateProgress(id: Long, status: String, progress: Float) =
            mutate(id) { it.copy(status = status, progress = progress) }
        override suspend fun updateError(id: Long, status: String, errorMessage: String) =
            mutate(id) { it.copy(status = status, errorMessage = errorMessage) }
        override suspend fun updateOrderIndex(id: Long, newIndex: Int) =
            mutate(id) { it.copy(orderIndex = newIndex) }
        override suspend fun deleteAll() {
            rows.value = emptyList()
        }
    }
}
