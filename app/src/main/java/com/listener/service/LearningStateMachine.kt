package com.listener.service

import com.listener.domain.model.LearningSettings
import com.listener.domain.model.LearningState
import com.listener.domain.model.PlayMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 학습 상태 전환을 관리하는 상태 머신
 *
 * 개선사항:
 * 1. 일시정지 후 재개 시 정확한 위치 복원
 * 2. chunk 변경 시 현재 반복 횟수 리셋
 * 3. HARD 모드에서 녹음 실패 시 graceful 처리
 * 4. 상태 변경 이벤트 콜백 추가
 */
@Singleton
class LearningStateMachine @Inject constructor() {

    private val _state = MutableStateFlow<LearningState>(LearningState.Idle)
    val state: StateFlow<LearningState> = _state.asStateFlow()

    private var currentRepeat = 1
    private var settings = LearningSettings()
    private var previousState: LearningState = LearningState.Idle

    // 일시정지 시 재생 위치 저장 (ms)
    private var pausedPositionMs: Long = 0L

    // B1: Gap 중 일시정지 시 남은 Gap 시간 (ms)
    private var pausedGapTimeMs: Long = 0L
    private var wasInGapState: Boolean = false

    // 현재 chunk 인덱스
    private var currentChunkIndex: Int = 0

    // 상태 변경 콜백
    private var onStateChangeListener: ((oldState: LearningState, newState: LearningState) -> Unit)? = null

    fun updateSettings(newSettings: LearningSettings) {
        val oldMode = settings.playMode
        settings = newSettings
        if (oldMode != newSettings.playMode) {
            normalizeStateForPlayMode(newSettings.playMode)
        }
    }

    /**
     * PlayMode 변경 시 현재 상태를 새 모드에 맞게 정규화
     * LR↔LRLR↔NORMAL 모드 전환 시 상태 매핑
     */
    private fun normalizeStateForPlayMode(newMode: PlayMode) {
        val currentState = _state.value

        // 일시정지 중에 모드를 바꾸면 재개할 때 돌아갈 상태도 새 모드에 맞춰야 함
        // (안 하면 LRLR 모드에서 LR의 Gap으로 재개돼 Gap 타이머만 끝없이 반복됨)
        if (currentState == LearningState.Paused) {
            val mapped = mapStateForMode(previousState, newMode).let {
                // 재개할 곳이 없어지면(Idle) 현재 청크를 처음부터 다시 듣기
                if (it == LearningState.Idle) firstPlayingState(newMode) else it
            }
            if (mapped != previousState) {
                previousState = mapped
                if (!isGapState(mapped)) {
                    wasInGapState = false
                    pausedGapTimeMs = 0L
                }
            }
            return
        }

        val newState = mapStateForMode(currentState, newMode)
        if (newState != currentState) {
            setState(newState)
        }
    }

    private fun firstPlayingState(mode: PlayMode): LearningState =
        if (mode == PlayMode.LRLR) LearningState.PlayingFirst else LearningState.Playing

    private fun mapStateForMode(state: LearningState, newMode: PlayMode): LearningState =
        when (newMode) {
            PlayMode.NORMAL -> when (state) {
                is LearningState.Playing,
                is LearningState.PlayingFirst,
                is LearningState.PlayingSecond -> LearningState.Playing
                is LearningState.Gap,
                is LearningState.GapWithRecording,
                is LearningState.PlaybackRecording -> LearningState.Idle
                else -> state
            }
            PlayMode.LR -> when (state) {
                is LearningState.Playing,
                is LearningState.PlayingFirst,
                is LearningState.PlayingSecond -> LearningState.Playing
                is LearningState.GapWithRecording -> LearningState.Gap
                is LearningState.PlaybackRecording -> LearningState.Idle
                else -> state
            }
            PlayMode.LRLR -> when (state) {
                is LearningState.Playing -> LearningState.PlayingFirst
                is LearningState.Gap -> LearningState.GapWithRecording
                else -> state
            }
        }

    /**
     * 상태 변경 리스너 설정
     */
    fun setOnStateChangeListener(listener: ((LearningState, LearningState) -> Unit)?) {
        onStateChangeListener = listener
    }

    private fun setState(newState: LearningState) {
        val oldState = _state.value
        _state.value = newState
        onStateChangeListener?.invoke(oldState, newState)
    }

    fun play() {
        when (settings.playMode) {
            PlayMode.NORMAL -> setState(LearningState.Playing)
            PlayMode.LR -> setState(LearningState.Playing)
            PlayMode.LRLR -> setState(LearningState.PlayingFirst)
        }
        currentRepeat = 1
        pausedPositionMs = 0L
    }

    /**
     * 일시정지 (현재 재생 위치 저장)
     * @param currentPositionMs 현재 재생 위치 (ms)
     */
    fun pause(currentPositionMs: Long = 0L) {
        previousState = _state.value
        pausedPositionMs = currentPositionMs
        setState(LearningState.Paused)
    }

    /**
     * 재개
     * @return 일시정지 시 저장된 재생 위치 (ms)
     */
    fun resume(): Long {
        if (_state.value == LearningState.Paused) {
            setState(previousState)
        }
        return pausedPositionMs
    }

    /**
     * B1: Gap 중 일시정지 (남은 Gap 시간 저장)
     * @param remainingGapTimeMs 남은 Gap 시간 (ms)
     */
    fun pauseWithGapTime(remainingGapTimeMs: Long) {
        previousState = _state.value
        wasInGapState = isGapState(previousState)
        pausedGapTimeMs = if (wasInGapState) remainingGapTimeMs else 0L
        pausedPositionMs = 0L  // Gap 상태에서는 position 불필요
        setState(LearningState.Paused)
    }

    /**
     * B1: Gap 정보와 함께 재개
     * @return 재개 정보 (Gap 여부, 남은 시간)
     */
    fun resumeWithGapInfo(): ResumeResult {
        if (_state.value != LearningState.Paused) {
            return ResumeResult(wasInGap = false, remainingGapTimeMs = 0L)
        }

        setState(previousState)
        return ResumeResult(
            wasInGap = wasInGapState,
            remainingGapTimeMs = if (wasInGapState) pausedGapTimeMs else 0L
        )
    }

    /**
     * Gap 상태인지 확인
     */
    private fun isGapState(state: LearningState): Boolean {
        return state == LearningState.Gap || state == LearningState.GapWithRecording
    }

    fun stop() {
        setState(LearningState.Idle)
        currentRepeat = 1
        pausedPositionMs = 0L
    }

    /**
     * chunk 변경 시 호출 - 반복 횟수 리셋
     * @param newChunkIndex 새로운 chunk 인덱스
     */
    fun onChunkChanged(newChunkIndex: Int) {
        currentChunkIndex = newChunkIndex
        currentRepeat = 1
        pausedPositionMs = 0L
        // 상태는 유지하되 반복 횟수만 리셋
    }

    fun onPlaybackComplete(): TransitionResult {
        return when (settings.playMode) {
            PlayMode.NORMAL -> handleNormalModeComplete()
            PlayMode.LR -> handleLRModeComplete()
            PlayMode.LRLR -> handleLRLRModeComplete()
        }
    }

    /**
     * 녹음 실패 시 처리
     * LRLR 모드에서 녹음 실패 시 LR 모드로 전환
     */
    fun onRecordingFailed(): TransitionResult {
        return when (_state.value) {
            is LearningState.Recording -> {
                // NORMAL 모드: 녹음 실패 시 Gap으로 전환
                setState(LearningState.Gap)
                TransitionResult.Continue
            }
            is LearningState.GapWithRecording -> {
                // LRLR 모드: 녹음 실패 시 LR 모드로 전환하고 Gap 상태로 변경
                settings = settings.copy(playMode = PlayMode.LR)
                setState(LearningState.Gap)
                TransitionResult.SwitchToLRMode
            }
            else -> TransitionResult.Continue
        }
    }

    /**
     * Normal 모드: 공백 없이 반복 재생
     */
    private fun handleNormalModeComplete(): TransitionResult {
        return when (_state.value) {
            is LearningState.Playing -> {
                if (currentRepeat < settings.repeatCount) {
                    currentRepeat++
                    setState(LearningState.Playing)
                    TransitionResult.Continue
                } else {
                    currentRepeat = 1
                    setState(LearningState.Idle)
                    TransitionResult.NextChunk
                }
            }
            else -> TransitionResult.Continue
        }
    }

    /**
     * L/R 모드: Listen → Gap → 반복
     */
    private fun handleLRModeComplete(): TransitionResult {
        return when (_state.value) {
            is LearningState.Playing -> {
                setState(LearningState.Gap)
                TransitionResult.Continue
            }
            is LearningState.Gap -> {
                if (currentRepeat < settings.repeatCount) {
                    currentRepeat++
                    setState(LearningState.Playing)
                    TransitionResult.Continue
                } else {
                    currentRepeat = 1
                    setState(LearningState.Idle)
                    TransitionResult.NextChunk
                }
            }
            else -> TransitionResult.Continue
        }
    }

    /**
     * L/R/LR 모드: Listen → Gap+Recording → Listen → Playback → 반복
     */
    private fun handleLRLRModeComplete(): TransitionResult {
        return when (_state.value) {
            is LearningState.PlayingFirst -> {
                setState(LearningState.GapWithRecording)
                TransitionResult.Continue
            }
            is LearningState.GapWithRecording -> {
                setState(LearningState.PlayingSecond)
                TransitionResult.Continue
            }
            is LearningState.PlayingSecond -> {
                setState(LearningState.PlaybackRecording)
                TransitionResult.Continue
            }
            is LearningState.PlaybackRecording -> {
                if (currentRepeat < settings.repeatCount) {
                    currentRepeat++
                    setState(LearningState.PlayingFirst)
                    TransitionResult.Continue
                } else {
                    currentRepeat = 1
                    setState(LearningState.Idle)
                    TransitionResult.NextChunk
                }
            }
            else -> TransitionResult.Continue
        }
    }

    fun getCurrentRepeat(): Int = currentRepeat
    fun getSettings(): LearningSettings = settings
    fun getCurrentChunkIndex(): Int = currentChunkIndex
    fun getPausedPositionMs(): Long = pausedPositionMs
}

sealed class TransitionResult {
    data object Continue : TransitionResult()
    data object NextChunk : TransitionResult()
    data object PreviousChunk : TransitionResult()
    data object Stop : TransitionResult()
    data object SkipRecordingPlayback : TransitionResult() // 녹음 실패 시 녹음 재생 건너뜀
    data object SwitchToLRMode : TransitionResult() // 녹음 실패 시 LRLR → LR 모드 전환
}

/**
 * B1: 재개 결과 정보
 * @param wasInGap Gap 상태에서 일시정지되었는지 여부
 * @param remainingGapTimeMs 남은 Gap 시간 (ms)
 */
data class ResumeResult(
    val wasInGap: Boolean,
    val remainingGapTimeMs: Long
)
