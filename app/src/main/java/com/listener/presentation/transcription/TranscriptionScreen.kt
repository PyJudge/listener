package com.listener.presentation.transcription

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.listener.presentation.components.Artwork
import com.listener.presentation.components.ButtonStyle
import com.listener.presentation.components.ListenerButton
import com.listener.presentation.components.ProgressLine
import com.listener.presentation.components.ScreenGutter
import com.listener.presentation.components.SubScreenBar
import com.listener.presentation.theme.AppIcons
import com.listener.presentation.theme.ListenerAnimation
import com.listener.presentation.theme.ListenerEase
import com.listener.presentation.theme.artworkTone
import kotlinx.coroutines.delay

private const val PROGRESS_MS = 300

/** 숫자 폭을 고정해 퍼센트가 바뀌어도 글자가 흔들리지 않게 한다. */
private fun TextStyle.tabular() = copy(fontFeatureSettings = "tnum")

@Composable
fun TranscriptionScreen(
    sourceId: String,
    onNavigateBack: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    onTranscriptionComplete: () -> Unit = {},
    viewModel: TranscriptionViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // 자동 이동과 "학습 시작" 버튼이 두 번 이동하지 않도록
    var completeHandled by remember { mutableStateOf(false) }

    // API 키 에러인지 확인
    val isApiKeyError = uiState.step == UiTranscriptionStep.ERROR &&
            uiState.errorMessage?.contains("API 키") == true

    // Navigate when complete
    // 에러는 자동으로 닫지 않음: 메시지를 읽고 "다시 시도"/"닫기"를 직접 고를 수 있어야 함
    LaunchedEffect(uiState.step) {
        if (uiState.step == UiTranscriptionStep.COMPLETE) {
            completeHandled = true
            onTranscriptionComplete()
        }
    }

    val tone = artworkTone(uiState.artworkUrl)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(tone)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            SubScreenBar(onBack = onNavigateBack)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = ScreenGutter)
                    .navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(16.dp))
                Artwork(imageUrl = uiState.artworkUrl, size = 160)
                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text = uiState.title ?: "전사 준비",
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(32.dp))

                val phase = when (uiState.step) {
                    UiTranscriptionStep.ERROR -> Phase.ERROR
                    UiTranscriptionStep.COMPLETE -> Phase.DONE
                    else -> Phase.PROGRESS
                }
                AnimatedContent(
                    targetState = phase,
                    transitionSpec = {
                        (fadeIn(tween(ListenerAnimation.SLIDE_MS, easing = ListenerEase)) +
                            scaleIn(tween(ListenerAnimation.SLIDE_MS, easing = ListenerEase), initialScale = 0.96f))
                            .togetherWith(fadeOut(tween(ListenerAnimation.OUT_MS, easing = ListenerEase)))
                    },
                    label = "transcriptionPhase"
                ) { target ->
                    when (target) {
                        Phase.PROGRESS -> ProgressContent(uiState)
                        Phase.ERROR -> ErrorContent(
                            errorMessage = uiState.errorMessage ?: "알 수 없는 오류",
                            isApiKeyError = isApiKeyError,
                            onRetry = { viewModel.retry() },
                            onClose = onNavigateBack,
                            onOpenSettings = onNavigateToSettings
                        )
                        Phase.DONE -> CompleteContent(
                            chunkCount = uiState.chunkCount,
                            onStart = {
                                if (!completeHandled) {
                                    completeHandled = true
                                    onTranscriptionComplete()
                                }
                            }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(32.dp))
            }
        }
    }
}

private enum class Phase { PROGRESS, ERROR, DONE }

private data class StepInfo(val label: String, val detail: String)

private val steps = listOf(
    StepInfo("다운로드", "오디오 파일을 받습니다"),
    StepInfo("전처리", "전사하기 좋게 압축합니다"),
    StepInfo("전사", "길이에 따라 몇 분 걸립니다. 진행률은 대략적인 값입니다"),
    StepInfo("청크 만들기", "문장 단위로 나눕니다")
)

private const val TRANSCRIBE_STEP_INDEX = 2

private fun activeIndex(step: UiTranscriptionStep): Int = when (step) {
    UiTranscriptionStep.IDLE, UiTranscriptionStep.DOWNLOADING -> 0
    UiTranscriptionStep.PREPROCESSING -> 1
    UiTranscriptionStep.TRANSCRIBING -> 2
    UiTranscriptionStep.PROCESSING -> 3
    UiTranscriptionStep.COMPLETE -> 4
    UiTranscriptionStep.ERROR -> 0
}

/** 단계별 진행률. null이면 진행률을 알 수 없는 단계. */
private fun stepProgress(state: TranscriptionUiState, index: Int): Float? = when (index) {
    0 -> if (state.step == UiTranscriptionStep.IDLE) null else state.downloadProgress
    1 -> state.preprocessProgress
    2 -> state.transcriptionProgress
    else -> null
}

@Composable
private fun ProgressContent(state: TranscriptionUiState) {
    val overall by animateFloatAsState(
        targetValue = state.overallProgress,
        animationSpec = tween(PROGRESS_MS, easing = ListenerEase),
        label = "overall"
    )
    val active = activeIndex(state.step)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = "${(overall * 100).toInt()}",
                style = MaterialTheme.typography.displayMedium.tabular()
            )
            Text(
                text = "%",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        ProgressLine(progress = overall)
        Spacer(modifier = Modifier.height(28.dp))

        steps.forEachIndexed { index, info ->
            StepRow(
                info = info,
                status = when {
                    index < active -> StepStatus.DONE
                    index == active -> StepStatus.ACTIVE
                    else -> StepStatus.PENDING
                },
                progress = stepProgress(state, index),
                // 전사 API는 진행률을 주지 않아 경과 시간 기반 추정치를 표시
                estimated = index == TRANSCRIBE_STEP_INDEX
            )
        }
    }
}

private enum class StepStatus { DONE, ACTIVE, PENDING }

@Composable
private fun StepRow(
    info: StepInfo,
    status: StepStatus,
    progress: Float?,
    estimated: Boolean = false
) {
    val animatedProgress by animateFloatAsState(
        targetValue = progress ?: 0f,
        animationSpec = tween(PROGRESS_MS, easing = ListenerEase),
        label = "stepProgress"
    )
    val labelColor by animateColorAsState(
        targetValue = if (status == StepStatus.PENDING) MaterialTheme.colorScheme.onSurfaceVariant
        else MaterialTheme.colorScheme.onSurface,
        animationSpec = tween(ListenerAnimation.OUT_MS, easing = ListenerEase),
        label = "stepLabel"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            Crossfade(
                targetState = status,
                animationSpec = tween(ListenerAnimation.OUT_MS, easing = ListenerEase),
                label = "stepIndicator"
            ) { s ->
                Box(modifier = Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                    when (s) {
                        StepStatus.DONE -> Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = AppIcons.Check,
                                contentDescription = "완료",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        StepStatus.ACTIVE -> if (progress != null) {
                            CircularProgressIndicator(
                                progress = { animatedProgress },
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 3.dp,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                            )
                        } else {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 3.dp,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                            )
                        }
                        StepStatus.PENDING -> Box(
                            modifier = Modifier
                                .size(24.dp)
                                .border(1.5.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = info.label,
                style = MaterialTheme.typography.titleMedium,
                color = labelColor
            )
            if (status == StepStatus.ACTIVE) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = info.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (status == StepStatus.ACTIVE && progress != null) {
            Text(
                text = if (estimated) "약 ${(animatedProgress * 100).toInt()}%"
                else "${(animatedProgress * 100).toInt()}%",
                style = MaterialTheme.typography.labelLarge.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ErrorContent(
    errorMessage: String,
    isApiKeyError: Boolean,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.error.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = AppIcons.Error,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(30.dp)
            )
        }
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "전사 실패",
            style = MaterialTheme.typography.headlineSmall
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = errorMessage,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(28.dp))
        ListenerButton(
            text = "다시 시도",
            onClick = onRetry,
            icon = AppIcons.Refresh,
            style = ButtonStyle.Primary,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(10.dp))
        if (isApiKeyError) {
            ListenerButton(
                text = "설정 열기",
                onClick = onOpenSettings,
                icon = AppIcons.Settings,
                style = ButtonStyle.Secondary,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(10.dp))
        }
        ListenerButton(
            text = "닫기",
            onClick = onClose,
            style = ButtonStyle.Secondary,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun CompleteContent(
    chunkCount: Int,
    onStart: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(80.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = AppIcons.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(40.dp)
            )
        }
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = "청크 ${chunkCount}개로 나눴습니다",
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(28.dp))
        ListenerButton(
            text = "학습 시작",
            onClick = onStart,
            icon = AppIcons.PlayArrow,
            style = ButtonStyle.Primary,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
