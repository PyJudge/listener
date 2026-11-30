package com.listener.presentation.player

import com.listener.presentation.components.Artwork
import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.rememberCoroutineScope
import com.listener.presentation.theme.ListenerEase
import com.listener.presentation.theme.artworkTone
import kotlinx.coroutines.launch
import com.listener.presentation.theme.AppIcons
import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.listener.domain.model.Chunk
import com.listener.domain.model.LearningSettings
import com.listener.domain.model.LearningState
import com.listener.domain.model.PlayMode
import com.listener.presentation.theme.Accent
import com.listener.presentation.theme.AccentDim
import com.listener.presentation.theme.AccentInk
import com.listener.presentation.theme.Ground
import com.listener.presentation.theme.Hairline
import com.listener.presentation.theme.Ink
import com.listener.presentation.theme.InkFaint
import com.listener.presentation.theme.InkMuted
import com.listener.presentation.theme.ListenerTheme
import com.listener.presentation.theme.PlayerTypography
import com.listener.presentation.theme.RecordRed
import com.listener.presentation.theme.SurfaceBase
import com.listener.presentation.theme.SurfaceHighest
import com.listener.presentation.theme.pressFeedback
import kotlin.math.roundToInt

// 색상 별칭 (테마 색상 사용)
private val AccentColor: Color @Composable get() = Accent

@Composable
fun FullScreenPlayerScreen(
    sourceId: String = "",
    openPlaylistId: Long? = null,
    autoPlay: Boolean = false,
    onNavigateBack: () -> Unit = {},
    onNavigateToTranscription: (String) -> Unit = {},
    onOpenSource: (PlayerViewModel.SourceDestination) -> Unit = {},
    // 미니 플레이어와 같은 Activity 범위 인스턴스를 써야 플레이리스트/재생 상태가 화면을 닫아도 유지됨
    viewModel: PlayerViewModel = hiltViewModel(LocalContext.current.findActivity())
) {
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val chunks by viewModel.chunks.collectAsStateWithLifecycle()
    val playlistId by viewModel.playlistId.collectAsStateWithLifecycle()
    val playlistItems by viewModel.playlistItems.collectAsStateWithLifecycle()
    val currentPlaylistItemIndex by viewModel.currentPlaylistItemIndex.collectAsStateWithLifecycle()
    val navigationEvent by viewModel.navigationEvent.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val audioRestore by viewModel.audioRestore.collectAsStateWithLifecycle()
    val appSettings by viewModel.appSettings.collectAsStateWithLifecycle(initialValue = com.listener.data.repository.AppSettings())

    // BUG-C3 Fix: Context for Toast
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 화면 회전 등으로 다시 그려질 때 다시 열면, 플레이리스트에서 넘어간 다음 항목이 처음 항목으로 되돌아감
    // → 이 화면(내비게이션 항목)마다 한 번만 연다
    // 단, 백그라운드에서 프로세스가 종료됐다 복원되면 ViewModel이 새로 만들어져 아무것도 로드되지 않았으므로 다시 연다
    var openedBy by rememberSaveable(sourceId, openPlaylistId) { mutableStateOf<String?>(null) }
    LaunchedEffect(sourceId, openPlaylistId) {
        if (sourceId.isNotEmpty() && openedBy != viewModel.instanceKey) {
            openedBy = viewModel.instanceKey
            if (openPlaylistId != null) {
                viewModel.openFromPlaylist(openPlaylistId, sourceId, autoPlay)
            } else {
                viewModel.openSingle(sourceId, autoPlay)
            }
        }
    }

    // D2: 전사 미완료 시 TranscriptionScreen으로 이동
    LaunchedEffect(navigationEvent) {
        when (val event = navigationEvent) {
            is PlayerNavigationEvent.NavigateToTranscription -> {
                viewModel.consumeNavigationEvent()
                onNavigateToTranscription(event.sourceId)
            }
            PlayerNavigationEvent.None -> { /* no-op */ }
        }
    }

    // Permission launcher for RECORD_AUDIO
    // BUG-C3 Fix: 권한 거부 시 사용자에게 피드백 제공
    val recordPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            viewModel.onRecordPermissionGranted()
        } else {
            // BUG-C3 Fix: 권한 거부 시 토스트 표시하고 LR 모드 유지
            Toast.makeText(
                context,
                "녹음 권한이 없어 L/R 모드로 듣습니다",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    var isBlindMode by remember { mutableStateOf(false) }
    var peekingChunkIndex by remember { mutableStateOf<Int?>(null) }
    val listState = rememberLazyListState()

    // A4: 오디오 에러 발생 시 토스트 표시
    LaunchedEffect(playbackState.error) {
        playbackState.error?.let { error ->
            Toast.makeText(context, error, Toast.LENGTH_LONG).show()
        }
    }

    LaunchedEffect(uiState.error) {
        uiState.error?.let { error ->
            Toast.makeText(context, error, Toast.LENGTH_LONG).show()
            viewModel.clearError()
        }
    }

    LaunchedEffect(uiState.info) {
        uiState.info?.let { info ->
            Toast.makeText(context, info, Toast.LENGTH_SHORT).show()
            viewModel.clearInfo()
        }
    }

    // Auto-scroll to current chunk (청크 변경, 일시정지, 또는 숨김 모드 전환 시)
    // 화면이 막 열릴 때는 애니메이션 없이 바로 그 자리로 (올라오는 동안 스크롤까지 움직이면 버벅임)
    var scrolledOnce by remember { mutableStateOf(false) }
    LaunchedEffect(playbackState.currentChunkIndex, playbackState.isPlaying, isBlindMode) {
        if (chunks.isNotEmpty() && playbackState.currentChunkIndex >= 0) {
            val layoutInfo = listState.layoutInfo
            val viewportHeight = layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset
            val targetOffset = -(viewportHeight / 3)
            if (scrolledOnce) {
                listState.animateScrollToItem(index = playbackState.currentChunkIndex, scrollOffset = targetOffset)
            } else {
                listState.scrollToItem(index = playbackState.currentChunkIndex, scrollOffset = targetOffset)
                scrolledOnce = true
            }
        }
    }

    LaunchedEffect(isBlindMode, playbackState.currentChunkIndex) {
        peekingChunkIndex = null
    }

    // 아트워크 색을 깐 바탕. 위쪽을 아래로 끌어내리면 닫힌다.
    val tone = artworkTone(playbackState.artworkUrl)
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val dismissThreshold = with(LocalDensity.current) { 140.dp.toPx() }
    val dismissDrag = rememberDraggableState { delta ->
        dragOffset = (dragOffset + delta).coerceAtLeast(0f)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .offset { IntOffset(0, dragOffset.roundToInt()) }
            .clip(RoundedCornerShape(if (dragOffset > 0f) 28.dp else 0.dp))
            .background(tone)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // 끌어내리기 손잡이 + 머리글 영역이 닫기 제스처를 받는다
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .draggable(
                        state = dismissDrag,
                        orientation = Orientation.Vertical,
                        onDragStopped = { velocity ->
                            if (dragOffset > dismissThreshold || velocity > 2200f) {
                                onNavigateBack()
                            } else {
                                animate(dragOffset, 0f, animationSpec = tween(240, easing = ListenerEase)) { v, _ -> dragOffset = v }
                            }
                        }
                    )
            ) {
                Column {
                    Box(
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .size(width = 36.dp, height = 4.dp)
                            .clip(CircleShape)
                            .background(Ink.copy(alpha = 0.25f))
                            .align(Alignment.CenterHorizontally)
                    )
            ModernHeader(
                // 준비 중인 항목이 있으면 그 제목 (소리는 아직 이전 항목이 멈춘 채)
                title = uiState.preparing?.title ?: playbackState.title,
                artworkUrl = if (uiState.preparing != null) null else playbackState.artworkUrl,
                subtitle = when {
                    uiState.preparing?.error != null -> "재생할 수 없음"
                    uiState.preparing != null -> "준비 중"
                    else -> playbackState.subtitle
                },
                currentChunk = if (uiState.preparing != null) 0 else playbackState.currentChunkIndex + 1,
                totalChunks = if (uiState.preparing != null) 0 else playbackState.totalChunks,
                isBlindMode = isBlindMode,
                onBlindModeToggle = { isBlindMode = !isBlindMode },
                onNavigateBack = onNavigateBack,
                onTitleClick = {
                    scope.launch { viewModel.currentSourceDestination()?.let(onOpenSource) }
                }
            )
                }
            }

            // Transcript Area
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            var totalDrag = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { totalDrag = 0f },
                                onDragEnd = {
                                    when {
                                        totalDrag < -80 -> viewModel.nextChunk()
                                        totalDrag > 80 -> viewModel.previousChunk()
                                    }
                                },
                                onHorizontalDrag = { _, dragAmount ->
                                    totalDrag += dragAmount
                                }
                            )
                        }
                ) {
                    itemsIndexed(
                        items = chunks,
                        key = { _, chunk -> chunk.orderIndex }
                    ) { index, chunk ->
                        ModernChunkItem(
                            chunk = chunk,
                            index = index + 1,
                            isCurrent = index == playbackState.currentChunkIndex,
                            isBlindMode = isBlindMode,
                            isPeeking = peekingChunkIndex == index,
                            hasRecording = viewModel.hasRecording(index),
                            fontSize = appSettings.chunkFontSize,
                            onTap = { viewModel.jumpToChunk(index) },
                            onPeekStart = { peekingChunkIndex = index },
                            onPeekEnd = { peekingChunkIndex = null },
                            onPlayRecording = { viewModel.playRecording(index) }
                        )
                    }
                }

                // 아직 전사 안 된 항목: 여기서 준비한 뒤 바로 재생
                uiState.preparing?.let { prep ->
                    PreparingPanel(
                        preparing = prep,
                        background = tone,
                        onRetry = { viewModel.retryPreparing() },
                        onDismiss = { viewModel.dismissPreparing() }
                    )
                }

                // Gradient overlays
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(tone, Color.Transparent)
                            )
                        )
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, tone)
                            )
                        )
                )
            }

            // 오디오를 다시 받는 중이면 진행률 표시 (팟캐스트는 수백 MB라 몇 분 걸릴 수 있음)
            audioRestore?.let { restore ->
                Text(
                    text = "'${restore.title}' " + (restore.fraction?.let { "오디오를 다시 받는 중 ${(it * 100).toInt()}%" }
                        ?: "오디오를 다시 준비하는 중…"),
                    style = MaterialTheme.typography.labelMedium,
                    color = AccentColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                )
            }

            // Modern Seek Bar
            ModernSeekBar(
                currentIndex = playbackState.currentChunkIndex,
                totalCount = playbackState.totalChunks,
                onSeek = { viewModel.jumpToChunk(it) },
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
            )

            // State indicator
            ModernStateIndicator(
                state = playbackState.learningState,
                modifier = Modifier.padding(vertical = 4.dp)
            )

            // Controls
            ModernControls(
                isPlaying = playbackState.isPlaying,
                hasPlaylist = playlistId != null,
                hasPreviousItem = currentPlaylistItemIndex > 0,
                hasNextItem = currentPlaylistItemIndex < playlistItems.size - 1,
                onPlayPause = { viewModel.togglePlayPause() },
                onPrevious = { viewModel.previousChunk() },
                onNext = { viewModel.nextChunk() },
                onPreviousItem = { viewModel.previousPlaylistItem() },
                onNextItem = { viewModel.nextPlaylistItem() }
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Settings bar
            ModernSettingsBar(
                settings = playbackState.settings,
                onRepeatChange = { viewModel.setRepeatCount(it) },
                onGapRatioChange = { viewModel.setGapRatio(it) },
                onPlayModeToggle = {
                    val nextMode = viewModel.getNextPlayMode()
                    if (nextMode == PlayMode.LRLR && !viewModel.hasRecordPermission()) {
                        recordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    } else {
                        viewModel.togglePlayMode()
                    }
                }
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ModernHeader(
    title: String,
    artworkUrl: String?,
    subtitle: String,
    currentChunk: Int,
    totalChunks: Int,
    isBlindMode: Boolean,
    onBlindModeToggle: () -> Unit,
    onNavigateBack: () -> Unit,
    onTitleClick: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onNavigateBack) {
                Icon(
                    AppIcons.KeyboardArrowDown,
                    contentDescription = "닫기",
                    tint = Ink,
                    modifier = Modifier.size(30.dp)
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            // 가림 모드: 켜지면 라임 알약
            val blindBg by animateColorAsState(
                targetValue = if (isBlindMode) AccentColor else Color.Transparent,
                animationSpec = tween(200),
                label = "blindBg"
            )
            val blindFg = if (isBlindMode) AccentInk else Ink
            Row(
                modifier = Modifier
                    .padding(end = 8.dp)
                    .clip(CircleShape)
                    .background(blindBg)
                    .border(1.dp, if (isBlindMode) Color.Transparent else Hairline, CircleShape)
                    .clickable(onClick = onBlindModeToggle)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (isBlindMode) AppIcons.VisibilityOff else AppIcons.Visibility,
                    contentDescription = "원문 가리기 전환",
                    tint = blindFg,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isBlindMode) "가림" else "원문",
                    style = PlayerTypography.label,
                    color = blindFg
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            // 큰 청크 카운터 (청크가 없으면 "–")
            Text(
                text = if (totalChunks == 0) "–" else "$currentChunk",
                style = PlayerTypography.counter,
                color = Ink
            )
            Text(
                text = if (totalChunks == 0) "" else " / $totalChunks",
                style = PlayerTypography.counterTotal,
                color = InkFaint,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 누르면 이 에피소드가 있는 팟캐스트 화면(또는 미디어 탭)으로
        Row(
            modifier = Modifier
                .padding(horizontal = 8.dp)
                .clip(MaterialTheme.shapes.medium)
                .clickable(onClick = onTitleClick),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Artwork(imageUrl = artworkUrl, size = 52)
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title.ifEmpty { "재생 중인 항목 없음" },
                    style = MaterialTheme.typography.titleMedium,
                    color = Ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle.ifEmpty { "들을 항목을 고르면 여기에 나타납니다" },
                    style = MaterialTheme.typography.bodySmall,
                    color = InkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ModernChunkItem(
    chunk: Chunk,
    index: Int,
    isCurrent: Boolean,
    isBlindMode: Boolean,
    isPeeking: Boolean,
    hasRecording: Boolean,
    fontSize: Int = 16,
    onTap: () -> Unit,
    onPeekStart: () -> Unit,
    onPeekEnd: () -> Unit,
    onPlayRecording: () -> Unit
) {
    val alpha by animateFloatAsState(
        targetValue = if (isCurrent) 1f else 0.42f,
        animationSpec = tween(200),
        label = "alpha"
    )

    val backgroundColor by animateColorAsState(
        targetValue = if (isCurrent) Ink.copy(alpha = 0.07f) else Color.Transparent,
        animationSpec = tween(200),
        label = "bg"
    )

    val barColor by animateColorAsState(
        targetValue = if (isCurrent) AccentColor else Color.Transparent,
        animationSpec = tween(200),
        label = "bar"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(backgroundColor)
            .drawBehind {
                // 현재 청크: 왼쪽 라임 막대
                drawRoundRect(
                    color = barColor,
                    topLeft = androidx.compose.ui.geometry.Offset(0f, 14.dp.toPx()),
                    size = androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height - 28.dp.toPx()),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx())
                )
            }
            .clickable(onClick = onTap)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Index
            Text(
                text = "$index".padStart(2, '0'),
                style = PlayerTypography.chunkIndex,
                color = if (isCurrent) AccentColor else InkFaint,
                modifier = Modifier
                    .width(24.dp)
                    .padding(top = ((fontSize + 8 - 16) / 2).coerceAtLeast(0).dp)
            )

            // Content
            Column(
                modifier = Modifier
                    .weight(1f)
                    .alpha(alpha)
            ) {
                if (isBlindMode && !isPeeking) {
                    Text(
                        text = formatTimeRange(chunk.startMs, chunk.endMs),
                        style = PlayerTypography.label,
                        color = InkMuted
                    )
                } else {
                    Text(
                        text = chunk.displayText,
                        fontSize = fontSize.sp,
                        fontFamily = MaterialTheme.typography.bodyLarge.fontFamily,
                        fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal,
                        color = Ink,
                        lineHeight = (fontSize + 9).sp
                    )
                }
            }

            // Actions
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (hasRecording) {
                    IconButton(
                        onClick = onPlayRecording,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            AppIcons.VolumeUp,
                            contentDescription = "녹음 재생",
                            tint = AccentColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                if (isBlindMode) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(if (isPeeking) AccentDim else Color.Transparent)
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onPress = {
                                        onPeekStart()
                                        tryAwaitRelease()
                                        onPeekEnd()
                                    }
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            AppIcons.Visibility,
                            contentDescription = "잠깐 보기",
                            tint = if (isPeeking) AccentColor else InkFaint,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModernSeekBar(
    currentIndex: Int,
    totalCount: Int,
    onSeek: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (totalCount <= 0) return

    val density = LocalDensity.current
    var isDragging by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableFloatStateOf(0f) }
    var trackWidth by remember { mutableFloatStateOf(0f) }
    // 손을 뗀 뒤 실제로 그 청크로 옮겨질 때까지 막대를 그 자리에 둠 (안 하면 원래 위치로 튀었다 돌아옴)
    var pendingIndex by remember { mutableStateOf<Int?>(null) }
    // 처음 그릴 때 값에 묶이지 않도록 (재분절로 청크 수가 바뀌어도 맞는 위치로 이동)
    val latestTotal by rememberUpdatedState(totalCount)
    val latestOnSeek by rememberUpdatedState(onSeek)

    LaunchedEffect(currentIndex) {
        if (pendingIndex == currentIndex) pendingIndex = null
    }
    // 이동 요청이 무시되는 경우(범위 밖 등)에도 막대가 멈춰 있지 않게 잠시 뒤 해제
    LaunchedEffect(pendingIndex) {
        if (pendingIndex != null) {
            kotlinx.coroutines.delay(1500)
            pendingIndex = null
        }
    }

    fun indexAt(progress: Float): Int =
        (progress * (latestTotal - 1)).roundToInt().coerceIn(0, latestTotal - 1)

    fun progressOf(index: Int): Float =
        if (latestTotal > 1) index.toFloat() / (latestTotal - 1) else 0f

    fun seek(index: Int) {
        pendingIndex = index
        latestOnSeek(index)
    }

    val progress = when {
        isDragging -> dragProgress
        pendingIndex != null -> progressOf(pendingIndex!!)
        else -> progressOf(currentIndex)
    }

    val animatedProgress by animateFloatAsState(
        targetValue = progress,
        animationSpec = tween(if (isDragging || pendingIndex != null) 0 else 200),
        label = "progress"
    )

    val thumbSize by animateFloatAsState(
        targetValue = if (isDragging) 20f else 14f,
        animationSpec = tween(140),
        label = "thumb"
    )

    Column(modifier = modifier) {
        // 끄는 동안 어느 청크로 가는지 보여줌
        Box(modifier = Modifier.fillMaxWidth().height(22.dp)) {
            if (isDragging) {
                Text(
                    text = "${indexAt(dragProgress) + 1} / $totalCount",
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = Ink,
                    modifier = Modifier.offset {
                        val labelHalf = with(density) { 28.dp.toPx() }
                        val x = (trackWidth * dragProgress - labelHalf)
                            .coerceIn(0f, (trackWidth - 2 * labelHalf).coerceAtLeast(0f))
                        IntOffset(x.roundToInt(), 0)
                    }
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .onSizeChanged { trackWidth = it.width.toFloat() }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        if (trackWidth <= 0f) return@detectTapGestures
                        seek(indexAt((offset.x / trackWidth).coerceIn(0f, 1f)))
                    }
                }
                .pointerInput(Unit) {
                    // 가로로 끌 때만 반응 (세로 스크롤과 다투지 않게)
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            dragProgress = (offset.x / trackWidth).coerceIn(0f, 1f)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            dragProgress = (change.position.x / trackWidth).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            isDragging = false
                            seek(indexAt(dragProgress))
                        },
                        onDragCancel = {
                            isDragging = false
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Ink.copy(alpha = 0.14f))
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth(animatedProgress)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(AccentColor)
                    .align(Alignment.CenterStart)
            )

            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = ((trackWidth * animatedProgress) - with(density) { (thumbSize / 2).dp.toPx() }).toInt(),
                            y = 0
                        )
                    }
                    .size(thumbSize.dp)
                    .clip(CircleShape)
                    .background(Ink)
                    .align(Alignment.CenterStart)
            )
        }
    }
}

@Composable
private fun ModernStateIndicator(
    state: LearningState,
    modifier: Modifier = Modifier
) {
    val (text, color) = when (state) {
        is LearningState.Idle -> "준비" to InkFaint
        is LearningState.Playing, is LearningState.PlayingFirst -> "듣기" to AccentColor
        is LearningState.Paused -> "일시정지" to InkMuted
        is LearningState.Gap -> "따라 말하기" to Ink
        is LearningState.Recording, is LearningState.GapWithRecording -> "녹음 중" to RecordRed
        is LearningState.PlayingSecond -> "다시 듣기" to AccentColor
        is LearningState.PlaybackRecording -> "내 목소리" to AccentColor
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val isRecording = state is LearningState.Recording || state is LearningState.GapWithRecording
        val dotAlpha = if (isRecording) {
            val infiniteTransition = rememberInfiniteTransition(label = "pulse")
            val a by infiniteTransition.animateFloat(
                initialValue = 0.3f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(600),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "alpha"
            )
            a
        } else 1f

        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = color.alpha * dotAlpha))
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            style = PlayerTypography.label,
            color = color
        )
    }
}

@Composable
private fun ModernControls(
    isPlaying: Boolean,
    hasPlaylist: Boolean,
    hasPreviousItem: Boolean,
    hasNextItem: Boolean,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onPreviousItem: () -> Unit,
    onNextItem: () -> Unit
) {
    val playInteraction = remember { MutableInteractionSource() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onPreviousItem,
            enabled = hasPlaylist && hasPreviousItem,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                AppIcons.SkipPrevious,
                contentDescription = "이전 항목",
                tint = if (hasPlaylist && hasPreviousItem) InkMuted else InkFaint.copy(alpha = 0.5f),
                modifier = Modifier.size(26.dp)
            )
        }

        IconButton(
            onClick = onPrevious,
            modifier = Modifier.size(56.dp)
        ) {
            Icon(
                AppIcons.FastRewind,
                contentDescription = "이전 청크",
                tint = Ink,
                modifier = Modifier.size(32.dp)
            )
        }

        Box(
            modifier = Modifier
                .size(80.dp)
                .pressFeedback(playInteraction)
                .clip(CircleShape)
                .background(AccentColor)
                .clickable(
                    interactionSource = playInteraction,
                    indication = null,
                    onClick = onPlayPause
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isPlaying) AppIcons.Pause else AppIcons.PlayArrow,
                contentDescription = if (isPlaying) "일시정지" else "재생",
                tint = AccentInk,
                modifier = Modifier.size(40.dp)
            )
        }

        IconButton(
            onClick = onNext,
            modifier = Modifier.size(56.dp)
        ) {
            Icon(
                AppIcons.FastForward,
                contentDescription = "다음 청크",
                tint = Ink,
                modifier = Modifier.size(32.dp)
            )
        }

        IconButton(
            onClick = onNextItem,
            enabled = hasPlaylist && hasNextItem,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                AppIcons.SkipNext,
                contentDescription = "다음 항목",
                tint = if (hasPlaylist && hasNextItem) InkMuted else InkFaint.copy(alpha = 0.5f),
                modifier = Modifier.size(26.dp)
            )
        }
    }
}

@Composable
private fun ModernSettingsBar(
    settings: LearningSettings,
    onRepeatChange: (Int) -> Unit,
    onGapRatioChange: (Float) -> Unit,
    onPlayModeToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
    ) {
        // 1. 모드 버튼 (Normal / L/R / L/R/LR)
        ModernSettingChip(
            icon = AppIcons.Speed,
            label = when (settings.playMode) {
                PlayMode.NORMAL -> "기본"
                PlayMode.LR -> "L/R"
                PlayMode.LRLR -> "L/R/LR"
            },
            isActive = settings.playMode != PlayMode.NORMAL,
            onClick = onPlayModeToggle
        )

        // 2. 반복 횟수 (항상 활성화)
        ModernSettingChip(
            icon = AppIcons.Repeat,
            label = "×${settings.repeatCount}",
            onClick = {
                val next = if (settings.repeatCount >= 5) 1 else settings.repeatCount + 1
                onRepeatChange(next)
            }
        )

        // 3. 공백 비율 (Normal일 때 비활성화)
        ModernSettingChip(
            icon = AppIcons.Timer,
            label = "+${(settings.gapRatio * 100).toInt()}%",
            isEnabled = !settings.isNormalMode,
            onClick = {
                val ratios = listOf(0.0f, 0.2f, 0.4f, 0.6f, 0.8f, 1.0f)
                val currentIndex = ratios.indexOf(settings.gapRatio)
                val nextIndex = (currentIndex + 1) % ratios.size
                onGapRatioChange(ratios[nextIndex])
            }
        )
    }
}

@Composable
private fun ModernSettingChip(
    icon: ImageVector,
    label: String,
    isActive: Boolean = false,
    isEnabled: Boolean = true,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }

    val chipColor = when {
        !isEnabled -> InkFaint.copy(alpha = 0.6f)
        isActive -> AccentInk
        else -> Ink
    }

    val bgColor by animateColorAsState(
        targetValue = if (isActive) AccentColor else Color.Transparent,
        animationSpec = tween(200),
        label = "chipBg"
    )

    Box(
        modifier = Modifier
            .pressFeedback(interactionSource)
            .clip(CircleShape)
            .background(bgColor)
            .border(1.dp, if (isActive) Color.Transparent else Hairline, CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = isEnabled,
                onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = chipColor,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = PlayerTypography.label,
                color = chipColor
            )
        }
    }
}

private fun formatTimeRange(startMs: Long, endMs: Long): String {
    fun format(ms: Long): String {
        val totalSeconds = ms / 1000
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return "%d:%02d".format(minutes, seconds)
    }
    return "${format(startMs)} – ${format(endMs)}"
}

@Preview(showBackground = true)
@Composable
private fun FullScreenPlayerPreview() {
    ListenerTheme(darkTheme = true) {
        // Preview without ViewModel
    }
}

/** Compose Context에서 Activity(ViewModelStoreOwner)를 찾음 */
private tailrec fun android.content.Context.findActivity(): androidx.activity.ComponentActivity = when (this) {
    is androidx.activity.ComponentActivity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> error("Activity를 찾을 수 없습니다")
}


@Composable
private fun PreparingPanel(
    preparing: PreparingUi,
    background: Color,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(background)
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (preparing.error == null) {
                Text(
                    text = "처음 듣는 항목이라 준비하고 있습니다",
                    style = MaterialTheme.typography.titleMedium,
                    color = Ink
                )
                Spacer(modifier = Modifier.height(16.dp))
                val fraction = preparing.fraction
                if (fraction != null) {
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth(),
                        color = AccentColor
                    )
                } else {
                    androidx.compose.material3.LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = AccentColor
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = preparing.step + (fraction?.let { " ${(it * 100).toInt()}%" } ?: ""),
                    style = MaterialTheme.typography.labelMedium,
                    color = Ink.copy(alpha = 0.7f)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "끝나면 바로 재생합니다. 화면을 닫아도 계속됩니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.copy(alpha = 0.6f)
                )
            } else {
                Text(
                    text = "재생할 수 없습니다",
                    style = MaterialTheme.typography.titleMedium,
                    color = Ink
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = preparing.error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Ink.copy(alpha = 0.8f)
                )
                Spacer(modifier = Modifier.height(16.dp))
                Row {
                    androidx.compose.material3.TextButton(onClick = onDismiss) { Text("닫기") }
                    Spacer(modifier = Modifier.width(8.dp))
                    androidx.compose.material3.TextButton(onClick = onRetry) { Text("다시 시도") }
                }
            }
        }
    }
}
