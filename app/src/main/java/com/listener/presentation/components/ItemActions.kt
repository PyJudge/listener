package com.listener.presentation.components

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.listener.data.local.db.dao.PlaylistDao
import com.listener.data.local.db.dao.RecentLearningDao
import com.listener.data.local.db.entity.PlaylistEntity
import com.listener.data.local.db.entity.PlaylistItemEntity
import com.listener.presentation.playlist.NameDialog
import com.listener.presentation.playlist.RowMenuItem
import com.listener.service.TranscriptionQueueManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 길게 누르기 메뉴가 다루는 항목 (에피소드 또는 로컬 파일) */
data class ItemRef(
    val sourceId: String,
    val sourceType: String, // "PODCAST_EPISODE" | "LOCAL_FILE"
    val title: String
)

/**
 * 여러 목록에서 공통으로 쓰는 항목 동작
 * - 플레이리스트에 추가 (새 플레이리스트 만들어 추가 포함)
 * - 다음에 재생 / 이어서 듣기에 추가 / 이어서 듣기에서 빼기
 *   (이어서 듣기를 어떻게 바꿔도 플레이리스트는 그대로)
 */
@HiltViewModel
class ItemActionsViewModel @Inject constructor(
    private val playlistDao: PlaylistDao,
    private val recentLearningDao: RecentLearningDao,
    private val transcriptionQueueManager: TranscriptionQueueManager,
    private val localFileDao: com.listener.data.local.db.dao.LocalFileDao,
    private val listeningQueue: com.listener.data.repository.ListeningQueueRepository,
    private val playbackController: com.listener.service.PlaybackController
) : ViewModel() {

    /** 예전 버전이 미디어 파일을 팟캐스트로 기록한 경우가 있어 실제 종류로 바로잡음 */
    private suspend fun typeOf(item: ItemRef): String =
        if (localFileDao.getFile(item.sourceId) != null) "LOCAL_FILE" else item.sourceType

    data class Playlists(
        val playlists: List<PlaylistEntity> = emptyList(),
        val itemCounts: Map<Long, Int> = emptyMap()
    )

    val playlists: StateFlow<Playlists> = combine(
        playlistDao.getAllPlaylists(),
        playlistDao.getAllPlaylistItems()
    ) { playlists, items ->
        val counts = items.groupingBy { it.playlistId }.eachCount()
        Playlists(playlists, playlists.associate { it.id to (counts[it.id] ?: 0) })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Playlists())

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun addToPlaylist(playlistId: Long, item: ItemRef) {
        viewModelScope.launch {
            val name = playlists.value.playlists.firstOrNull { it.id == playlistId }?.name
            val alreadyIn = playlistDao.getPlaylistItemsList(playlistId).any { it.sourceId == item.sourceId }
            if (alreadyIn) {
                _messages.emit("이미 '${name ?: "플레이리스트"}'에 있습니다")
                return@launch
            }
            val maxOrder = playlistDao.getMaxOrderIndex(playlistId) ?: -1
            playlistDao.insertPlaylistItem(
                PlaylistItemEntity(
                    playlistId = playlistId,
                    sourceId = item.sourceId,
                    sourceType = typeOf(item),
                    orderIndex = maxOrder + 1,
                    addedAt = System.currentTimeMillis()
                )
            )
            _messages.emit("'${name ?: "플레이리스트"}'에 추가했습니다" + prepareInBackground(item))
        }
    }

    fun createPlaylistAndAdd(name: String, item: ItemRef) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val playlistId = playlistDao.insertPlaylist(
                PlaylistEntity(name = name, createdAt = now, updatedAt = now)
            )
            playlistDao.insertPlaylistItem(
                PlaylistItemEntity(
                    playlistId = playlistId,
                    sourceId = item.sourceId,
                    sourceType = typeOf(item),
                    orderIndex = 0,
                    addedAt = now
                )
            )
            _messages.emit("'$name'에 추가했습니다" + prepareInBackground(item))
        }
    }

    /**
     * 플레이리스트에 넣었다는 건 곧 공부한다는 뜻 → 아직 전사 안 된 항목이면 뒤에서 미리 전사
     * (이미 전사됐거나 대기 중이면 대기열이 알아서 건너뜀)
     * @return 안내 문구 뒷부분
     */
    private suspend fun prepareInBackground(item: ItemRef): String {
        val queued = runCatching {
            transcriptionQueueManager.addToQueue(item.sourceId, typeOf(item))
        }.getOrDefault(-1L)
        return if (queued >= 0) ". 미리 전사해 둡니다" else ""
    }

    /** 이어서 듣기에서 빼기 (들은 위치·전사 결과는 남김 — 다시 넣으면 이어서 들을 수 있음) */
    fun removeFromContinue(item: ItemRef) {
        viewModelScope.launch {
            listeningQueue.remove(item.sourceId)
            _messages.emit("이어서 듣기에서 뺐습니다")
        }
    }

    /** 다음에 재생: 지금 듣는 것 바로 뒤에 */
    fun playNext(item: ItemRef) {
        viewModelScope.launch {
            val current = playbackController.playbackState.value.sourceId.ifEmpty { null }
            if (current == item.sourceId) {
                _messages.emit("지금 듣고 있는 항목입니다")
                return@launch
            }
            listeningQueue.playNext(
                com.listener.data.repository.ListeningQueueRepository.Item(item.sourceId, typeOf(item)),
                current
            )
            _messages.emit("다음에 재생합니다")
        }
    }

    /** 이어서 듣기 맨 뒤에 추가 */
    fun addToContinue(item: ItemRef) {
        viewModelScope.launch {
            val already = listeningQueue.contains(item.sourceId)
            listeningQueue.addToEnd(
                com.listener.data.repository.ListeningQueueRepository.Item(item.sourceId, typeOf(item))
            )
            _messages.emit(if (already) "이미 이어서 듣기에 있습니다" else "이어서 듣기에 추가했습니다")
        }
    }
}

/** 화면마다 하나 두고, 메뉴에서 고른 동작을 처리한다 */
class ItemActionsController internal constructor(
    val viewModel: ItemActionsViewModel
) {
    internal var playlistTarget by mutableStateOf<ItemRef?>(null)
    internal var createTarget by mutableStateOf<ItemRef?>(null)

    fun addToPlaylist(item: ItemRef) { playlistTarget = item }
    fun removeFromContinue(item: ItemRef) = viewModel.removeFromContinue(item)
    fun playNext(item: ItemRef) = viewModel.playNext(item)
    fun addToContinue(item: ItemRef) = viewModel.addToContinue(item)

    /** 에피소드·파일 메뉴 공통: 다음에 재생, 이어서 듣기에 추가, 플레이리스트에 추가 */
    internal fun queueMenuItems(item: ItemRef): List<RowMenuItem> = listOf(
        RowMenuItem("다음에 재생", com.listener.presentation.theme.AppIcons.SkipNext) { playNext(item) },
        RowMenuItem("이어서 듣기에 추가", com.listener.presentation.theme.AppIcons.QueueMusic) { addToContinue(item) },
        RowMenuItem("플레이리스트에 추가", com.listener.presentation.theme.AppIcons.PlaylistAdd) { addToPlaylist(item) }
    )
}

@Composable
fun rememberItemActions(
    viewModel: ItemActionsViewModel = hiltViewModel()
): ItemActionsController {
    val controller = remember(viewModel) { ItemActionsController(viewModel) }
    ItemActionsHost(controller)
    return controller
}

@Composable
private fun ItemActionsHost(controller: ItemActionsController) {
    val vm = controller.viewModel
    val context = LocalContext.current
    val state by vm.playlists.collectAsStateWithLifecycle()

    LaunchedEffect(vm) {
        vm.messages.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    }

    controller.playlistTarget?.let { target ->
        PlaylistSelectDialog(
            playlists = state.playlists,
            itemCounts = state.itemCounts,
            onDismiss = { controller.playlistTarget = null },
            onPlaylistSelected = { id ->
                vm.addToPlaylist(id, target)
                controller.playlistTarget = null
            },
            onCreateNewPlaylist = {
                controller.playlistTarget = null
                controller.createTarget = target
            }
        )
    }

    controller.createTarget?.let { target ->
        NameDialog(
            title = "새 플레이리스트",
            label = "플레이리스트 이름",
            confirmLabel = "만들고 추가",
            onConfirm = { name ->
                vm.createPlaylistAndAdd(name, target)
                controller.createTarget = null
            },
            onDismiss = { controller.createTarget = null }
        )
    }
}
