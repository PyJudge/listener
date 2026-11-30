package com.listener.presentation.transcription

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.listener.data.local.db.entity.TranscriptionQueueStatus
import com.listener.presentation.components.CircleIconButton
import com.listener.presentation.components.EmptyState
import com.listener.presentation.components.MediaRow
import com.listener.presentation.components.Pill
import com.listener.presentation.components.RowDivider
import com.listener.presentation.components.SectionTitle
import com.listener.presentation.components.SubScreenBar
import com.listener.presentation.theme.AppIcons
import com.listener.presentation.theme.ListenerAnimation
import com.listener.presentation.theme.ListenerEase
import com.listener.service.QueueItem
import kotlin.math.roundToInt

@Composable
fun TranscriptionQueueScreen(
    onNavigateBack: () -> Unit,
    viewModel: TranscriptionQueueViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val queueState = uiState.queueState

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        SubScreenBar(onBack = onNavigateBack, title = "전사 대기열")

        if (queueState.allItems.isEmpty()) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                EmptyState(
                    icon = AppIcons.Queue,
                    title = "대기 중인 전사가 없습니다",
                    description = "플레이리스트에 넣거나 파일을 추가하면 여기서 미리 전사합니다"
                )
            }
        } else {
            QueueList(
                currentItem = queueState.currentItem,
                pendingItems = queueState.pendingItems,
                failedItems = queueState.failedItems,
                completedItems = queueState.completedItems,
                onRemove = viewModel::removeItem,
                onRetry = viewModel::retry,
                onReorder = viewModel::reorderQueue,
                onClearCompleted = viewModel::clearCompleted,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun QueueList(
    currentItem: QueueItem?,
    pendingItems: List<QueueItem>,
    failedItems: List<QueueItem>,
    completedItems: List<QueueItem>,
    onRemove: (Long) -> Unit,
    onRetry: (Long) -> Unit,
    onReorder: (Int, Int) -> Unit,
    onClearCompleted: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    var draggingItemIndex by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val itemHeight = with(density) { 88.dp.toPx() }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        // 진행 중 (스와이프 제거 없음: 진행 중 작업은 건드리지 않는다)
        if (currentItem != null) {
            item(key = "current_header") {
                SectionTitle(title = "진행 중", modifier = Modifier.animateItem())
            }
            item(key = "current_${currentItem.id}") {
                CurrentItemRow(item = currentItem, modifier = Modifier.animateItem())
            }
        }

        if (pendingItems.isNotEmpty()) {
            item(key = "pending_header") {
                SectionTitle(
                    title = "대기 ${pendingItems.size}",
                    modifier = Modifier.animateItem()
                )
            }
            itemsIndexed(
                items = pendingItems,
                key = { _, item -> "pending_${item.id}" }
            ) { index, item ->
                val isDragging = draggingItemIndex == index
                Column(
                    modifier = Modifier
                        .then(if (isDragging) Modifier.zIndex(1f) else Modifier.animateItem())
                ) {
                    SwipeToRemove(onRemove = { onRemove(item.id) }) {
                        PendingItemRow(
                            item = item,
                            isDragging = isDragging,
                            offsetY = if (isDragging) dragOffset else 0f,
                            onDragStart = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                draggingItemIndex = index
                            },
                            onDrag = { change ->
                                dragOffset += change
                                val from = draggingItemIndex
                                if (from < 0) return@PendingItemRow
                                val targetIndex = (from + (dragOffset / itemHeight).roundToInt())
                                    .coerceIn(0, pendingItems.size - 1)
                                if (targetIndex != from) {
                                    onReorder(from, targetIndex)
                                    dragOffset -= (targetIndex - from) * itemHeight
                                    draggingItemIndex = targetIndex
                                }
                            },
                            onDragEnd = {
                                draggingItemIndex = -1
                                dragOffset = 0f
                            }
                        )
                    }
                    if (index < pendingItems.lastIndex) RowDivider()
                }
            }
        }

        if (failedItems.isNotEmpty()) {
            item(key = "failed_header") {
                SectionTitle(title = "실패 ${failedItems.size}", modifier = Modifier.animateItem())
            }
            itemsIndexed(
                items = failedItems,
                key = { _, item -> "failed_${item.id}" }
            ) { index, item ->
                Column(modifier = Modifier.animateItem()) {
                    SwipeToRemove(onRemove = { onRemove(item.id) }) {
                        MediaRow(
                            title = item.title,
                            meta = item.errorMessage ?: "알 수 없는 오류",
                            modifier = Modifier.background(MaterialTheme.colorScheme.background),
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Pill(
                                        text = "실패",
                                        container = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                                        content = MaterialTheme.colorScheme.error
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    CircleIconButton(
                                        icon = AppIcons.Refresh,
                                        contentDescription = "다시 시도",
                                        onClick = { onRetry(item.id) }
                                    )
                                }
                            }
                        )
                    }
                    if (index < failedItems.lastIndex) RowDivider()
                }
            }
        }

        if (completedItems.isNotEmpty()) {
            item(key = "completed_header") {
                SectionTitle(
                    title = "완료 ${completedItems.size}",
                    actionLabel = "모두 지우기",
                    onAction = onClearCompleted,
                    modifier = Modifier.animateItem()
                )
            }
            itemsIndexed(
                items = completedItems,
                key = { _, item -> "completed_${item.id}" }
            ) { index, item ->
                Column(modifier = Modifier.animateItem()) {
                    SwipeToRemove(onRemove = { onRemove(item.id) }) {
                        MediaRow(
                            title = item.title,
                            meta = item.subtitle,
                            modifier = Modifier.background(MaterialTheme.colorScheme.background),
                            trailing = { Pill(text = "완료") }
                        )
                    }
                    if (index < completedItems.lastIndex) RowDivider()
                }
            }
        }
    }
}

@Composable
private fun CurrentItemRow(item: QueueItem, modifier: Modifier = Modifier) {
    val progress by animateFloatAsState(
        targetValue = item.progress.coerceIn(0f, 1f),
        animationSpec = tween(300, easing = ListenerEase),
        label = "queueProgress"
    )
    val stage = when (item.status) {
        TranscriptionQueueStatus.DOWNLOADING -> "다운로드 중"
        TranscriptionQueueStatus.TRANSCRIBING -> "전사 중"
        TranscriptionQueueStatus.PROCESSING -> "청크 만드는 중"
        else -> "처리 중"
    }
    MediaRow(
        title = item.title,
        overline = stage,
        meta = item.subtitle,
        progress = progress.coerceAtLeast(0.001f),
        modifier = modifier,
        trailing = {
            Pill(
                text = "진행 중 ${(progress * 100).toInt()}%",
                container = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                content = MaterialTheme.colorScheme.primary
            )
        }
    )
}

@Composable
private fun PendingItemRow(
    item: QueueItem,
    isDragging: Boolean,
    offsetY: Float,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit
) {
    val lift by animateFloatAsState(
        targetValue = if (isDragging) 1f else 0f,
        animationSpec = tween(ListenerAnimation.OUT_MS, easing = ListenerEase),
        label = "dragLift"
    )
    val bg by animateColorAsState(
        targetValue = if (isDragging) MaterialTheme.colorScheme.surfaceContainerHigh
        else MaterialTheme.colorScheme.background,
        animationSpec = tween(ListenerAnimation.OUT_MS, easing = ListenerEase),
        label = "dragBg"
    )
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)

    MediaRow(
        title = item.title,
        meta = item.subtitle,
        modifier = Modifier
            .graphicsLayer {
                translationY = offsetY
                val s = 1f + 0.02f * lift
                scaleX = s
                scaleY = s
            }
            .background(bg),
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill(text = "대기")
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .pointerInput(item.id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { currentOnDragStart() },
                                onDrag = { change, amount ->
                                    change.consume()
                                    currentOnDrag(amount.y)
                                },
                                onDragEnd = { currentOnDragEnd() },
                                onDragCancel = { currentOnDragEnd() }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = AppIcons.DragHandle,
                        contentDescription = "길게 눌러 끌어서 순서 변경",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    )
}

/** 끝에서 시작 방향으로 밀면 대기열에서 바로 뺀다 (사용자 데이터 삭제 아님). */
@Composable
private fun SwipeToRemove(
    onRemove: () -> Unit,
    content: @Composable () -> Unit
) {
    val currentOnRemove by rememberUpdatedState(onRemove)
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) {
                currentOnRemove()
                true
            } else {
                false
            }
        },
        positionalThreshold = { it * 0.35f }
    )
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            val active = state.targetValue == SwipeToDismissBoxValue.EndToStart
            val error = MaterialTheme.colorScheme.error
            val bg by animateColorAsState(
                targetValue = error.copy(alpha = if (active) 0.22f else 0.10f),
                animationSpec = tween(ListenerAnimation.OUT_MS, easing = ListenerEase),
                label = "removeBg"
            )
            val iconScale by animateFloatAsState(
                targetValue = if (active) 1f else 0.8f,
                animationSpec = tween(ListenerAnimation.OUT_MS, easing = ListenerEase),
                label = "removeIcon"
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bg)
                    .padding(end = 28.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                Icon(
                    imageVector = AppIcons.Delete,
                    contentDescription = "대기열에서 빼기",
                    tint = error,
                    modifier = Modifier
                        .size(24.dp)
                        .graphicsLayer {
                            scaleX = iconScale
                            scaleY = iconScale
                        }
                )
            }
        }
    ) {
        content()
    }
}
