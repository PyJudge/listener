package com.listener.presentation.playlist

import com.listener.presentation.components.ItemRef
import com.listener.presentation.components.rememberItemActions
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import com.listener.presentation.components.EmptyState
import com.listener.presentation.components.LoadingState
import com.listener.presentation.components.SubScreenBar
import com.listener.presentation.theme.AppIcons

@Composable
fun FolderDetailScreen(
    folderId: Long,
    onNavigateBack: () -> Unit = {},
    onNavigateToPlayer: (sourceId: String) -> Unit = {},
    onNavigateToTranscription: (sourceId: String) -> Unit = {},
    viewModel: FolderDetailViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()

    var showEditDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var itemToRemove by remember { mutableStateOf<FolderDetailItem?>(null) }
    // 확인 후 DB에서 사라질 때까지 행을 밀린 상태로 둔다 (되돌아오는 깜빡임 방지)
    var removedKeys by remember { mutableStateOf(setOf<Long>()) }

    when (val state = uiState) {
        is FolderDetailUiState.Loading -> {
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                SubScreenBar(onBack = onNavigateBack)
                LoadingState(message = "폴더를 불러오는 중...")
            }
        }
        is FolderDetailUiState.Error -> {
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                SubScreenBar(onBack = onNavigateBack)
                EmptyState(
                    icon = AppIcons.Folder,
                    title = "불러오지 못했습니다",
                    description = state.message
                )
            }
        }
        is FolderDetailUiState.Success -> {
            val itemActions = rememberItemActions()
            val artworkUrls = remember(state.items) {
                state.items.mapNotNull { it.thumbnailUrl }.distinct().take(4)
            }
            CollectionDetailLayout(
                name = state.folder.name,
                meta = collectionMeta(state.items.size, state.totalDurationMs),
                progress = state.progress,
                artworkUrls = artworkUrls,
                items = state.items,
                key = { it.folderItem.id },
                view = { item ->
                    CollectionItemView(
                        title = item.title,
                        meta = listOfNotNull(
                            item.subtitle.takeIf { it.isNotBlank() },
                            item.durationMs?.let { formatPlaylistDuration(it) }
                        ).joinToString(" · ").ifBlank { null },
                        artworkUrl = item.thumbnailUrl,
                        progress = item.progress,
                        isCurrent = item.isCurrent,
                        isCompleted = item.isCompleted
                    )
                },
                primaryLabel = if (state.items.isEmpty()) null else if (state.completedCount == 0) "학습 시작" else "이어서 학습",
                onPrimary = {
                    val firstIncomplete = state.items.firstOrNull { !it.isCompleted }
                    if (firstIncomplete != null) {
                        onNavigateToPlayer(firstIncomplete.folderItem.sourceId)
                    }
                },
                onBack = onNavigateBack,
                menuItems = listOf(
                    RowMenuItem("이름 바꾸기", AppIcons.Edit) { showEditDialog = true },
                    RowMenuItem("폴더 삭제", AppIcons.Delete, destructive = true) { showDeleteDialog = true }
                ),
                pendingRemoveKeys = removedKeys + setOfNotNull(itemToRemove?.folderItem?.id),
                onItemClick = { item -> onNavigateToPlayer(item.folderItem.sourceId) },
                itemMenu = { item ->
                    listOf(
                        RowMenuItem("재생", AppIcons.PlayArrow) { onNavigateToPlayer(item.folderItem.sourceId) },
                    ) + itemActions.queueMenuItems(
                        ItemRef(item.folderItem.sourceId, item.folderItem.sourceType, item.title)
                    ) + listOf(
                        RowMenuItem("폴더에서 빼기", AppIcons.Delete, destructive = true) { itemToRemove = item }
                    )
                },
                onRequestRemove = { itemToRemove = it },
                onReorder = { from, to -> viewModel.reorderItems(from, to) },
                emptyContent = {
                    EmptyState(
                        icon = AppIcons.Folder,
                        title = "폴더가 비어 있습니다",
                        description = "전사를 마친 에피소드와 파일을 넣을 수 있습니다"
                    )
                }
            )

            if (showEditDialog) {
                NameDialog(
                    title = "폴더 이름 바꾸기",
                    label = "이름",
                    confirmLabel = "저장",
                    initialName = state.folder.name,
                    onDismiss = { showEditDialog = false },
                    onConfirm = { newName ->
                        viewModel.updateFolderName(newName)
                        showEditDialog = false
                    }
                )
            }

            if (showDeleteDialog) {
                ConfirmDestructiveDialog(
                    title = "폴더 삭제",
                    message = "'${state.folder.name}' 폴더와 안에 든 항목을 모두 삭제하시겠습니까?",
                    confirmLabel = "삭제",
                    onDismiss = { showDeleteDialog = false },
                    onConfirm = {
                        showDeleteDialog = false
                        viewModel.deleteFolder { onNavigateBack() }
                    }
                )
            }

            itemToRemove?.let { item ->
                ConfirmDestructiveDialog(
                    title = "폴더에서 빼기",
                    message = "'${item.title}' 항목을 폴더에서 빼시겠습니까?",
                    confirmLabel = "빼기",
                    onDismiss = { itemToRemove = null },
                    onConfirm = {
                        removedKeys = removedKeys + item.folderItem.id
                        viewModel.removeItem(item)
                        itemToRemove = null
                    }
                )
            }
        }
    }
}
