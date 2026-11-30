package com.listener.presentation.settings

import com.listener.presentation.components.StatusBarScrim
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.listener.presentation.components.Group
import com.listener.presentation.components.GroupDivider
import com.listener.presentation.components.GroupRow
import com.listener.presentation.components.Pill
import com.listener.presentation.components.ScreenTitle
import com.listener.presentation.theme.AppIcons
import com.listener.service.AudioCacheManager
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings = uiState.settings

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentPadding = PaddingValues(bottom = 48.dp)
        ) {
            item { ScreenTitle(title = "설정") }

            // 학습
            item {
                Group(title = "학습") {
                    SliderRow(
                        title = "반복 횟수",
                        value = settings.defaultRepeatCount.toFloat(),
                        valueRange = 1f..5f,
                        steps = 3,
                        valueLabel = "${settings.defaultRepeatCount}회",
                        onValueChange = { viewModel.setRepeatCount(it.roundToInt()) }
                    )
                    GroupDivider()
                    SliderRow(
                        title = "공백 비율",
                        value = settings.defaultGapRatio,
                        valueRange = 0.2f..1.0f,
                        steps = 7,
                        valueLabel = "${(settings.defaultGapRatio * 100).roundToInt()}%",
                        onValueChange = { viewModel.setGapRatio(it) }
                    )
                    GroupDivider()
                    SwitchRow(
                        title = "자동 녹음",
                        subtitle = "공백 동안 내 목소리를 녹음합니다",
                        checked = settings.autoRecordingEnabled,
                        onCheckedChange = { viewModel.setAutoRecording(it) }
                    )
                    GroupDivider()
                    SwitchRow(
                        title = "블루투스 마이크로 녹음",
                        subtitle = "이어폰 마이크를 먼저 씁니다. 녹음하는 동안은 이어폰 음질이 잠깐 낮아집니다",
                        checked = settings.bluetoothMicEnabled,
                        onCheckedChange = { viewModel.setBluetoothMic(it) }
                    )
                    GroupDivider()
                    SliderRow(
                        title = "청크 글자 크기",
                        value = settings.chunkFontSize.toFloat(),
                        valueRange = 12f..24f,
                        steps = 11,
                        valueLabel = "${settings.chunkFontSize}",
                        onValueChange = { viewModel.setChunkFontSize(it.roundToInt()) }
                    ) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "The quick brown fox jumps over the lazy dog.",
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = settings.chunkFontSize.sp,
                                lineHeight = (settings.chunkFontSize * 1.4f).sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // 전사
            item {
                Group(title = "전사") {
                    ValueRow(
                        title = "언어",
                        value = getLanguageName(settings.transcriptionLanguage),
                        onClick = { viewModel.showLanguageDialog() }
                    )
                    GroupDivider()
                    ValueRow(
                        title = "전사 서비스",
                        value = if (settings.transcriptionProvider == "groq") "Groq" else "OpenAI",
                        onClick = { viewModel.showProviderDialog() }
                    )
                    GroupDivider()
                    ValueRow(
                        title = "Groq API 키",
                        value = if (settings.groqApiKey.isNotEmpty()) "설정됨" else "미설정",
                        onClick = { viewModel.showGroqApiKeyDialog() }
                    )
                    GroupDivider()
                    ValueRow(
                        title = "OpenAI API 키",
                        value = if (settings.openAiApiKey.isNotEmpty()) "설정됨" else "미설정",
                        onClick = { viewModel.showApiKeyDialog() }
                    )
                }
            }

            // 고급
            item {
                Group(title = "고급", footer = "전처리 건너뛰기는 다음 전사부터 적용됩니다.") {
                    SliderRow(
                        title = "최소 청크 길이",
                        value = settings.minChunkMs / 1000f,
                        valueRange = 0.5f..5.0f,
                        steps = 44,
                        valueLabel = "%.1f초".format(settings.minChunkMs / 1000.0),
                        onValueChange = { viewModel.setMinChunkDuration(it) }
                    )
                    GroupDivider()
                    SwitchRow(
                        title = "문장 단위로만 나누기",
                        subtitle = if (settings.sentenceOnly) "마침표·물음표·느낌표에서 나눕니다" else "쉼표에서도 나눕니다",
                        checked = settings.sentenceOnly,
                        onCheckedChange = { viewModel.setSentenceOnly(it) }
                    )
                    GroupDivider()
                    SwitchRow(
                        title = "긴 청크 나누기",
                        subtitle = "긴 문장은 쉬는 곳에서 한 번 더 나눕니다",
                        checked = settings.splitLongChunks,
                        onCheckedChange = { viewModel.setSplitLongChunks(it) }
                    )
                    if (settings.splitLongChunks) {
                        GroupDivider()
                        SliderRow(
                            title = "최대 청크 길이",
                            // 최소 길이보다 짧게 보이지 않도록
                            value = maxOf(settings.maxChunkMs, settings.minChunkMs) / 1000f,
                            // 최소 청크 길이가 최대 길이의 하한
                            valueRange = (settings.minChunkMs / 1000f)..30f,
                            steps = (((30f - settings.minChunkMs / 1000f) / 0.5f).toInt() - 1).coerceAtLeast(0),
                            valueLabel = secondsLabel(maxOf(settings.maxChunkMs, settings.minChunkMs)),
                            onValueChange = { viewModel.setMaxChunkDuration(it) }
                        )
                    }
                    GroupDivider()
                    SwitchRow(
                        title = "전처리 건너뛰기",
                        subtitle = "작은 파일은 압축하지 않고 바로 전사합니다",
                        checked = settings.skipPreprocessingForSmallFiles,
                        onCheckedChange = { viewModel.setSkipPreprocessing(it) }
                    )
                }
            }

            // 저장 공간
            item {
                Group(title = "저장 공간") {
                    StorageRow(
                        currentSize = uiState.audioCacheSize,
                        maxSize = AudioCacheManager.MAX_CACHE_SIZE_BYTES
                    )
                    GroupDivider()
                    GroupRow(
                        title = "캐시 비우기",
                        titleColor = MaterialTheme.colorScheme.error,
                        onClick = { viewModel.showClearCacheDialog() }
                    )
                }
            }

            // 정보
            item {
                Group(title = "정보") {
                    GroupRow(
                        title = "버전",
                        trailing = {
                            Text(
                                text = "1.0.0",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    )
                }
            }
        }
        StatusBarScrim()
    }

    // Dialogs
    if (uiState.showApiKeyDialog) {
        ApiKeyDialog(
            title = "OpenAI API 키",
            description = "OpenAI로 전사할 때 씁니다.",
            hint = null,
            currentKey = settings.openAiApiKey,
            onSave = { viewModel.setApiKey(it) },
            onDismiss = { viewModel.dismissApiKeyDialog() }
        )
    }

    if (uiState.showGroqApiKeyDialog) {
        ApiKeyDialog(
            title = "Groq API 키",
            description = "Groq로 전사할 때 씁니다.",
            hint = "키는 console.groq.com에서 받을 수 있습니다",
            currentKey = settings.groqApiKey,
            onSave = { viewModel.setGroqApiKey(it) },
            onDismiss = { viewModel.dismissGroqApiKeyDialog() }
        )
    }

    if (uiState.showClearCacheDialog) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissClearCacheDialog() },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            shape = MaterialTheme.shapes.extraLarge,
            title = { Text("캐시를 비우시겠습니까?") },
            text = {
                Text(
                    "받아 둔 오디오(${formatSize(uiState.audioCacheSize)})를 지웁니다. 다시 들으려면 새로 받아야 합니다.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { viewModel.clearAudioCache() },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) { Text("삭제") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissClearCacheDialog() }) { Text("취소") }
            }
        )
    }

    if (uiState.showLanguageDialog) {
        ChoiceDialog(
            title = "전사 언어",
            options = LANGUAGES.map { (code, name) -> Choice(code, name) },
            selected = settings.transcriptionLanguage,
            onSelect = { viewModel.setTranscriptionLanguage(it) },
            onDismiss = { viewModel.dismissLanguageDialog() }
        )
    }

    if (uiState.showProviderDialog) {
        ChoiceDialog(
            title = "전사 서비스",
            options = listOf(
                Choice("groq", "Groq (추천)", "whisper-large-v3-turbo · 매우 빠름 · 시간당 \$0.04"),
                Choice("openai", "OpenAI", "whisper-1 · 시간당 \$0.36")
            ),
            selected = settings.transcriptionProvider,
            onSelect = { viewModel.setTranscriptionProvider(it) },
            onDismiss = { viewModel.dismissProviderDialog() }
        )
    }
}

// ===== 행 =====

/** 값 + 화살표가 붙은 탭 가능한 행. */
@Composable
private fun ValueRow(title: String, value: String, onClick: () -> Unit) {
    GroupRow(
        title = title,
        onClick = onClick,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    AppIcons.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    )
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    GroupRow(
        title = title,
        subtitle = subtitle,
        onClick = { onCheckedChange(!checked) },
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    checkedBorderColor = Color.Transparent,
                    uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    uncheckedBorderColor = Color.Transparent
                )
            )
        }
    )
}

/** 제목 + 값 알약 한 줄, 바로 아래 슬라이더. extra는 슬라이더 아래 (미리보기 등). */
@Composable
private fun SliderRow(
    title: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    valueLabel: String,
    onValueChange: (Float) -> Unit,
    extra: (@Composable () -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f)
            )
            Pill(text = valueLabel)
        }
        Spacer(modifier = Modifier.height(6.dp))
        StepSlider(
            value = value,
            valueRange = valueRange,
            steps = steps,
            onValueChange = onValueChange
        )
        extra?.invoke()
    }
}

/** 초 단위 표시: "12초" / "12.5초" */
private fun secondsLabel(ms: Long): String =
    if (ms % 1000 == 0L) "${ms / 1000}초" else "%.1f초".format(ms / 1000.0)


/** 얇은 커스텀 슬라이더. 스냅: start + round((v - start) / step) * step. */
@Composable
private fun StepSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    var trackWidth by remember { mutableFloatStateOf(0f) }
    val currentOnValueChange by rememberUpdatedState(onValueChange)

    val span = valueRange.endInclusive - valueRange.start
    val normalizedValue = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val stepSize = span / (steps + 1)

    fun snap(x: Float): Float {
        val newNormalized = if (trackWidth > 0f) (x / trackWidth).coerceIn(0f, 1f) else 0f
        val newValue = valueRange.start + newNormalized * span
        val snapped = valueRange.start + ((newValue - valueRange.start) / stepSize).roundToInt() * stepSize
        return snapped.coerceIn(valueRange.start, valueRange.endInclusive)
    }

    val primary = MaterialTheme.colorScheme.primary
    val inactive = MaterialTheme.colorScheme.surfaceContainerHighest
    val thumbSize = 18.dp

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(32.dp)
            .onSizeChanged { trackWidth = it.width.toFloat() }
            .pointerInput(valueRange, steps) {
                detectTapGestures { offset -> currentOnValueChange(snap(offset.x)) }
            }
            .pointerInput(valueRange, steps) {
                var lastSnapped = Float.NaN
                // 가로 드래그만 받아서 목록의 세로 스크롤을 막지 않는다
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        lastSnapped = snap(offset.x)
                        currentOnValueChange(lastSnapped)
                    },
                    onHorizontalDrag = { change, _ ->
                        val snapped = snap(change.position.x)
                        if (snapped != lastSnapped) {
                            lastSnapped = snapped
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            currentOnValueChange(snapped)
                        }
                    }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(inactive)
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(normalizedValue)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(primary)
        )
        Box(
            modifier = Modifier
                .offset {
                    val half = with(density) { thumbSize.toPx() } / 2f
                    val x = (trackWidth * normalizedValue - half)
                        .coerceIn(0f, (trackWidth - 2 * half).coerceAtLeast(0f))
                    IntOffset(x.roundToInt(), 0)
                }
                .size(thumbSize)
                .clip(CircleShape)
                .background(primary)
        )
    }
}

@Composable
private fun StorageRow(currentSize: Long, maxSize: Long) {
    val progress = (currentSize.toFloat() / maxSize).coerceIn(0f, 1f)
    val barColor = if (progress > 0.9f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "오디오 캐시",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${formatSize(currentSize)} / ${formatSize(maxSize)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(barColor)
            )
        }
    }
}

// ===== 대화상자 =====

private data class Choice(val code: String, val label: String, val description: String? = null)

@Composable
private fun ChoiceDialog(
    title: String,
    options: List<Choice>,
    selected: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text(title) },
        text = {
            Column {
                options.forEach { option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .clickable { onSelect(option.code) }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = option.code == selected,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(
                                selectedColor = MaterialTheme.colorScheme.primary,
                                unselectedColor = MaterialTheme.colorScheme.outline
                            )
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = option.label, style = MaterialTheme.typography.bodyLarge)
                            if (option.description != null) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = option.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("닫기") }
        }
    )
}

@Composable
private fun ApiKeyDialog(
    title: String,
    description: String,
    hint: String?,
    currentKey: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var key by remember { mutableStateOf(currentKey) }
    var showKey by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text(title) },
        text = {
            Column {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (hint != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text("API 키") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    visualTransformation = if (showKey) VisualTransformation.None
                    else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                imageVector = if (showKey) AppIcons.VisibilityOff else AppIcons.Visibility,
                                contentDescription = if (showKey) "키 숨기기" else "키 보기",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(key) }) { Text("저장") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("취소") }
        }
    )
}

// ===== 도우미 =====

private val LANGUAGES = listOf(
    "en" to "영어",
    "ko" to "한국어",
    "ja" to "일본어",
    "zh" to "중국어",
    "es" to "스페인어",
    "fr" to "프랑스어",
    "de" to "독일어"
)

private fun formatSize(bytes: Long): String {
    return when {
        bytes >= 1024 * 1024 * 1024 -> "%.1f GB".format(bytes / (1024.0 * 1024 * 1024))
        bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
        bytes >= 1024 -> "%.1f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }
}

private fun getLanguageName(code: String): String =
    LANGUAGES.firstOrNull { it.first == code }?.second ?: code
