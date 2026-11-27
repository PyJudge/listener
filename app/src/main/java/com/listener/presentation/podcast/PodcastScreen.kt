package com.listener.presentation.podcast

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import com.listener.presentation.components.CircleIconButton
import com.listener.presentation.components.ScreenGutter
import com.listener.presentation.components.ScreenTitle
import com.listener.presentation.theme.AppIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.listener.data.local.db.entity.SubscribedPodcastEntity
import com.listener.presentation.components.EmptyState
import com.listener.presentation.components.LoadingState
import com.listener.presentation.theme.ListenerTheme
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PodcastScreen(
    onNavigateToSearch: () -> Unit = {},
    onNavigateToDetail: (String) -> Unit = {},
    viewModel: PodcastViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showUnsubscribeDialog by remember { mutableStateOf<SubscribedPodcastEntity?>(null) }
    var draggingIndex by remember { mutableIntStateOf(-1) }
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    val haptic = LocalHapticFeedback.current

    Scaffold(
        topBar = {
            ScreenTitle(title = "팟캐스트") {
                CircleIconButton(
                    icon = AppIcons.Search,
                    contentDescription = "팟캐스트 검색",
                    onClick = onNavigateToSearch
                )
                Spacer(modifier = Modifier.width(12.dp))
            }
        },
        contentWindowInsets = WindowInsets(0)
    ) { paddingValues ->
        Box(modifier = Modifier.padding(paddingValues)) {
            when {
                uiState.isLoading -> {
                    LoadingState()
                }
                uiState.subscriptions.isEmpty() -> {
                    EmptyState(
                        icon = AppIcons.Podcasts,
                        title = "구독한 팟캐스트 없음",
                        description = "구독하면 새 에피소드가 홈에 올라옵니다",
                        actionLabel = "팟캐스트 검색",
                        onAction = onNavigateToSearch
                    )
                }
                else -> {
                    val gridState = rememberLazyGridState()
                    val itemSize = 100.dp // approximate item size for calculating target index

                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(3),
                        contentPadding = PaddingValues(start = ScreenGutter, end = ScreenGutter, top = 8.dp, bottom = 32.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {
                        itemsIndexed(
                            items = uiState.subscriptions,
                            key = { _, podcast -> podcast.feedUrl }
                        ) { index, podcast ->
                            val isDragging = draggingIndex == index
                            var hasDragged by remember { mutableStateOf(false) }
                            var wasLongPressed by remember { mutableStateOf(false) }

                            Box(
                                modifier = Modifier
                                    .zIndex(if (isDragging) 1f else 0f)
                                    .then(
                                        if (isDragging) {
                                            Modifier
                                                .offset {
                                                    IntOffset(
                                                        dragOffsetX.roundToInt(),
                                                        dragOffsetY.roundToInt()
                                                    )
                                                }
                                                .scale(1.04f)
                                        } else Modifier
                                    )
                                    .pointerInput(index) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                wasLongPressed = true
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                draggingIndex = index
                                                dragOffsetX = 0f
                                                dragOffsetY = 0f
                                                hasDragged = false
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                dragOffsetX += dragAmount.x
                                                dragOffsetY += dragAmount.y
                                                if (abs(dragOffsetX) > 10 || abs(dragOffsetY) > 10) {
                                                    hasDragged = true
                                                }
                                            },
                                            onDragEnd = {
                                                if (hasDragged) {
                                                    // Calculate target index based on drag offset
                                                    val columns = 3
                                                    val itemWidth = 120.dp.toPx()
                                                    val itemHeight = 165.dp.toPx() // 아트워크 + 이름 두 줄

                                                    val colOffset = (dragOffsetX / itemWidth).roundToInt()
                                                    val rowOffset = (dragOffsetY / itemHeight).roundToInt()

                                                    val currentRow = draggingIndex / columns
                                                    val currentCol = draggingIndex % columns

                                                    val targetCol = (currentCol + colOffset).coerceIn(0, columns - 1)
                                                    val targetRow = (currentRow + rowOffset).coerceAtLeast(0)
                                                    val targetIndex = (targetRow * columns + targetCol)
                                                        .coerceIn(0, uiState.subscriptions.size - 1)

                                                    if (targetIndex != draggingIndex) {
                                                        viewModel.reorderPodcasts(draggingIndex, targetIndex)
                                                    }
                                                } else {
                                                    // Long press without drag - show unsubscribe
                                                    showUnsubscribeDialog = podcast
                                                }

                                                draggingIndex = -1
                                                dragOffsetX = 0f
                                                dragOffsetY = 0f
                                            },
                                            onDragCancel = {
                                                draggingIndex = -1
                                                dragOffsetX = 0f
                                                dragOffsetY = 0f
                                                wasLongPressed = false
                                            }
                                        )
                                    }
                                    .pointerInput(index, wasLongPressed) {
                                        detectTapGestures(
                                            onTap = {
                                                if (!wasLongPressed) {
                                                    onNavigateToDetail(podcast.feedUrl)
                                                }
                                                wasLongPressed = false
                                            }
                                        )
                                    }
                            ) {
                                PodcastGridItem(
                                    podcast = podcast,
                                    isDragging = isDragging
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Unsubscribe confirmation dialog
    showUnsubscribeDialog?.let { podcast ->
        AlertDialog(
            onDismissRequest = { showUnsubscribeDialog = null },
            title = { Text("구독 취소") },
            text = { Text("'${podcast.title}' 구독을 취소하시겠습니까?\n플레이리스트와 폴더에 넣어 둔 에피소드도 빠집니다.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.unsubscribe(podcast.feedUrl)
                    showUnsubscribeDialog = null
                }) {
                    Text("구독 취소")
                }
            },
            dismissButton = {
                TextButton(onClick = { showUnsubscribeDialog = null }) {
                    Text("닫기")
                }
            }
        )
    }
}

@Composable
private fun PodcastGridItem(
    podcast: SubscribedPodcastEntity,
    isDragging: Boolean
) {
    Column(
        modifier = Modifier
            .clip(MaterialTheme.shapes.medium)
            .background(if (isDragging) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
        ) {
            AsyncImage(
                model = podcast.artworkUrl,
                contentDescription = podcast.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = podcast.title,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PodcastScreenPreview() {
    ListenerTheme {
        // Preview without ViewModel
    }
}
