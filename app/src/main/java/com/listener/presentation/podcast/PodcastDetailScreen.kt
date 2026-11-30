package com.listener.presentation.podcast

import android.widget.Toast
import com.listener.presentation.components.ItemRef
import com.listener.presentation.components.WithLongPressMenu
import com.listener.presentation.components.rememberItemActions
import com.listener.presentation.playlist.RowMenuItem
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.graphics.Color
import com.listener.presentation.components.Artwork
import com.listener.presentation.components.CircleIconButton
import com.listener.presentation.components.ExpandableText
import com.listener.presentation.components.MediaRow
import com.listener.presentation.components.RowDivider
import com.listener.presentation.components.ScreenGutter
import com.listener.presentation.components.SectionTitle
import com.listener.presentation.components.SubScreenBar
import com.listener.presentation.theme.ListenerEase
import com.listener.presentation.theme.artworkTone
import com.listener.presentation.theme.AppIcons
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.listener.data.local.db.entity.PodcastEpisodeEntity
import com.listener.data.local.db.entity.SubscribedPodcastEntity
import com.listener.presentation.components.ContentBottomSheet
import com.listener.presentation.components.EmptyState
import com.listener.presentation.components.ButtonStyle
import com.listener.presentation.components.ListenerButton
import com.listener.presentation.components.ListenerCard
import com.listener.presentation.components.LoadingState
import com.listener.presentation.theme.ListenerTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PodcastDetailScreen(
    feedUrl: String,
    focusEpisodeId: String? = null,
    onNavigateBack: () -> Unit = {},
    onNavigateToTranscription: (String) -> Unit = {},
    viewModel: PodcastDetailViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val itemActions = rememberItemActions()
    val context = androidx.compose.ui.platform.LocalContext.current
    var showMenu by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val podcast = (uiState as? PodcastDetailUiState.Success)?.podcast

    // 큰 머리글이 지나가면 상단 바에 제목과 면을 깐다
    val scrolledPastHeader by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 420 }
    }
    val tone = artworkTone(podcast?.artworkUrl)
    val barColor by animateColorAsState(
        targetValue = if (scrolledPastHeader) MaterialTheme.colorScheme.background else tone,
        animationSpec = tween(200, easing = ListenerEase),
        label = "barColor"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        when (val state = uiState) {
            is PodcastDetailUiState.Loading -> {
                LoadingState(message = "에피소드 불러오는 중")
            }

            is PodcastDetailUiState.Error -> {
                ErrorContent(
                    message = state.message,
                    onRetry = viewModel::refresh
                )
            }

            is PodcastDetailUiState.Success -> {
                var selectedEpisode by remember { mutableStateOf<PodcastEpisodeEntity?>(null) }
                // 플레이어 상단에서 넘어왔으면 그 에피소드로 스크롤하고 상세 시트를 띄움 (한 번만)
                var focusHandled by rememberSaveable(focusEpisodeId) { mutableStateOf(false) }
                LaunchedEffect(state.episodes, focusEpisodeId) {
                    if (focusEpisodeId == null || focusHandled) return@LaunchedEffect
                    val index = state.episodes.indexOfFirst { it.id == focusEpisodeId }
                    if (index >= 0) {
                        focusHandled = true
                        selectedEpisode = state.episodes[index]
                        // 머리글(팟캐스트 정보)과 "에피소드 N개" 제목 다음부터 에피소드 행
                        listState.animateScrollToItem(index + 2)
                    }
                }
                // 미리보기(미구독)에서 학습을 누르면 먼저 구독을 권한다: 전사는 DB의 에피소드 행이 필요하다
                var pendingLearnEpisode by remember { mutableStateOf<PodcastEpisodeEntity?>(null) }
                val startLearning: (PodcastEpisodeEntity) -> Unit = { episode ->
                    if (state.isSubscribed) onNavigateToTranscription(episode.id)
                    else pendingLearnEpisode = episode
                }
                // 플레이리스트·대기열은 DB에 저장된 에피소드만 담을 수 있어 구독한 팟캐스트에서만
                val addToPlaylist: (PodcastEpisodeEntity) -> Unit = { episode ->
                    if (state.isSubscribed) {
                        itemActions.addToPlaylist(ItemRef(episode.id, "PODCAST_EPISODE", episode.title))
                    } else {
                        Toast.makeText(context, "구독한 뒤 플레이리스트에 넣을 수 있습니다", Toast.LENGTH_SHORT).show()
                    }
                }
                val episodeMenu: (PodcastEpisodeEntity) -> List<RowMenuItem> = { episode ->
                    val ref = ItemRef(episode.id, "PODCAST_EPISODE", episode.title)
                    buildList {
                        add(RowMenuItem("재생", AppIcons.PlayArrow) { startLearning(episode) })
                        if (state.isSubscribed) addAll(itemActions.queueMenuItems(ref))
                    }
                }

                SuccessContent(
                    podcast = state.podcast,
                    episodes = state.episodes,
                    isRefreshing = state.isRefreshing,
                    isSubscribed = state.isSubscribed,
                    isSubscribing = state.isSubscribing,
                    listState = listState,
                    headerColor = tone,
                    onRefresh = viewModel::refresh,
                    onSubscribe = { viewModel.subscribe() },
                    onEpisodeClick = { episode -> selectedEpisode = episode },
                    onStartLearning = startLearning,
                    episodeMenu = episodeMenu
                )

                pendingLearnEpisode?.let { episode ->
                    AlertDialog(
                        onDismissRequest = { pendingLearnEpisode = null },
                        title = { Text("구독이 필요합니다") },
                        text = { Text("'${state.podcast.title}' 팟캐스트를 구독해야 에피소드를 학습할 수 있습니다.") },
                        confirmButton = {
                            TextButton(
                                enabled = !state.isSubscribing,
                                onClick = {
                                    pendingLearnEpisode = null
                                    viewModel.subscribe { onNavigateToTranscription(episode.id) }
                                }
                            ) { Text("구독하고 학습") }
                        },
                        dismissButton = {
                            TextButton(onClick = { pendingLearnEpisode = null }) { Text("닫기") }
                        }
                    )
                }

                selectedEpisode?.let { episode ->
                    ContentBottomSheet(
                        title = episode.title,
                        subtitle = state.podcast.title,
                        artworkUrl = state.podcast.artworkUrl,
                        description = episode.description,
                        durationMs = episode.durationMs,
                        pubDate = episode.pubDate,
                        onDismiss = { selectedEpisode = null },
                        onStartLearning = {
                            // markAsRead는 전사 성공 후에 호출 (API 키 없음 등으로 실패 시 new 유지)
                            selectedEpisode = null
                            startLearning(episode)
                        },
                        onAddToPlaylist = {
                            selectedEpisode = null
                            addToPlaylist(episode)
                        },

                        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                    )
                }
            }
        }

        SubScreenBar(
            onBack = onNavigateBack,
            title = podcast?.title,
            showTitle = scrolledPastHeader,
            modifier = Modifier.background(barColor)
        ) {
            if ((uiState as? PodcastDetailUiState.Success)?.isSubscribed == true) {
                Box {
                    IconButton(onClick = { showMenu = true }) {
                        Icon(imageVector = AppIcons.MoreVert, contentDescription = "더 보기")
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false },
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        shape = MaterialTheme.shapes.medium
                    ) {
                        DropdownMenuItem(
                            text = { Text("새로고침") },
                            onClick = {
                                showMenu = false
                                viewModel.refresh()
                            },
                            leadingIcon = { Icon(AppIcons.Refresh, contentDescription = null) }
                        )
                        DropdownMenuItem(
                            text = { Text("구독 취소", color = MaterialTheme.colorScheme.error) },
                            onClick = {
                                showMenu = false
                                viewModel.unsubscribe { onNavigateBack() }
                            },
                            leadingIcon = { Icon(AppIcons.Close, contentDescription = null, tint = MaterialTheme.colorScheme.error) }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SuccessContent(
    podcast: SubscribedPodcastEntity,
    episodes: List<PodcastEpisodeEntity>,
    isRefreshing: Boolean,
    listState: LazyListState,
    headerColor: Color,
    onRefresh: () -> Unit,
    onEpisodeClick: (PodcastEpisodeEntity) -> Unit,
    onStartLearning: (PodcastEpisodeEntity) -> Unit,
    modifier: Modifier = Modifier,
    episodeMenu: (PodcastEpisodeEntity) -> List<RowMenuItem> = { emptyList() },
    isSubscribed: Boolean = true,
    isSubscribing: Boolean = false,
    onSubscribe: () -> Unit = {}
) {
    PullToRefreshBox(
        // 에피소드가 있을 때만 PullToRefresh 스피너 표시 (첫 로딩 시 스피너 중복 방지)
        isRefreshing = isRefreshing && episodes.isNotEmpty(),
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize()
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = 32.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            item(key = "header") {
                PodcastHeader(
                    podcast = podcast,
                    episodeCount = episodes.size,
                    background = headerColor,
                    latestEpisode = episodes.firstOrNull(),
                    onStartLatest = { episodes.firstOrNull()?.let(onStartLearning) },
                    isSubscribed = isSubscribed,
                    isSubscribing = isSubscribing,
                    onSubscribe = onSubscribe
                )
            }

            if (isRefreshing && episodes.isEmpty()) {
                item(key = "loading") {
                    LoadingState(
                        message = "에피소드 불러오는 중",
                        modifier = Modifier.height(240.dp)
                    )
                }
            } else if (episodes.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        icon = AppIcons.Podcasts,
                        title = "에피소드 없음",
                        description = "아래로 당기면 새 에피소드를 확인합니다"
                    )
                }
            } else {
                item(key = "episodes-title") {
                    SectionTitle(title = "에피소드 ${episodes.size}개")
                }
                itemsIndexed(episodes, key = { _, it -> it.id }) { index, episode ->
                    Column(modifier = Modifier.animateItem()) {
                        if (index > 0) RowDivider(inset = ScreenGutter)
                        WithLongPressMenu(items = episodeMenu(episode)) { onLongClick ->
                            MediaRow(
                                title = episode.title,
                                showArtwork = false,
                                overline = episode.pubDate.takeIf { it > 0L }?.let { formatDate(it) },
                                meta = episode.durationMs?.let { formatDuration(it) },
                                isNew = episode.isNew,
                                onClick = { onEpisodeClick(episode) },
                                onLongClick = onLongClick,
                                trailing = {
                                    CircleIconButton(
                                        icon = AppIcons.PlayArrow,
                                        contentDescription = "학습 시작",
                                        onClick = { onStartLearning(episode) }
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 아트워크 톤 면 위에: 아트워크, 이름, 개수, 접힌 소개, 최신 회차 학습 버튼. */
@Composable
private fun PodcastHeader(
    podcast: SubscribedPodcastEntity,
    episodeCount: Int,
    background: Color,
    latestEpisode: PodcastEpisodeEntity?,
    onStartLatest: () -> Unit,
    isSubscribed: Boolean = true,
    isSubscribing: Boolean = false,
    onSubscribe: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(background)
            .statusBarsPadding()
            .padding(top = 64.dp, start = ScreenGutter, end = ScreenGutter, bottom = 24.dp)
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Artwork(imageUrl = podcast.artworkUrl, size = 128)
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = podcast.title,
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (isSubscribed && podcast.addedAt > 0L) {
                        "에피소드 ${episodeCount}개 · ${formatDate(podcast.addedAt)} 구독"
                    } else {
                        "에피소드 ${episodeCount}개"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        podcast.description?.takeIf { it.isNotBlank() }?.let { description ->
            Spacer(modifier = Modifier.height(18.dp))
            ExpandableText(text = description.replace(Regex("<[^>]*>"), "").trim())
        }

        if (!isSubscribed) {
            Spacer(modifier = Modifier.height(20.dp))
            ListenerButton(
                text = if (isSubscribing) "구독하는 중…" else "구독",
                onClick = onSubscribe,
                icon = AppIcons.Add,
                enabled = !isSubscribing,
                style = if (latestEpisode != null) ButtonStyle.Outline else ButtonStyle.Primary,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (latestEpisode != null) {
            Spacer(modifier = Modifier.height(if (isSubscribed) 20.dp else 10.dp))
            ListenerButton(
                text = "최신 회차 학습",
                onClick = onStartLatest,
                icon = AppIcons.PlayArrow,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ErrorContent(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = AppIcons.ErrorOutline,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.error
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "불러오지 못했습니다",
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(24.dp))
            ListenerButton(
                text = "다시 시도",
                onClick = onRetry
            )
        }
    }
}

private fun buildSubtitle(episode: PodcastEpisodeEntity): String {
    val date = formatDate(episode.pubDate)
    val duration = episode.durationMs?.let { formatDuration(it) }
    return if (duration != null) "$date - $duration" else date
}

private fun formatDate(timestamp: Long): String {
    val thisYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
    val cal = java.util.Calendar.getInstance().apply { timeInMillis = timestamp }
    val pattern = if (cal.get(java.util.Calendar.YEAR) == thisYear) "M월 d일" else "yyyy년 M월 d일"
    return SimpleDateFormat(pattern, Locale.KOREAN).format(Date(timestamp))
}

private fun formatDuration(durationMs: Long): String {
    val totalSeconds = durationMs / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60

    return when {
        hours > 0 -> "${hours}시간 ${minutes}분"
        else -> "${minutes}분"
    }
}

@Preview(showBackground = true)
@Composable
private fun PodcastDetailScreenPreview() {
    ListenerTheme {
        SuccessContent(
            podcast = SubscribedPodcastEntity(
                feedUrl = "https://example.com/feed",
                collectionId = 123,
                title = "Sample Podcast",
                description = "This is a sample podcast description that explains what the podcast is about.",
                artworkUrl = null,
                lastCheckedAt = System.currentTimeMillis(),
                addedAt = System.currentTimeMillis()
            ),
            episodes = listOf(
                PodcastEpisodeEntity(
                    id = "1",
                    feedUrl = "https://example.com/feed",
                    title = "Episode 1: Introduction",
                    audioUrl = "https://example.com/ep1.mp3",
                    description = "This is the first episode",
                    durationMs = 3600000,
                    pubDate = System.currentTimeMillis(),
                    isNew = true
                ),
                PodcastEpisodeEntity(
                    id = "2",
                    feedUrl = "https://example.com/feed",
                    title = "Episode 2: Deep Dive",
                    audioUrl = "https://example.com/ep2.mp3",
                    description = "Going deeper",
                    durationMs = 2700000,
                    pubDate = System.currentTimeMillis() - 86400000,
                    isNew = false
                )
            ),
            isRefreshing = false,
            listState = rememberLazyListState(),
            headerColor = MaterialTheme.colorScheme.surfaceContainer,
            onRefresh = {},
            onEpisodeClick = {},
            onStartLearning = {}
        )
    }
}
