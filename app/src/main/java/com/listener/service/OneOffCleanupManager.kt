package com.listener.service

import android.content.Context
import android.util.Log
import com.listener.data.local.db.dao.ChunkSettingsDao
import com.listener.data.local.db.dao.FolderDao
import com.listener.data.local.db.dao.PlaylistDao
import com.listener.data.local.db.dao.RecentLearningDao
import com.listener.data.local.db.dao.TranscriptionDao
import com.listener.data.repository.TranscriptionRepositoryImpl
import com.listener.domain.repository.TranscriptionRepository
import com.listener.domain.repository.TranscriptionState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 한 번 듣고 마는 항목 정리
 *
 * 플레이리스트·폴더에 넣지 않은 항목은 마지막으로 들은 지 7일이 지나면 오디오와 전사 결과를 지운다.
 * (녹음은 애초에 보관하지 않음 — 앱을 켤 때 남은 녹음을 모두 지움)
 * - 다시 들으면 날짜가 갱신되므로 계속 듣는 항목은 지워지지 않음
 * - 에피소드/파일 정보, 들은 위치, 이어서 듣기 목록은 남겨 둠 → 다시 재생하면 알아서 받고 전사함
 * - 플레이리스트·폴더 항목은 지우지 않음
 */
@Singleton
class OneOffCleanupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val playlistDao: PlaylistDao,
    private val folderDao: FolderDao,
    private val recentLearningDao: RecentLearningDao,
    private val transcriptionDao: TranscriptionDao,
    private val chunkSettingsDao: ChunkSettingsDao,
    private val recordingManager: RecordingManager,
    private val transcriptionRepository: TranscriptionRepository,
    private val playbackController: PlaybackController
) {
    companion object {
        private const val TAG = "OneOffCleanup"
        const val KEEP_MS = 7L * 24 * 60 * 60 * 1000
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    fun runInBackground() {
        scope.launch { runCatching { cleanUp() }.onFailure { Log.e(TAG, "cleanup failed", it) } }
    }

    /** @return 정리한 항목 수 */
    suspend fun cleanUp(now: Long = System.currentTimeMillis()): Int = mutex.withLock {
        val kept = buildSet {
            playlistDao.getAllPlaylistItems().first().forEach { add(it.sourceId) }
            folderDao.getAllFolderItems().first().forEach { add(it.sourceId) }
            // 지금 재생 중이거나 전사 중인 항목은 건드리지 않음
            playbackController.playbackState.value.sourceId.takeIf { it.isNotEmpty() }?.let { add(it) }
            (transcriptionRepository.transcriptionState.value as? TranscriptionState.InProgress)?.let { add(it.sourceId) }
        }
        // 녹음은 보관하지 않으므로 지금 듣는 항목 것만 빼고 모두 지움
        recordingManager.clearRecordings(
            exceptSourceId = playbackController.playbackState.value.sourceId.ifEmpty { null }
        )

        val lastListened = recentLearningDao.observeAll().first().associate { it.sourceId to it.lastAccessedAt }

        var removed = 0
        for (t in transcriptionDao.getAllTranscriptionsList()) {
            if (t.sourceId in kept) continue
            // 들은 적이 없으면 전사한 때부터 셈
            val last = maxOf(lastListened[t.sourceId] ?: 0L, t.createdAt)
            if (now - last < KEEP_MS) continue
            Log.d(TAG, "Removing audio and transcription of ${t.sourceId} (last activity ${(now - last) / 86_400_000}d ago)")
            transcriptionDao.deleteChunks(t.sourceId)
            transcriptionDao.deleteTranscription(t.sourceId)
            chunkSettingsDao.deleteSettings(t.sourceId)
            File(
                TranscriptionRepositoryImpl.audioDir(context),
                "${TranscriptionRepositoryImpl.safeFileName(t.sourceId)}.mp3"
            ).delete()
            removed++
        }
        if (removed > 0) Log.i(TAG, "Cleaned up $removed one-off item(s)")
        removed
    }
}
