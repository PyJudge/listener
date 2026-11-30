@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.listener.presentation.home

import com.listener.presentation.theme.AppIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import com.listener.presentation.components.ItemRef
import com.listener.presentation.components.WithLongPressMenu
import com.listener.presentation.components.rememberItemActions
import com.listener.presentation.playlist.RowMenuItem
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import com.listener.presentation.components.Artwork
import com.listener.presentation.components.ProgressLine
import com.listener.presentation.theme.pressFeedback
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyRow
import com.listener.presentation.components.MediaRow
import com.listener.presentation.components.Pill
import com.listener.presentation.components.ScreenGutter
import com.listener.presentation.components.SectionTitle
import com.listener.presentation.theme.artworkTone
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.listener.data.local.db.entity.PodcastEpisodeEntity
import com.listener.data.local.db.entity.RecentLearningEntity
import com.listener.presentation.components.ContentBottomSheet
import com.listener.presentation.components.EmptyState
import com.listener.presentation.components.LoadingState
import com.listener.presentation.components.PlaylistSelectDialog
import com.listener.presentation.theme.ListenerTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onNavigateToPlayer: (sourceId: String) -> Unit = {},
    onPlayFromHome: (sourceId: String) -> Unit = onNavigateToPlayer,
    onNavigateToPodcast: () -> Unit = {},
    onNavigateToContinueLearning: () -> Unit = {},
    onNavigateToTranscription: (sourceId: String) -> Unit = {},
    onNavigateToPodcastDetail: (feedUrl: String) -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val itemActions = rememberItemActions()

    // 이어서 듣기 항목을 길게 눌렀을 때 메뉴
    fun continueMenu(learning: RecentLearningEntity): List<RowMenuItem> {
        val ref = ItemRef(learning.sourceId, learning.sourceType, learning.title)
        return listOf(
            RowMenuItem("재생", AppIcons.PlayArrow) { onPlayFromHome(learning.sourceId) },
            RowMenuItem("플레이리스트에 추가", AppIcons.PlaylistAdd) { itemActions.addToPlaylist(ref) },
            RowMenuItem("이어서 듣기에서 빼기", AppIcons.Delete, destructive = true) {
                itemActions.removeFromContinue(ref)
            }
        )
    }
    var confirmClearContinue by remember { mutableStateOf(false) }

    // Bottom sheet state
    var selectedEpisode by remember { mutableStateOf<PodcastEpisodeEntity?>(null) }
    var showPlaylistDialog by remember { mutableStateOf(false) }
    var selectedSourceIdForPlaylist by remember { mutableStateOf<String?>(null) }
    var selectedSourceTypeForPlaylist by remember { mutableStateOf<String?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        when {
            uiState.isLoading -> {
                LoadingState(modifier = Modifier.padding(padding))
            }
            !uiState.hasSubscriptions && uiState.recentLearnings.isEmpty() -> {
                Column(modifier = Modifier.padding(padding)) {
                    HomeHeader()
                    EmptyState(
                        icon = AppIcons.School,
                        title = "아직 들은 것이 없습니다",
                        description = "팟캐스트를 구독하거나 오디오 파일을 추가하면 여기서 이어 들을 수 있습니다",
                        actionLabel = "팟캐스트 둘러보기",
                        onAction = onNavigateToPodcast
                    )
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentPadding = PaddingValues(bottom = 32.dp)
                ) {
                    item { HomeHeader() }

                    // 이어서 듣기: 가장 최근에 들은 하나는 아트워크 톤 카드, 나머지는 목록 순서대로 행
                    if (uiState.recentLearnings.isNotEmpty()) {
                        val hero = uiState.recentLearnings.firstOrNull { it.sourceId == uiState.heroSourceId }
                            ?: uiState.recentLearnings.first()
                        item(key = "hero-${hero.sourceId}") {
                            WithLongPressMenu(
                                items = continueMenu(hero),
                                modifier = Modifier
                                    .padding(horizontal = ScreenGutter)
                                    .animateItem()
                            ) { onLongClick ->
                                ContinueHeroCard(
                                    learning = hero,
                                    onClick = { onNavigateToPlayer(hero.sourceId) },
                                    onPlay = { onPlayFromHome(hero.sourceId) },
                                    onLongClick = onLongClick
                                )
                            }
                        }

                        val rest = uiState.recentLearnings.filter { it.sourceId != hero.sourceId }
                        item(key = "continue-title") {
                            SectionTitle(
                                title = "이어서 듣기",
                                actionLabel = "비우기",
                                onAction = { confirmClearContinue = true }
                            )
                        }
                        if (rest.isNotEmpty()) {
                            items(
                                items = rest,
                                key = { it.sourceId }
                            ) { learning ->
                                WithLongPressMenu(
                                    items = continueMenu(learning),
                                    modifier = Modifier.animateItem()
                                ) { onLongClick ->
                                    RecentLearningItem(
                                        learning = learning,
                                        onClick = { onNavigateToPlayer(learning.sourceId) },
                                        onLongClick = onLongClick
                                    )
                                }
                            }
                        }
                    }

                    // 새 에피소드: 가로로 넘기는 큰 아트워크 타일
                    if (uiState.newEpisodes.isNotEmpty()) {
                        item(key = "new-title") {
                            SectionTitle(
                                title = "새 에피소드",
                                actionLabel = "전체 보기",
                                onAction = onNavigateToPodcast
                            )
                        }
                        item(key = "new-row") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = ScreenGutter),
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                items(uiState.newEpisodes, key = { it.id }) { episode ->
                                    val ref = ItemRef(episode.id, "PODCAST_EPISODE", episode.title)
                                    WithLongPressMenu(
                                        items = listOf(
                                            RowMenuItem("재생", AppIcons.PlayArrow) {
                                                viewModel.markEpisodeAsPlayed(episode.id)
                                                onNavigateToTranscription(episode.id)
                                            }
                                        ) + itemActions.queueMenuItems(ref),
                                        modifier = Modifier.animateItem()
                                    ) { onLongClick ->
                                        EpisodeTile(
                                            episode = episode,
                                            podcastName = uiState.podcastNames[episode.feedUrl],
                                            artworkUrl = uiState.podcastArtwork[episode.feedUrl],
                                            onClick = { selectedEpisode = episode },
                                            onLongClick = onLongClick
                                        )
                                    }
                                }
                            }
                        }
                    } else if (uiState.hasSubscriptions) {
                        item(key = "new-empty") {
                            SectionTitle(title = "새 에피소드")
                            Text(
                                text = "새 에피소드가 없습니다",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = ScreenGutter)
                            )
                        }
                    }

                    // 내 팟캐스트: 아트워크 줄
                    if (uiState.podcastNames.isNotEmpty()) {
                        item(key = "shows-title") {
                            SectionTitle(
                                title = "내 팟캐스트",
                                actionLabel = "전체 보기",
                                onAction = onNavigateToPodcast
                            )
                        }
                        item(key = "shows-row") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = ScreenGutter),
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                items(uiState.podcastNames.entries.toList(), key = { it.key }) { (feedUrl, name) ->
                                    ShowTile(
                                        name = name,
                                        artworkUrl = uiState.podcastArtwork[feedUrl],
                                        onClick = { onNavigateToPodcastDetail(feedUrl) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmClearContinue) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmClearContinue = false },
            title = { Text("이어서 듣기를 비울까요?") },
            text = { Text("목록만 비웁니다. 플레이리스트와 전사한 내용은 그대로 남습니다.") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    viewModel.clearContinue()
                    confirmClearContinue = false
                }) { Text("비우기") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmClearContinue = false }) { Text("취소") }
            }
        )
    }

    // Content Bottom Sheet
    selectedEpisode?.let { episode ->
        ContentBottomSheet(
            title = episode.title,
            subtitle = "팟캐스트 에피소드",
            description = episode.description,
            durationMs = episode.durationMs,
            pubDate = episode.pubDate,
            onDismiss = { selectedEpisode = null },
            onStartLearning = {
                viewModel.markEpisodeAsPlayed(episode.id)
                selectedEpisode = null
                onNavigateToTranscription(episode.id)
            },
            onAddToPlaylist = {
                selectedSourceIdForPlaylist = episode.id
                selectedSourceTypeForPlaylist = "PODCAST_EPISODE"
                showPlaylistDialog = true
                selectedEpisode = null
            },
        )
    }

    // Playlist Select Dialog
    if (showPlaylistDialog && selectedSourceIdForPlaylist != null) {
        PlaylistSelectDialog(
            playlists = uiState.playlists,
            onDismiss = {
                showPlaylistDialog = false
                selectedSourceIdForPlaylist = null
                selectedSourceTypeForPlaylist = null
            },
            onPlaylistSelected = { playlistId ->
                viewModel.addToPlaylist(
                    playlistId = playlistId,
                    sourceId = selectedSourceIdForPlaylist!!,
                    sourceType = selectedSourceTypeForPlaylist ?: "PODCAST_EPISODE"
                )
                showPlaylistDialog = false
                selectedSourceIdForPlaylist = null
                selectedSourceTypeForPlaylist = null
            },
            onCreateNewPlaylist = {
                showPlaylistDialog = false
                viewModel.showCreatePlaylistDialog()
            },
            itemCounts = uiState.playlistItemCounts
        )
    }

    // Create Playlist Dialog
    if (uiState.showCreatePlaylistDialog && selectedSourceIdForPlaylist != null) {
        CreatePlaylistDialog(
            onConfirm = { name ->
                viewModel.createPlaylistAndAddItem(
                    name = name,
                    sourceId = selectedSourceIdForPlaylist!!,
                    sourceType = selectedSourceTypeForPlaylist ?: "PODCAST_EPISODE"
                )
                selectedSourceIdForPlaylist = null
                selectedSourceTypeForPlaylist = null
            },
            onDismiss = {
                viewModel.dismissCreatePlaylistDialog()
                selectedSourceIdForPlaylist = null
                selectedSourceTypeForPlaylist = null
            }
        )
    }
}

@Composable
private fun CreatePlaylistDialog(
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("새 플레이리스트") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("플레이리스트 이름") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name) },
                enabled = name.isNotBlank()
            ) {
                Text("만들기")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("취소")
            }
        }
    )
}

@Composable
private fun HomeHeader() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = ScreenGutter, end = ScreenGutter, top = 20.dp, bottom = 20.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        Text(
            text = "listener",
            style = MaterialTheme.typography.headlineLarge
        )
        Box(
            modifier = Modifier
                .padding(start = 3.dp, bottom = 7.dp)
                .size(8.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
        )
    }
}

/** 새 에피소드 타일: 큰 아트워크 위, 제목 두 줄, 팟캐스트·길이. */
@Composable
private fun EpisodeTile(
    episode: PodcastEpisodeEntity,
    podcastName: String?,
    artworkUrl: String?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .width(156.dp)
            .pressFeedback(interaction)
            .combinedClickable(interactionSource = interaction, indication = null, onClick = onClick, onLongClick = onLongClick)
    ) {
        Box {
            Artwork(imageUrl = artworkUrl, size = 156)
            if (episode.isNew) {
                Pill(
                    text = "신규",
                    container = MaterialTheme.colorScheme.primary,
                    content = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = episode.title,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            minLines = 2
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = buildString {
                podcastName?.let { append(it) }
                episode.durationMs?.let {
                    if (isNotEmpty()) append(" · ")
                    append(formatDuration(it))
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 내 팟캐스트 타일: 아트워크와 이름 한 줄. */
@Composable
private fun ShowTile(
    name: String,
    artworkUrl: String?,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .width(96.dp)
            .pressFeedback(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    ) {
        Artwork(imageUrl = artworkUrl, size = 96)
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 가장 최근 학습 하나를 크게: 아트워크, 제목, 청크 진행, 라임 재생 버튼. */
@Composable
private fun ContinueHeroCard(
    learning: RecentLearningEntity,
    onClick: () -> Unit,
    onPlay: () -> Unit = onClick,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val progress = when {
        learning.completed -> 1f
        learning.totalChunks > 0 -> learning.currentChunkIndex.toFloat() / learning.totalChunks
        else -> 0f
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .pressFeedback(interactionSource)
            .clip(MaterialTheme.shapes.large)
            .background(artworkTone(learning.thumbnailUrl, base = MaterialTheme.colorScheme.surfaceContainer))
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(20.dp)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Artwork(imageUrl = learning.thumbnailUrl, size = 96)
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "이어서 듣기",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = learning.title,
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (learning.subtitle.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = learning.subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                if (learning.completed || learning.totalChunks == 0) {
                    Text(
                        text = if (learning.completed) "✓ 다 들음" else "아직 안 들음",
                        style = MaterialTheme.typography.titleMedium
                    )
                } else Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "${learning.currentChunkIndex + 1}",
                        style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum")
                    )
                    Text(
                        text = " / ${learning.totalChunks} 청크",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 5.dp)
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                ProgressLine(progress = progress)
            }
            Spacer(modifier = Modifier.width(20.dp))
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    // 재생 아이콘이 화면만 열고 재생은 안 하던 문제 → 누르면 바로 이어서 재생
                    .clickable(onClick = onPlay),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = AppIcons.PlayArrow,
                    contentDescription = "이어서 학습",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(30.dp)
                )
            }
        }
    }
}

@Composable
private fun RecentLearningItem(
    learning: RecentLearningEntity,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val progress = when {
        learning.completed -> 1f
        learning.totalChunks > 0 -> learning.currentChunkIndex.toFloat() / learning.totalChunks
        else -> null
    }

    MediaRow(
        title = (if (learning.completed) "✓ " else "") + learning.title,
        artworkUrl = learning.thumbnailUrl,
        meta = buildString {
            if (learning.subtitle.isNotEmpty()) append(learning.subtitle).append(" · ")
            append(
                when {
                    learning.completed -> "다 들음"
                    learning.totalChunks == 0 -> "아직 안 들음"
                    else -> "${learning.currentChunkIndex + 1} / ${learning.totalChunks} 청크"
                }
            )
        },
        progress = progress,
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier
    )
}

private fun formatDuration(ms: Long?): String {
    if (ms == null) return ""
    val minutes = ms / 60000
    return "${minutes}분"
}

@Preview(showBackground = true)
@Composable
private fun HomeScreenPreview() {
    ListenerTheme {
        // Preview without ViewModel
    }
}
