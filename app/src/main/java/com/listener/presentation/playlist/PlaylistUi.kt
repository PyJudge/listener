package com.listener.presentation.playlist

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.listener.presentation.components.Artwork
import com.listener.presentation.components.ProgressLine
import com.listener.presentation.components.ScreenGutter
import com.listener.presentation.theme.AppIcons
import com.listener.presentation.theme.ListenerAnimation
import com.listener.presentation.theme.ListenerEase
import com.listener.presentation.theme.pressFeedback

// ===== 플레이리스트/폴더 화면 공용 부품 =====

internal val RowMotionMs = 220

/** 컬렉션(플레이리스트·폴더) 타일: 서로 다른 아트워크가 4개 이상이면 2x2 모자이크, 아니면 첫 아트워크 한 장. */
@Composable
internal fun CollectionArtwork(
    urls: List<String?>,
    size: Int,
    modifier: Modifier = Modifier
) {
    val distinct = remember(urls) { urls.filterNotNull().distinct() }
    if (distinct.size < 4) {
        Artwork(imageUrl = distinct.firstOrNull(), size = size, modifier = modifier)
        return
    }
    Column(
        modifier = modifier
            .size(size.dp)
            .clip(RoundedCornerShape((size / 5).dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
    ) {
        for (row in 0 until 2) {
            Row(modifier = Modifier.weight(1f)) {
                for (col in 0 until 2) {
                    AsyncImage(
                        model = distinct[row * 2 + col],
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                    )
                }
            }
        }
    }
}

/**
 * 끝→시작 방향으로 밀면 붉은 바탕과 휴지통이 드러난다. 손을 떼도 바로 지우지 않고 [onRequestDelete]로
 * 확인 대화상자를 띄운다. [pendingDelete]가 다시 false가 되면(취소) 행을 제자리로 돌린다.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SwipeToDeleteBox(
    pendingDelete: Boolean,
    onRequestDelete: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val state = rememberSwipeToDismissBoxState()
    var requested by remember { mutableStateOf(false) }
    val currentOnRequest by rememberUpdatedState(onRequestDelete)

    LaunchedEffect(state.currentValue, pendingDelete) {
        val swiped = state.currentValue == SwipeToDismissBoxValue.EndToStart
        when {
            swiped && !requested -> {
                requested = true
                currentOnRequest()
            }
            swiped && requested && !pendingDelete -> {
                state.reset()
                requested = false
            }
        }
    }

    // 임계점을 넘는 순간 가벼운 진동
    val armed = state.targetValue == SwipeToDismissBoxValue.EndToStart
    LaunchedEffect(armed) {
        if (armed && !requested) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    SwipeToDismissBox(
        state = state,
        modifier = modifier,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = enabled,
        backgroundContent = {
            val iconScale by animateFloatAsState(
                targetValue = if (armed) 1f else 0.8f,
                animationSpec = tween(ListenerAnimation.OUT_MS, easing = ListenerEase),
                label = "swipeIcon"
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .padding(end = ScreenGutter + 4.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                Icon(
                    imageVector = AppIcons.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .size(22.dp)
                        .graphicsLayer {
                            scaleX = iconScale
                            scaleY = iconScale
                        }
                )
            }
        },
        content = content
    )
}

/** 플레이리스트/폴더 목록의 한 행: 모자이크 타일, 이름, "N개 · M분", 진행선. 길게 누르면 메뉴. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CollectionRow(
    name: String,
    meta: String,
    artworkUrls: List<String?>,
    progress: Float,
    onClick: () -> Unit,
    menuItems: List<RowMenuItem>,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    var showMenu by remember { mutableStateOf(false) }

    Box(modifier = modifier.background(MaterialTheme.colorScheme.background)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = onClick,
                    onLongClick = if (menuItems.isEmpty()) null else {
                        {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            showMenu = true
                        }
                    }
                )
                .pressFeedback(interaction)
                .heightIn(min = 72.dp)
                .padding(horizontal = ScreenGutter, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CollectionArtwork(urls = artworkUrls, size = 60)
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                if (progress > 0f) {
                    Spacer(modifier = Modifier.height(8.dp))
                    ProgressLine(progress = progress)
                }
            }
        }
        RowMenu(
            expanded = showMenu,
            onDismiss = { showMenu = false },
            items = menuItems,
            modifier = Modifier.align(Alignment.BottomEnd)
        )
    }
}

internal data class RowMenuItem(
    val label: String,
    val icon: ImageVector,
    val destructive: Boolean = false,
    val onClick: () -> Unit
)

/** 길게 누르기/더보기 메뉴: surfaceContainer 바탕, extraLarge 모서리. */
@Composable
internal fun RowMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    items: List<RowMenuItem>,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier) {
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismiss,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            shape = MaterialTheme.shapes.extraLarge,
            shadowElevation = 0.dp,
            tonalElevation = 0.dp
        ) {
            items.forEach { item ->
                val color = if (item.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                DropdownMenuItem(
                    text = { Text(item.label, style = MaterialTheme.typography.bodyLarge, color = color) },
                    onClick = {
                        onDismiss()
                        item.onClick()
                    },
                    leadingIcon = { Icon(item.icon, contentDescription = null, tint = color) },
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }
    }
}

/**
 * 플레이리스트/폴더 안의 항목 행. 상자 없는 평평한 행: 순번(또는 지금 학습 중 표시), 아트워크, 제목, 메타,
 * 진행선, 끝에 드래그 손잡이. 드래그 중에는 살짝 떠오른다(1.02배, surfaceContainerHighest, 그림자 없음).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CollectionItemRow(
    index: Int,
    title: String,
    meta: String?,
    artworkUrl: String?,
    progress: Float,
    isCurrent: Boolean,
    isCompleted: Boolean,
    isDragging: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val lift by animateFloatAsState(
        targetValue = if (isDragging) 1f else 0f,
        animationSpec = tween(RowMotionMs, easing = ListenerEase),
        label = "lift"
    )
    val background = if (isDragging || lift > 0f) {
        MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = lift)
            .compositeOver(MaterialTheme.colorScheme.background)
    } else {
        MaterialTheme.colorScheme.background
    }
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(background)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                }
            )
            .pressFeedback(interaction)
            .padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 순번 / 지금 학습 중 / 완료
        Box(modifier = Modifier.width(28.dp), contentAlignment = Alignment.Center) {
            when {
                isCurrent -> Icon(
                    imageVector = AppIcons.GraphicEq,
                    contentDescription = "진행 중",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                isCompleted -> Icon(
                    imageVector = AppIcons.Check,
                    contentDescription = "완료",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
                else -> Text(
                    text = "${index + 1}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Box {
            Artwork(imageUrl = artworkUrl, size = 56)
            if (isCurrent) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = if (isCompleted && !isCurrent) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (meta != null) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (progress > 0f && !isCompleted) {
                Spacer(modifier = Modifier.height(8.dp))
                ProgressLine(progress = progress)
            }
        }
        // 드래그 손잡이: 누르고 바로 위아래로 끌면 순서가 바뀐다.
        Box(
            modifier = Modifier
                .size(48.dp)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            currentOnDragStart()
                        },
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
                contentDescription = "드래그해서 순서 바꾸기",
                tint = if (isDragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** 이름 입력 대화상자 (만들기/이름 바꾸기 공용). */
@Composable
internal fun NameDialog(
    title: String,
    label: String,
    confirmLabel: String,
    initialName: String = "",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(label) },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name.trim()) }, enabled = name.isNotBlank()) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("취소") }
        }
    )
}

/** 지우기/빼기 확인 대화상자. */
@Composable
internal fun ConfirmDestructiveDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("취소") }
        }
    )
}

/** "N개 · M분" 메타 줄. 길이를 모르면 개수만. */
internal fun collectionMeta(itemCount: Int, totalDurationMs: Long): String =
    if (totalDurationMs > 0) "${itemCount}개 · ${formatPlaylistDuration(totalDurationMs)}" else "${itemCount}개"

internal fun formatPlaylistDuration(ms: Long): String {
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    return when {
        hours > 0 -> "${hours}시간 ${minutes}분"
        minutes > 0 -> "${minutes}분"
        else -> "1분 미만"
    }
}

/** 리스트 행 애니메이션 공통값. */
internal fun <T> rowTween() = tween<T>(RowMotionMs, easing = ListenerEase)
