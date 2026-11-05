package com.listener.presentation.playlist

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.listener.presentation.components.ListenerButton
import com.listener.presentation.components.ProgressLine
import com.listener.presentation.components.ScreenGutter
import com.listener.presentation.components.SubScreenBar
import com.listener.presentation.theme.AppIcons
import com.listener.presentation.theme.artworkTone
import kotlinx.coroutines.launch

/** 상세 화면 행 하나에 필요한 표시값. */
internal data class CollectionItemView(
    val title: String,
    val meta: String?,
    val artworkUrl: String?,
    val progress: Float,
    val isCurrent: Boolean,
    val isCompleted: Boolean
)

/**
 * 플레이리스트/폴더 상세 공용 화면.
 * - 아트워크 톤의 평평한 색 면이 상단 바와 헤더 뒤에 깔린다 (그라데이션 없음).
 * - 큰 제목이 바 뒤로 사라지면 바에 제목이 나타난다.
 * - 항목: 스와이프로 빼기(확인 후), 길게 눌러 메뉴, 손잡이로 드래그 재정렬.
 *   재정렬은 화면에서만 미리 옮기고, 손을 놓을 때 [onReorder](원래 위치, 새 위치)를 한 번 호출한다.
 */
@Composable
internal fun <T> CollectionDetailLayout(
    name: String,
    meta: String,
    progress: Float,
    artworkUrls: List<String?>,
    items: List<T>,
    key: (T) -> Long,
    view: (T) -> CollectionItemView,
    primaryLabel: String?,
    onPrimary: () -> Unit,
    onBack: () -> Unit,
    menuItems: List<RowMenuItem>,
    pendingRemoveKeys: Set<Long>,
    onItemClick: (T) -> Unit,
    itemMenu: (T) -> List<RowMenuItem>,
    onRequestRemove: (T) -> Unit,
    onReorder: (from: Int, to: Int) -> Unit,
    headerActions: @Composable RowScope.() -> Unit = {},
    emptyContent: @Composable () -> Unit = {}
) {
    val listState = rememberLazyListState()
    val tone = artworkTone(artworkUrls.firstOrNull { it != null })
    val scope = rememberCoroutineScope()

    // ----- 드래그 재정렬 상태 -----
    var localItems by remember { mutableStateOf(items) }
    var draggingKey by remember { mutableStateOf<Long?>(null) }
    var isSettling by remember { mutableStateOf(false) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var dragFrom by remember { mutableIntStateOf(-1) }
    LaunchedEffect(items, draggingKey) {
        if (draggingKey == null) localItems = items
    }

    // ----- 스크롤에 따른 바 제목 -----
    var titleBottom by remember { mutableFloatStateOf(Float.MAX_VALUE) }
    var barBottom by remember { mutableFloatStateOf(0f) }
    val showTitle by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || titleBottom < barBottom }
    }

    fun handleDrag(dy: Float) {
        val k = draggingKey ?: return
        if (isSettling) return
        dragOffset += dy
        val idx = localItems.indexOfFirst { key(it) == k }
        if (idx < 0) return
        val visible = listState.layoutInfo.visibleItemsInfo
        if (dragOffset > 0 && idx < localItems.lastIndex) {
            val nextKey = key(localItems[idx + 1])
            val h = visible.firstOrNull { it.key == nextKey }?.size ?: return
            if (dragOffset > h / 2f) {
                localItems = localItems.toMutableList().apply { add(idx + 1, removeAt(idx)) }
                dragOffset -= h
            }
        } else if (dragOffset < 0 && idx > 0) {
            val prevKey = key(localItems[idx - 1])
            val h = visible.firstOrNull { it.key == prevKey }?.size ?: return
            if (-dragOffset > h / 2f) {
                localItems = localItems.toMutableList().apply { add(idx - 1, removeAt(idx)) }
                dragOffset += h
            }
        }
    }

    fun endDrag() {
        val k = draggingKey ?: return
        if (isSettling) return
        val to = localItems.indexOfFirst { key(it) == k }
        if (dragFrom >= 0 && to >= 0 && to != dragFrom) onReorder(dragFrom, to)
        isSettling = true
        scope.launch {
            animate(dragOffset, 0f, animationSpec = rowTween()) { v, _ -> dragOffset = v }
            draggingKey = null
            isSettling = false
            dragFrom = -1
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            item(key = "header") {
                CollectionHeader(
                    tone = tone,
                    name = name,
                    meta = meta,
                    progress = progress,
                    artworkUrls = artworkUrls,
                    primaryLabel = primaryLabel,
                    onPrimary = onPrimary,
                    actions = headerActions,
                    onTitlePositioned = { titleBottom = it }
                )
            }

            if (localItems.isEmpty()) {
                item(key = "empty") { emptyContent() }
            }

            itemsIndexed(localItems, key = { _, item -> key(item) }) { index, item ->
                val itemKey = key(item)
                val isDragging = draggingKey == itemKey
                val v = view(item)
                val lift by animateFloatAsState(
                    targetValue = if (isDragging && !isSettling) 1f else 0f,
                    animationSpec = rowTween(),
                    label = "lift"
                )
                SwipeToDeleteBox(
                    pendingDelete = itemKey in pendingRemoveKeys,
                    onRequestDelete = { onRequestRemove(item) },
                    enabled = draggingKey == null,
                    modifier = Modifier
                        .zIndex(if (isDragging) 1f else 0f)
                        .animateItem(
                            fadeInSpec = rowTween(),
                            placementSpec = if (isDragging) null else rowTween(),
                            fadeOutSpec = rowTween()
                        )
                        .graphicsLayer {
                            translationY = if (isDragging) dragOffset else 0f
                            val scale = 1f + 0.02f * lift
                            scaleX = scale
                            scaleY = scale
                        }
                ) {
                    var showMenu by remember { mutableStateOf(false) }
                    Box {
                        CollectionItemRow(
                            index = index,
                            title = v.title,
                            meta = v.meta,
                            artworkUrl = v.artworkUrl,
                            progress = v.progress,
                            isCurrent = v.isCurrent,
                            isCompleted = v.isCompleted,
                            isDragging = isDragging,
                            onClick = { onItemClick(item) },
                            onLongClick = { showMenu = true },
                            onDragStart = {
                                if (draggingKey == null) {
                                    draggingKey = itemKey
                                    dragOffset = 0f
                                    dragFrom = localItems.indexOfFirst { key(it) == itemKey }
                                }
                            },
                            onDrag = { dy -> if (draggingKey == itemKey) handleDrag(dy) },
                            onDragEnd = { if (draggingKey == itemKey) endDrag() }
                        )
                        RowMenu(
                            expanded = showMenu,
                            onDismiss = { showMenu = false },
                            items = itemMenu(item),
                            modifier = Modifier.align(Alignment.BottomEnd)
                        )
                    }
                }
            }

            item(key = "bottom") { Spacer(modifier = Modifier.height(100.dp)) }
        }

        // 상단 바: 헤더와 같은 톤, 제목은 큰 제목이 가려진 뒤에만.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(tone)
                .onGloballyPositioned { barBottom = it.positionInRoot().y + it.size.height }
        ) {
            var showMenu by remember { mutableStateOf(false) }
            SubScreenBar(
                onBack = onBack,
                title = name,
                showTitle = showTitle,
                actions = {
                    if (menuItems.isNotEmpty()) {
                        Box {
                            IconButton(onClick = { showMenu = true }) {
                                Icon(AppIcons.MoreVert, contentDescription = "더보기")
                            }
                            RowMenu(
                                expanded = showMenu,
                                onDismiss = { showMenu = false },
                                items = menuItems
                            )
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun CollectionHeader(
    tone: Color,
    name: String,
    meta: String,
    progress: Float,
    artworkUrls: List<String?>,
    primaryLabel: String?,
    onPrimary: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    onTitlePositioned: (Float) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(tone)
            .statusBarsPadding()
            .padding(top = 56.dp + 8.dp, bottom = 24.dp, start = ScreenGutter, end = ScreenGutter)
    ) {
        CollectionArtwork(urls = artworkUrls, size = 120)
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.headlineMedium,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.onGloballyPositioned {
                onTitlePositioned(it.positionInRoot().y + it.size.height)
            }
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = meta,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (progress > 0f) {
            Spacer(modifier = Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProgressLine(progress = progress, modifier = Modifier.weight(1f))
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = "${(progress * 100).toInt()}% 완료",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (primaryLabel != null) {
            Spacer(modifier = Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ListenerButton(
                    text = primaryLabel,
                    onClick = onPrimary,
                    icon = AppIcons.PlayArrow,
                    modifier = Modifier.weight(1f)
                )
                actions()
            }
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 12.dp),
                content = actions
            )
        }
    }
}

/** 헤더 오른쪽 보조 원형 버튼 사이 간격용. */
internal val HeaderActionGap = 12.dp
