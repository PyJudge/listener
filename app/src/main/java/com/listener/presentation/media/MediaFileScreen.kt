@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.listener.presentation.media

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import com.listener.presentation.components.ItemRef
import com.listener.presentation.components.WithLongPressMenu
import com.listener.presentation.components.rememberItemActions
import com.listener.presentation.playlist.RowMenuItem
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.ui.text.style.TextOverflow
import com.listener.presentation.theme.pressFeedback
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.listener.data.local.db.entity.LocalAudioFileEntity
import com.listener.presentation.components.CircleIconButton
import com.listener.presentation.components.EmptyState
import com.listener.presentation.components.LoadingState
import com.listener.presentation.components.RowDivider
import com.listener.presentation.components.ScreenGutter
import com.listener.presentation.components.ScreenTitle
import com.listener.presentation.theme.AppIcons
import com.listener.presentation.theme.ListenerAnimation
import com.listener.presentation.theme.ListenerEase
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MediaFileScreen(
    onNavigateToTranscription: (String) -> Unit = {},
    viewModel: MediaFileViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val itemActions = rememberItemActions()
    var fileToDelete by remember { mutableStateOf<LocalAudioFileEntity?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    // 삭제 대화상자를 취소하면 밀어 둔 행을 되돌리기 위한 신호
    var swipeResetSignal by remember { mutableStateOf(0) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { viewModel.addFile(it) }
    }
    val openPicker = {
        // 파일 선택기를 열 수 없는 기기(문서 제공자 없음)에서도 조용히 실패하지 않게 한다
        try {
            filePicker.launch(arrayOf("audio/*"))
        } catch (e: android.content.ActivityNotFoundException) {
            viewModel.showError("파일 선택기를 열 수 없습니다")
        }
    }
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(uiState.error) {
        uiState.error?.let { message ->
            snackbarHostState.showSnackbar(message)
            viewModel.clearError()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // 파일 추가 버튼은 목록 유무와 관계없이 항상 보인다
        ScreenTitle(title = "미디어") {
            if (uiState.files.any { it.contentHash in uiState.completedIds }) {
                TextButton(onClick = { confirmClear = true }) { Text("비우기") }
            }
            CircleIconButton(
                icon = AppIcons.Add,
                contentDescription = "파일 추가",
                onClick = openPicker,
                filled = true,
                modifier = Modifier.padding(end = 12.dp)
            )
        }

        if (uiState.isImporting) {
            ImportingBanner(name = uiState.importingName, progress = uiState.importProgress)
        }

        Box(modifier = Modifier.weight(1f)) {
            when {
                uiState.isLoading && uiState.files.isEmpty() -> LoadingState()
                uiState.files.isEmpty() -> {
                    EmptyState(
                        icon = AppIcons.AudioFile,
                        title = "미디어 파일 없음",
                        description = "기기에 있는 오디오 파일을 추가하면 문장 단위로 들을 수 있습니다",
                        actionLabel = "파일 추가",
                        onAction = openPicker
                    )
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        itemsIndexed(
                            items = uiState.files,
                            key = { _, file -> file.contentHash }
                        ) { index, file ->
                            Column(modifier = Modifier.animateItem()) {
                                val ref = ItemRef(file.contentHash, "LOCAL_FILE", file.displayName)
                                SwipeToDeleteRow(
                                    resetSignal = swipeResetSignal,
                                    onSwiped = { fileToDelete = file }
                                ) {
                                    WithLongPressMenu(
                                        items = listOf(RowMenuItem("재생", AppIcons.PlayArrow) { onNavigateToTranscription(file.contentHash) }) +
                                            itemActions.queueMenuItems(ref) +
                                            RowMenuItem("삭제", AppIcons.Delete, destructive = true) { fileToDelete = file }
                                    ) { onLongClick ->
                                        FileRow(
                                            file = file,
                                            completed = file.contentHash in uiState.completedIds,
                                            onClick = { onNavigateToTranscription(file.contentHash) },
                                            onLongClick = onLongClick
                                        )
                                    }
                                }
                                if (index < uiState.files.lastIndex) RowDivider(inset = ScreenGutter + 74.dp)
                            }
                        }
                    }
                }
            }
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }

    if (confirmClear) {
        val count = uiState.files.count { it.contentHash in uiState.completedIds }
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("다 들은 파일 지우기") },
            text = { Text("다 들은 파일 ${count}개와 그 전사 결과를 지웁니다.\n플레이리스트·폴더에 넣어 둔 항목도 함께 빠집니다.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearCompleted()
                        confirmClear = false
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text("지우기") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("취소") } }
        )
    }

    // 삭제 확인 대화상자 (스와이프는 여기를 여는 것까지만 한다)
    fileToDelete?.let { file ->
        AlertDialog(
            onDismissRequest = {
                fileToDelete = null
                swipeResetSignal++
            },
            title = { Text("파일 삭제") },
            text = { Text("\"${file.displayName}\" 파일을 삭제하시겠습니까?\n전사 결과와 플레이리스트·폴더에 넣어 둔 항목도 지워집니다.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteFile(file.contentHash)
                        fileToDelete = null
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text("삭제")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    fileToDelete = null
                    swipeResetSignal++
                }) {
                    Text("취소")
                }
            }
        )
    }
}

/**
 * 끝에서 시작 방향으로 밀면 빨간 바탕과 휴지통이 드러나고 onSwiped를 부른다.
 * 실제 삭제는 하지 않는다. resetSignal이 바뀌면 제자리로 돌아온다.
 */
@Composable
private fun SwipeToDeleteRow(
    resetSignal: Int,
    onSwiped: () -> Unit,
    content: @Composable () -> Unit
) {
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) {
                onSwiped()
                true
            } else {
                false
            }
        },
        positionalThreshold = { it * 0.35f }
    )
    val scope = rememberCoroutineScope()

    LaunchedEffect(resetSignal) {
        if (state.currentValue != SwipeToDismissBoxValue.Settled) {
            scope.launch { state.reset() }
        }
    }

    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            val active = state.targetValue == SwipeToDismissBoxValue.EndToStart
            val error = MaterialTheme.colorScheme.error
            val bg by animateColorAsState(
                targetValue = if (active) error.copy(alpha = 0.22f) else error.copy(alpha = 0.10f),
                animationSpec = tween(ListenerAnimation.OUT_MS, easing = ListenerEase),
                label = "swipeBg"
            )
            val iconScale by animateFloatAsState(
                targetValue = if (active) 1f else 0.8f,
                animationSpec = tween(ListenerAnimation.OUT_MS, easing = ListenerEase),
                label = "swipeIcon"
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
                    contentDescription = "삭제",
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

/** 큰 파일은 해시 계산에 시간이 걸리므로 가져오는 동안 진행률을 보여준다. */
@Composable
private fun ImportingBanner(name: String?, progress: Float?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ScreenGutter, vertical = 8.dp)
    ) {
        val percent = progress?.let { " · ${(it * 100).toInt()}%" } ?: ""
        Text(
            text = (name?.let { "\"$it\" 가져오는 중" } ?: "파일 가져오는 중") + percent,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(6.dp))
        if (progress != null) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

/** MediaRow와 같은 치수의 평평한 행. 아트워크 대신 파일 아이콘 타일을 둔다. */
@Composable
private fun FileRow(
    file: LocalAudioFileEntity,
    completed: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .combinedClickable(interactionSource = interaction, indication = null, onClick = onClick, onLongClick = onLongClick)
            .pressFeedback(interaction)
            .padding(horizontal = ScreenGutter, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(60.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = AppIcons.AudioFile,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = (if (completed) "✓ " else "") + file.displayName,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = (if (completed) "다 들음 · " else "") + fileMeta(file),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private val dateFormat = SimpleDateFormat("yyyy. M. d.", Locale.KOREA)

private fun fileMeta(file: LocalAudioFileEntity): String {
    val date = dateFormat.format(Date(file.addedAt))
    val duration = file.durationMs?.let { ms ->
        val minutes = (ms / 60_000).coerceAtLeast(1)
        "${minutes}분"
    }
    return listOfNotNull(duration, date).joinToString(" · ")
}
