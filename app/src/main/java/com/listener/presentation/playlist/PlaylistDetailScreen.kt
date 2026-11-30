package com.listener.presentation.playlist

import com.listener.presentation.components.ItemRef
import com.listener.presentation.components.rememberItemActions
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.listener.data.local.db.entity.PlaylistEntity
import com.listener.data.local.db.entity.PlaylistItemEntity
import com.listener.presentation.components.CircleIconButton
import com.listener.presentation.components.EmptyState
import com.listener.presentation.components.LoadingState
import com.listener.presentation.components.SubScreenBar
import com.listener.presentation.theme.AppIcons
import com.listener.presentation.theme.ListenerTheme

@Composable
fun PlaylistDetailScreen(
    playlistId: Long,
    onNavigateBack: () -> Unit = {},
    onNavigateToPlayer: (sourceId: String) -> Unit = {},
    onNavigateToTranscription: (sourceId: String) -> Unit = {},
    viewModel: PlaylistDetailViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current

    var showEditDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var itemToRemove by remember { mutableStateOf<PlaylistDetailItem?>(null) }
    // 확인 후 DB에서 사라질 때까지 행을 밀린 상태로 둔다 (되돌아오는 깜빡임 방지)
    var removedKeys by remember { mutableStateOf(setOf<Long>()) }

    when (val state = uiState) {
        is PlaylistDetailUiState.Loading -> {
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                SubScreenBar(onBack = onNavigateBack)
                LoadingState(message = "플레이리스트를 불러오는 중...")
            }
        }
        is PlaylistDetailUiState.Error -> {
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                SubScreenBar(onBack = onNavigateBack)
                EmptyState(
                    icon = AppIcons.PlaylistAdd,
                    title = "불러오지 못했습니다",
                    description = state.message
                )
            }
        }
        is PlaylistDetailUiState.Success -> {
            PlaylistDetailContent(
                state = state,
                onBack = onNavigateBack,
                pendingRemoveKeys = removedKeys + setOfNotNull(itemToRemove?.playlistItem?.id),
                onResumeClick = {
                    // 다 들었으면 처음부터
                    val target = state.items.firstOrNull { !it.isCompleted } ?: state.items.firstOrNull()
                    if (target != null) onNavigateToPlayer(target.playlistItem.sourceId)
                },
                onRemoveCompleted = {
                    viewModel.removeCompletedItems { count ->
                        android.widget.Toast.makeText(
                            context,
                            if (count == 0) "다 들은 항목이 없습니다" else "다 들은 항목 ${count}개를 뺐습니다",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onItemClick = { item -> onNavigateToPlayer(item.playlistItem.sourceId) },
                onAddContent = { viewModel.showAddContentDialog() },
                onRename = { showEditDialog = true },
                onDelete = { showDeleteDialog = true },
                onRequestRemove = { itemToRemove = it },
                onReorder = { from, to -> viewModel.reorderItems(from, to) }
            )

            if (showEditDialog) {
                NameDialog(
                    title = "플레이리스트 이름 바꾸기",
                    label = "이름",
                    confirmLabel = "저장",
                    initialName = state.playlist.name,
                    onDismiss = { showEditDialog = false },
                    onConfirm = { newName ->
                        viewModel.updatePlaylistName(newName)
                        showEditDialog = false
                    }
                )
            }

            if (showDeleteDialog) {
                ConfirmDestructiveDialog(
                    title = "플레이리스트 삭제",
                    message = "'${state.playlist.name}' 플레이리스트를 삭제하시겠습니까? 되돌릴 수 없습니다.",
                    confirmLabel = "삭제",
                    onDismiss = { showDeleteDialog = false },
                    onConfirm = {
                        showDeleteDialog = false
                        viewModel.deletePlaylist { onNavigateBack() }
                    }
                )
            }

            itemToRemove?.let { item ->
                ConfirmDestructiveDialog(
                    title = "플레이리스트에서 빼기",
                    message = "'${item.title}' 항목을 플레이리스트에서 빼시겠습니까? 이 항목의 녹음도 지워집니다.",
                    confirmLabel = "빼기",
                    onDismiss = { itemToRemove = null },
                    onConfirm = {
                        removedKeys = removedKeys + item.playlistItem.id
                        viewModel.removeItem(item)
                        itemToRemove = null
                    }
                )
            }

            if (state.showAddContentDialog) {
                AddContentDialog(
                    availableContent = state.availableContent,
                    onDismiss = { viewModel.dismissAddContentDialog() },
                    onAddContent = { item -> viewModel.addContentToPlaylist(item) }
                )
            }
        }
    }
}

@Composable
private fun PlaylistDetailContent(
    state: PlaylistDetailUiState.Success,
    onBack: () -> Unit,
    pendingRemoveKeys: Set<Long>,
    onResumeClick: () -> Unit,
    onItemClick: (PlaylistDetailItem) -> Unit,
    onAddContent: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onRequestRemove: (PlaylistDetailItem) -> Unit,
    onReorder: (Int, Int) -> Unit,
    onRemoveCompleted: () -> Unit = {}
) {
    val artworkUrls = remember(state.items) {
        state.items.mapNotNull { it.thumbnailUrl }.distinct().take(4)
    }
    val itemActions = rememberItemActions()
    CollectionDetailLayout(
        name = state.playlist.name,
        meta = collectionMeta(state.items.size, state.totalDurationMs),
        progress = state.progress,
        artworkUrls = artworkUrls,
        items = state.items,
        key = { it.playlistItem.id },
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
        onPrimary = onResumeClick,
        onBack = onBack,
        menuItems = listOf(
            RowMenuItem("항목 추가", AppIcons.PlaylistAdd, onClick = onAddContent),
            RowMenuItem("다 들은 항목 빼기", AppIcons.Check, onClick = onRemoveCompleted),
            RowMenuItem("이름 바꾸기", AppIcons.Edit, onClick = onRename),
            RowMenuItem("플레이리스트 삭제", AppIcons.Delete, destructive = true, onClick = onDelete)
        ),
        pendingRemoveKeys = pendingRemoveKeys,
        onItemClick = onItemClick,
        itemMenu = { item ->
            listOf(
                RowMenuItem("재생", AppIcons.PlayArrow) { onItemClick(item) }
            ) + itemActions.queueMenuItems(
                ItemRef(item.playlistItem.sourceId, item.playlistItem.sourceType, item.title)
            ) + listOf(
                RowMenuItem("플레이리스트에서 빼기", AppIcons.Delete, destructive = true) { onRequestRemove(item) }
            )
        },
        onRequestRemove = onRequestRemove,
        onReorder = onReorder,
        headerActions = {
            if (state.items.isNotEmpty()) Spacer(modifier = Modifier.width(HeaderActionGap))
            CircleIconButton(
                icon = AppIcons.PlaylistAdd,
                contentDescription = "항목 추가",
                onClick = onAddContent,
                size = 52.dp
            )
        },
        emptyContent = {
            EmptyState(
                icon = AppIcons.PlaylistAdd,
                title = "플레이리스트가 비어 있습니다",
                description = "전사를 마친 에피소드와 파일을 넣을 수 있습니다",
                actionLabel = "항목 추가",
                onAction = onAddContent
            )
        }
    )
}

@Composable
private fun AddContentDialog(
    availableContent: List<AvailableContentItem>,
    onDismiss: () -> Unit,
    onAddContent: (AvailableContentItem) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text("항목 추가", style = MaterialTheme.typography.titleLarge) },
        text = {
            if (availableContent.isEmpty()) {
                Text(
                    text = "추가할 항목이 없습니다. 전사를 마친 에피소드와 파일만 넣을 수 있습니다.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
                    items(availableContent, key = { it.sourceId }) { item ->
                        AddContentItem(item = item, onAdd = { onAddContent(item) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("완료") }
        }
    )
}

@Composable
private fun AddContentItem(
    item: AvailableContentItem,
    onAdd: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = item.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        if (item.isAlreadyAdded) {
            Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = AppIcons.Check,
                    contentDescription = "추가됨",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        } else {
            CircleIconButton(
                icon = AppIcons.Add,
                contentDescription = "플레이리스트에 추가",
                onClick = onAdd
            )
        }
    }
}

// Preview

@Preview(showBackground = true)
@Composable
private fun PlaylistDetailScreenPreview() {
    ListenerTheme {
        val now = System.currentTimeMillis()
        fun item(id: Long, title: String, progress: Float, completed: Boolean, current: Boolean) = PlaylistDetailItem(
            playlistItem = PlaylistItemEntity(
                id = id,
                playlistId = 1,
                sourceId = "ep$id",
                sourceType = "PODCAST_EPISODE",
                orderIndex = (id - 1).toInt(),
                addedAt = now
            ),
            title = title,
            subtitle = "All Ears English",
            durationMs = 20 * 60 * 1000L,
            progress = progress,
            isCompleted = completed,
            isCurrent = current
        )
        PlaylistDetailContent(
            state = PlaylistDetailUiState.Success(
                playlist = PlaylistEntity(id = 1, name = "English Conversation Practice", createdAt = now, updatedAt = now),
                items = listOf(
                    item(1, "EP.285 Basic Greetings", 1f, true, false),
                    item(2, "EP.286 Small Talk", 0.4f, false, true),
                    item(3, "EP.287 Asking Questions", 0f, false, false)
                ),
                totalDurationMs = 60 * 60 * 1000L,
                progress = 0.33f,
                completedCount = 1
            ),
            onBack = {},
            pendingRemoveKeys = emptySet(),
            onResumeClick = {},
            onItemClick = {},
            onAddContent = {},
            onRename = {},
            onDelete = {},
            onRequestRemove = {},
            onReorder = { _, _ -> }
        )
    }
}
