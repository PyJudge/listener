package com.listener.presentation.player

import androidx.compose.animation.core.animate
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.coroutineScope
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import com.listener.presentation.theme.ListenerEase
import com.listener.presentation.theme.artworkTone
import kotlinx.coroutines.launch
import com.listener.presentation.theme.AppIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.listener.domain.model.LearningSettings
import com.listener.domain.model.LearningState
import com.listener.domain.model.PlaybackState
import com.listener.presentation.theme.ListenerTheme
import com.listener.presentation.theme.pressFeedback
import com.listener.presentation.components.Artwork
import com.listener.presentation.components.ProgressLine

@Composable
fun MiniPlayer(
    state: PlaybackState,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val currentOnExpand by rememberUpdatedState(onExpand)
    val currentOnNext by rememberUpdatedState(onNext)
    val currentOnPrevious by rememberUpdatedState(onPrevious)
    suspend fun settle() = coroutineScope {
        launch { animate(dragX, 0f, animationSpec = tween(240, easing = ListenerEase)) { v, _ -> dragX = v } }
        launch { animate(dragY, 0f, animationSpec = tween(240, easing = ListenerEase)) { v, _ -> dragY = v } }
    }
    val swipeThreshold = with(LocalDensity.current) { 64.dp.toPx() }

    // 바 위에 떠 있는 둥근 패널: 아트워크, 제목, 청크 카운터, 라임 재생 버튼, 하단 진행선
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    translationX = dragX
                    translationY = dragY
                    alpha = 1f - (kotlin.math.abs(dragX) / (size.width * 1.5f)).coerceIn(0f, 0.5f)
                }
                .pointerInput(Unit) {
                    // 위로 밀면 펼치기, 옆으로 밀면 이전/다음 청크. 첫 움직임으로 축을 정하고 끝까지 유지한다.
                    var horizontal: Boolean? = null
                    detectDragGestures(
                        onDragStart = { horizontal = null },
                        onDragEnd = {
                            when {
                                horizontal == false && dragY < -swipeThreshold -> currentOnExpand()
                                horizontal == true && dragX < -swipeThreshold -> {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    currentOnNext()
                                }
                                horizontal == true && dragX > swipeThreshold -> {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    currentOnPrevious()
                                }
                            }
                            scope.launch { settle() }
                        },
                        onDragCancel = { scope.launch { settle() } },
                        onDrag = { change, amount ->
                            change.consume()
                            if (horizontal == null) horizontal = kotlin.math.abs(amount.x) > kotlin.math.abs(amount.y)
                            if (horizontal == true) {
                                dragX += amount.x * 0.6f
                            } else {
                                dragY = (dragY + amount.y * 0.5f).coerceAtMost(0f)
                            }
                        }
                    )
                }
                .pressFeedback(interactionSource)
                .clip(MaterialTheme.shapes.medium)
                .background(artworkTone(state.artworkUrl, base = MaterialTheme.colorScheme.surfaceContainerHighest, darkAmount = 0.3f, lightAmount = 0.2f))
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onExpand
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Artwork(imageUrl = state.artworkUrl, size = 44)

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.title.ifEmpty { "콘텐츠 없음" },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (state.totalChunks > 0) {
                            "${state.currentChunkIndex + 1} / ${state.totalChunks}" +
                                if (state.subtitle.isNotEmpty()) " · ${state.subtitle}" else ""
                        } else {
                            state.subtitle.ifEmpty { "재생할 항목을 골라 주십시오" }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = onPrevious,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.SkipPrevious,
                        contentDescription = "이전 청크"
                    )
                }

                IconButton(
                    onClick = onPlayPause,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                ) {
                    Icon(
                        imageVector = if (state.isPlaying) AppIcons.Pause else AppIcons.PlayArrow,
                        contentDescription = if (state.isPlaying) "일시정지" else "재생",
                        tint = MaterialTheme.colorScheme.onPrimary
                    )
                }

                IconButton(
                    onClick = onNext,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.SkipNext,
                        contentDescription = "다음 청크"
                    )
                }
            }

            ProgressLine(
                progress = state.progress,
                modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 8.dp)
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun MiniPlayerPreview() {
    ListenerTheme {
        MiniPlayer(
            state = PlaybackState(
                sourceId = "test",
                title = "Episode 42: Understanding Reactive Programming",
                subtitle = "Tech Talks Podcast",
                currentChunkIndex = 15,
                totalChunks = 42,
                isPlaying = true,
                learningState = LearningState.Playing,
                settings = LearningSettings()
            ),
            onPlayPause = {},
            onNext = {},
            onPrevious = {},
            onExpand = {}
        )
    }
}
