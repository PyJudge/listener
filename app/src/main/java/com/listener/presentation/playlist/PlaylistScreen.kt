package com.listener.presentation.playlist

import androidx.compose.foundation.background
import com.listener.presentation.components.ItemRef
import com.listener.presentation.components.WithLongPressMenu
import com.listener.presentation.components.rememberItemActions
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.listener.data.local.db.entity.FolderEntity
import com.listener.data.local.db.entity.PlaylistEntity
import com.listener.presentation.components.CircleIconButton
import com.listener.presentation.components.EmptyState
import com.listener.presentation.components.LoadingState
import com.listener.presentation.components.MediaRow
import com.listener.presentation.components.ScreenGutter
import com.listener.presentation.components.ScreenTitle
import com.listener.presentation.components.SectionTitle
import com.listener.presentation.theme.AppIcons

@Composable
fun PlaylistScreen(
    onNavigateToPlaylistDetail: (Long) -> Unit = {},
    onNavigateToFolderDetail: (Long) -> Unit = {},
    onNavigateToPlayer: (String) -> Unit = {},
    onNavigateToTranscription: (String) -> Unit = {},
    viewModel: PlaylistViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val itemActions = rememberItemActions()
    var playlistToDelete by remember { mutableStateOf<PlaylistEntity?>(null) }
    var playlistToRename by remember { mutableStateOf<PlaylistEntity?>(null) }
    var folderToRename by remember { mutableStateOf<FolderEntity?>(null) }
    var folderToDelete by remember { mutableStateOf<FolderEntity?>(null) }
    // 확인 후 목록에서 사라질 때까지 행을 밀린 상태로 둔다
    var deletedKeys by remember { mutableStateOf(setOf<String>()) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        ScreenTitle(title = "플레이리스트") {
            CircleIconButton(
                icon = AppIcons.Add,
                contentDescription = "새 플레이리스트",
                onClick = { viewModel.showCreatePlaylistDialog() },
                modifier = Modifier.padding(end = 12.dp)
            )
        }

        if (uiState.isLoading) {
            LoadingState()
            return@Column
        }

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            // ===== 내 플레이리스트 =====
            item(key = "section_playlists") {
                SectionTitle(title = "내 플레이리스트", modifier = Modifier.animateItem())
            }

            if (uiState.playlists.isEmpty() && uiState.folders.isEmpty()) {
                item(key = "playlists_empty") {
                    EmptyState(
                        icon = AppIcons.QueueMusic,
                        title = "플레이리스트가 없습니다",
                        description = "에피소드와 파일을 묶어 순서대로 들을 수 있습니다.",
                        actionLabel = "새 플레이리스트",
                        onAction = { viewModel.showCreatePlaylistDialog() },
                        modifier = Modifier.animateItem(
                            fadeInSpec = rowTween(),
                            placementSpec = rowTween(),
                            fadeOutSpec = rowTween()
                        )
                    )
                }
            }

            items(uiState.folders, key = { "folder_${it.folder.id}" }) { folder ->
                SwipeToDeleteBox(
                    pendingDelete = folderToDelete?.id == folder.folder.id || "folder_${folder.folder.id}" in deletedKeys,
                    onRequestDelete = { folderToDelete = folder.folder },
                    modifier = Modifier.animateItem(
                        fadeInSpec = rowTween(),
                        placementSpec = rowTween(),
                        fadeOutSpec = rowTween()
                    )
                ) {
                    CollectionRow(
                        name = folder.folder.name,
                        meta = collectionMeta(folder.itemCount, folder.totalDurationMs),
                        artworkUrls = folder.items.map { it.thumbnailUrl },
                        progress = folder.progress,
                        onClick = { onNavigateToFolderDetail(folder.folder.id) },
                        menuItems = listOf(
                            RowMenuItem("열기", AppIcons.Folder) { onNavigateToFolderDetail(folder.folder.id) },
                            RowMenuItem("이름 바꾸기", AppIcons.Edit) { folderToRename = folder.folder },
                            RowMenuItem("폴더 삭제", AppIcons.Delete, destructive = true) {
                                folderToDelete = folder.folder
                            }
                        )
                    )
                }
            }

            items(uiState.playlists, key = { "playlist_${it.playlist.id}" }) { playlist ->
                SwipeToDeleteBox(
                    pendingDelete = playlistToDelete?.id == playlist.playlist.id || "playlist_${playlist.playlist.id}" in deletedKeys,
                    onRequestDelete = { playlistToDelete = playlist.playlist },
                    modifier = Modifier.animateItem(
                        fadeInSpec = rowTween(),
                        placementSpec = rowTween(),
                        fadeOutSpec = rowTween()
                    )
                ) {
                    CollectionRow(
                        name = playlist.playlist.name,
                        meta = collectionMeta(playlist.itemCount, playlist.totalDurationMs),
                        artworkUrls = playlist.artworkUrls,
                        progress = playlist.progress,
                        onClick = { onNavigateToPlaylistDetail(playlist.playlist.id) },
                        menuItems = listOf(
                            RowMenuItem("열기", AppIcons.PlaylistPlay) { onNavigateToPlaylistDetail(playlist.playlist.id) },
                            RowMenuItem("이름 바꾸기", AppIcons.Edit) { playlistToRename = playlist.playlist },
                            RowMenuItem("플레이리스트 삭제", AppIcons.Delete, destructive = true) {
                                playlistToDelete = playlist.playlist
                            }
                        )
                    )
                }
            }

            // ===== 전사 완료 =====
            item(key = "section_transcribed") {
                SectionTitle(title = "전사 완료", modifier = Modifier.animateItem())
            }

            if (uiState.transcribedItems.isEmpty()) {
                item(key = "transcribed_empty") {
                    Text(
                        text = "아직 전사한 항목이 없습니다",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .animateItem()
                            .padding(horizontal = ScreenGutter, vertical = 8.dp)
                    )
                }
            } else {
                items(uiState.transcribedItems, key = { "transcribed_${it.sourceId}" }) { item ->
                    val ref = ItemRef(item.sourceId, item.sourceType, item.title)
                    WithLongPressMenu(
                        items = listOf(RowMenuItem("재생", AppIcons.PlayArrow) { onNavigateToPlayer(item.sourceId) }) +
                            itemActions.queueMenuItems(ref),
                        modifier = Modifier.animateItem(
                            fadeInSpec = rowTween(),
                            placementSpec = rowTween(),
                            fadeOutSpec = rowTween()
                        )
                    ) { onLongClick ->
                        MediaRow(
                            title = item.title,
                            artworkUrl = item.thumbnailUrl,
                            overline = if (item.sourceType == "LOCAL_FILE") "로컬 파일" else item.subtitle.ifBlank { null },
                            meta = item.durationMs?.let { formatPlaylistDuration(it) },
                            onClick = { onNavigateToPlayer(item.sourceId) },
                            onLongClick = onLongClick
                        )
                    }
                }
            }

            item(key = "bottom") { Spacer(modifier = Modifier.height(100.dp)) }
        }
    }

    playlistToRename?.let { playlist ->
        NameDialog(
            title = "플레이리스트 이름 바꾸기",
            label = "이름",
            confirmLabel = "저장",
            initialName = playlist.name,
            onConfirm = {
                viewModel.renamePlaylist(playlist, it)
                playlistToRename = null
            },
            onDismiss = { playlistToRename = null }
        )
    }

    folderToRename?.let { folder ->
        NameDialog(
            title = "폴더 이름 바꾸기",
            label = "이름",
            confirmLabel = "저장",
            initialName = folder.name,
            onConfirm = {
                viewModel.renameFolder(folder, it)
                folderToRename = null
            },
            onDismiss = { folderToRename = null }
        )
    }

    if (uiState.showCreatePlaylistDialog) {
        NameDialog(
            title = "새 플레이리스트",
            label = "플레이리스트 이름",
            confirmLabel = "만들기",
            onConfirm = { viewModel.createPlaylist(it) },
            onDismiss = { viewModel.dismissCreatePlaylistDialog() }
        )
    }

    playlistToDelete?.let { playlist ->
        ConfirmDestructiveDialog(
            title = "플레이리스트 삭제",
            message = "'${playlist.name}' 플레이리스트를 삭제하시겠습니까?",
            confirmLabel = "삭제",
            onDismiss = { playlistToDelete = null },
            onConfirm = {
                deletedKeys = deletedKeys + "playlist_${playlist.id}"
                viewModel.deletePlaylist(playlist)
                playlistToDelete = null
            }
        )
    }

    folderToDelete?.let { folder ->
        ConfirmDestructiveDialog(
            title = "폴더 삭제",
            message = "'${folder.name}' 폴더와 안에 든 항목을 모두 삭제하시겠습니까?",
            confirmLabel = "삭제",
            onDismiss = { folderToDelete = null },
            onConfirm = {
                deletedKeys = deletedKeys + "folder_${folder.id}"
                viewModel.deleteFolder(folder)
                folderToDelete = null
            }
        )
    }
}
