package com.listener.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.util.Log
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.listener.MainActivity
import com.listener.data.local.db.dao.RecentLearningDao
import com.listener.data.local.db.entity.RecentLearningEntity
import com.listener.domain.model.Chunk
import com.listener.domain.model.LearningSettings
import com.listener.domain.model.LearningState
import com.listener.domain.model.PlaybackState
import com.listener.domain.model.PlayMode
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject

@AndroidEntryPoint
class PlaybackService : MediaSessionService() {

    @Inject
    lateinit var stateMachine: LearningStateMachine

    @Inject
    lateinit var recordingManager: RecordingManager

    @Inject
    lateinit var recentLearningDao: RecentLearningDao

    @Inject
    lateinit var settingsRepository: com.listener.data.repository.SettingsRepository

    @Inject
    lateinit var localFileDao: com.listener.data.local.db.dao.LocalFileDao

    private var mediaSession: MediaSession? = null
    private var player: ExoPlayer? = null
    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    // Binder for local service binding
    private val binder = LocalBinder()

    inner class LocalBinder : android.os.Binder() {
        fun getService(): PlaybackService = this@PlaybackService
    }

    override fun onBind(intent: android.content.Intent?): android.os.IBinder {
        super.onBind(intent)
        return binder
    }

    private var chunks: List<Chunk> = emptyList()
    private var currentChunkIndex = 0
    private var sourceId = ""
    private var audioUri = ""
    private var gapJob: Job? = null
    private var recordingJob: Job? = null  // startRecordingWithGap의 Job 추적
    private var userRecordingJob: Job? = null  // 녹음 재생 Job 추적
    private var isUserRecordingLoaded = false  // player에 원본 대신 내 녹음 파일이 로드됨

    // B1: Gap 타이머 시작 시간 및 전체 시간 (pause/resume용)
    private var gapStartTimeMs: Long = 0L
    private var gapTotalDurationMs: Long = 0L

    // Navigation mutex to serialize chunk navigation operations
    // Prevents race conditions when rapidly calling nextChunk/previousChunk/seekToChunk
    private val navigationMutex = Mutex()

    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    // Handler-based position monitoring (replaces busy-loop polling)
    private val positionHandler = Handler(Looper.getMainLooper())
    private var currentChunkEndMs: Long = 0L
    private var isMonitoringActive = false
    private val positionMonitorRunnable = object : Runnable {
        override fun run() {
            if (!isMonitoringActive) return

            val currentPosition = player?.currentPosition ?: 0L
            val isPlaying = player?.isPlaying == true

            if (currentPosition >= currentChunkEndMs && isPlaying) {
                player?.pause()
                onChunkPlaybackComplete()
            } else {
                // 버퍼링 중이어도 계속 모니터링
                positionHandler.postDelayed(this, POSITION_CHECK_INTERVAL_MS)
            }
        }
    }

    companion object {
        private const val POSITION_CHECK_INTERVAL_MS = 30L
        const val CHANNEL_ID = "listener_playback"
        const val NOTIFICATION_ID = 1
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()

        // 1. NotificationProvider 먼저 설정 (MediaSession 전에!)
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelId(CHANNEL_ID)
                .setNotificationId(NOTIFICATION_ID)
                .build()
        )

        // 2. 오디오 포커스 설정 (ExoPlayer Best Practice)
        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .setUsage(C.USAGE_MEDIA)
            .build()

        player = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                addListener(playerListener)
            }

        // 3. PendingIntent + MediaSession
        val pendingIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        mediaSession = MediaSession.Builder(this, SessionPlayer(player!!))
            .setSessionActivity(pendingIntent)
            .setCallback(mediaSessionCallback)
            .build()

        // 설정 "블루투스 마이크로 녹음"을 녹음기에 반영
        serviceScope.launch {
            settingsRepository.settings.collect { recordingManager.preferBluetoothMic = it.bluetoothMicEnabled }
        }
    }

    /**
     * C2: MediaSession 콜백 - 알림/잠금화면 컨트롤 처리
     *
     * Media3 MediaSession.Callback은 다음을 처리:
     * - onPlaybackResumption: 재생 재개 시 호출
     * - onMediaButtonEvent: 미디어 버튼 이벤트 처리
     *
     * 참고: 기본적인 play/pause는 Player가 자동 처리
     * skip next/previous는 Player.Commands에 포함되면 자동 처리됨
     */
    private val mediaSessionCallback = object : MediaSession.Callback {
        // 기본 구현 사용 (play/pause 자동 처리)
        // 추가 커스텀 동작이 필요하면 여기에 오버라이드
    }

    /**
     * 알림/잠금화면/이어폰 버튼을 학습 로직으로 연결하는 Player 래퍼
     * - ExoPlayer를 직접 재생/정지하면 청크 끝 감시와 상태 머신이 어긋남
     * - 이전/다음 버튼은 청크 이동으로 동작
     */
    @OptIn(UnstableApi::class)
    private inner class SessionPlayer(exo: ExoPlayer) : ForwardingPlayer(exo) {
        override fun play() {
            when (stateMachine.state.value) {
                LearningState.Paused -> this@PlaybackService.resume()
                LearningState.Idle -> this@PlaybackService.play()
                // Gap/녹음 중엔 ExoPlayer가 멈춰 있어 알림에 "재생"이 보이지만 학습은 진행 중 → 누르면 일시정지
                else -> if (stateMachine.state.value.isPlayerIdleByDesign()) {
                    this@PlaybackService.pause()
                } else if (!wrappedPlayer.isPlaying) {
                    wrappedPlayer.play()
                }
            }
        }

        override fun pause() {
            this@PlaybackService.pause()
        }

        override fun seekToNext() = nextChunk()
        override fun seekToNextMediaItem() = nextChunk()
        override fun seekToPrevious() = previousChunk()
        override fun seekToPreviousMediaItem() = previousChunk()

        override fun getAvailableCommands(): Player.Commands =
            super.getAvailableCommands().buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .build()

        override fun isCommandAvailable(command: Int): Boolean = when (command) {
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> true
            else -> super.isCommandAvailable(command)
        }
    }

    override fun onStartCommand(intent: android.content.Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onDestroy() {
        Log.d("PlaybackService", "onDestroy: Cleaning up service")

        // A3: 진행 상황 저장 (serviceScope 취소 전에 실행)
        saveProgressSync()

        // 모든 진행 중인 작업 취소
        gapJob?.cancel()
        recordingJob?.cancel()
        userRecordingJob?.cancel()
        stopPositionMonitoring()

        // BUG-H4 Fix: 녹음 중이면 강제 중지 및 정리
        // forceStopRecording()은 동기적으로 실행되어 onDestroy 완료 전 정리됨
        recordingManager.forceStopRecording()

        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        serviceScope.cancel()
        super.onDestroy()
    }

    fun setContent(
        sourceId: String,
        audioUri: String,
        chunks: List<Chunk>,
        settings: LearningSettings,
        title: String = "",
        subtitle: String = "",
        artworkUrl: String? = null,
        startChunkIndex: Int = 0,
        autoPlay: Boolean = false
    ) {
        // 이전 콘텐츠의 Gap 타이머/녹음/청크 끝 감시가 새 콘텐츠에 끼어들지 않도록 정리
        val cleanup = detachPendingOperations()
        serviceScope.launch {
            cleanup()
            // 녹음은 보관하지 않음 — 다른 항목으로 넘어가면 이전 녹음은 지움
            recordingManager.clearRecordings(exceptSourceId = sourceId)
        }
        player?.pause()
        stateMachine.stop()

        val startIndex = startChunkIndex.coerceIn(0, maxOf(0, chunks.size - 1))
        this.sourceId = sourceId
        this.audioUri = audioUri
        this.chunks = chunks
        this.currentChunkIndex = startIndex
        stateMachine.updateSettings(settings)
        stateMachine.onChunkChanged(startIndex)

        updatePlaybackState {
            copy(
                sourceId = sourceId,
                isPlaying = false,
                learningState = LearningState.Idle,
                currentChunkIndex = startIndex,
                totalChunks = chunks.size,
                settings = settings,
                title = title,
                subtitle = subtitle,
                artworkUrl = artworkUrl,
                error = null,  // A4: 새 콘텐츠 로드 시 에러 초기화
                contentComplete = false  // D1: 새 콘텐츠 로드 시 완료 플래그 리셋
            )
        }
        // 연 순간부터 '최근에 들은 항목' (홈 맨 위 카드, 7일 정리 기준 날짜 갱신)
        saveProgress()

        // MediaMetadata 포함한 MediaItem 생성 (알림에 제목/아트워크 표시)
        val mediaMetadata = MediaMetadata.Builder()
            .setTitle(title.ifEmpty { "Listener" })
            .setSubtitle(subtitle)
            .apply {
                if (!artworkUrl.isNullOrEmpty()) {
                    setArtworkUri(Uri.parse(artworkUrl))
                }
            }
            .build()

        val mediaItem = MediaItem.Builder()
            .setUri(audioUri)
            .setMediaMetadata(mediaMetadata)
            .build()

        player?.setMediaItem(mediaItem)
        player?.prepare()
        chunks.getOrNull(startIndex)?.let { player?.seekTo(it.startMs) }
        isUserRecordingLoaded = false

        if (autoPlay) play()
    }

    fun play() {
        if (chunks.isEmpty()) return
        stateMachine.play()
        playCurrentChunk()
        updatePlaybackState {
            copy(isPlaying = true, learningState = stateMachine.state.value, contentComplete = false)
        }
    }

    fun pause() {
        val stateBeforePause = stateMachine.state.value
        if (stateBeforePause == LearningState.Paused) return

        // B1: Gap 중이면 남은 시간 계산 (Gap 타이머 / 녹음+Gap 타이머 공통)
        val remainingGapTime = remainingGapTimeMs()

        gapJob?.cancel()
        gapJob = null
        // 참조는 남겨둠: 청크 이동 시 cancelPendingOperations()가 join으로 종료를 기다릴 수 있도록
        recordingJob?.cancel()
        // 녹음 재생 대기 Job이 player 일시정지를 "재생 완료"로 오인하지 않도록 취소
        userRecordingJob?.cancel()
        stopPositionMonitoring()

        // 현재 재생 위치 저장 (HIGH 버그 수정)
        val currentPosition = player?.currentPosition ?: 0L
        player?.pause()

        // B1: Gap 상태면 남은 시간 저장, 아니면 재생 위치 저장
        when (stateBeforePause) {
            LearningState.Gap -> stateMachine.pauseWithGapTime(remainingGapTime)
            LearningState.GapWithRecording -> {
                // B2: 녹음도 함께 일시정지 (재개 시 같은 파일에 이어서 녹음)
                if (recordingManager.isCurrentlyRecording()) {
                    recordingManager.pauseRecording()
                }
                stateMachine.pauseWithGapTime(remainingGapTime)
            }
            else -> stateMachine.pause(currentPosition)
        }

        updatePlaybackState { copy(isPlaying = false, learningState = LearningState.Paused) }
    }

    fun resume() {
        // B1: Gap 정보와 함께 재개
        val resumeResult = stateMachine.resumeWithGapInfo()

        when (stateMachine.state.value) {
            is LearningState.Gap -> {
                // B1: 남은 Gap 시간부터 타이머 재개
                startGapTimer(resumeResult.remainingGapTimeOrNull())
            }
            is LearningState.GapWithRecording -> {
                // 녹음 없이 Gap 타이머만 돌리면 LRLR 순서가 깨지므로 녹음+Gap으로 재개
                val continueRecording = when {
                    recordingManager.isPaused() -> recordingManager.resumeRecording()
                    else -> recordingManager.isCurrentlyRecording()
                }
                startRecordingWithGap(
                    remainingTimeMs = resumeResult.remainingGapTimeOrNull(),
                    continueExistingRecording = continueRecording
                )
            }
            is LearningState.PlaybackRecording -> {
                // 내 녹음 재생 중 일시정지했던 위치부터 다시 재생
                playUserRecording(startPositionMs = stateMachine.getPausedPositionMs())
            }
            else -> {
                val resumePosition = stateMachine.getPausedPositionMs()
                // BUG-H2 Fix: 청크 변경 후 resume 시 위치 검증
                // 저장된 위치가 현재 청크 범위 내에 있는지 확인
                val currentChunk = chunks.getOrNull(currentChunkIndex)
                val validPosition = if (currentChunk != null && resumePosition > 0) {
                    // 위치가 현재 청크 범위 내에 있는지 검증
                    if (resumePosition >= currentChunk.startMs && resumePosition <= currentChunk.endMs) {
                        resumePosition
                    } else {
                        // 범위 밖이면 청크 시작점부터 (PR-7 요구사항)
                        Log.d("PlaybackService", "resume: Position $resumePosition out of chunk bounds [${currentChunk.startMs}, ${currentChunk.endMs}], starting from beginning")
                        currentChunk.startMs
                    }
                } else {
                    currentChunk?.startMs ?: 0L
                }

                ensurePrepared()
                if (validPosition > 0) {
                    player?.seekTo(validPosition)
                }
                player?.play()
                startPositionMonitoring()
            }
        }
        updatePlaybackState { copy(isPlaying = true, learningState = stateMachine.state.value) }
    }

    fun nextChunk() {
        serviceScope.launch {
            navigationMutex.withLock {
                if (currentChunkIndex < chunks.size - 1) {
                    // 청크 이동은 즉시, 이전 청크의 녹음 정리는 뒤에서
                    val cleanup = detachPendingOperations()
                    currentChunkIndex++
                    stateMachine.onChunkChanged(currentChunkIndex)  // 반복 카운터 리셋
                    stateMachine.stop()
                    stateMachine.play()
                    playCurrentChunk()
                    updatePlaybackState {
                        copy(
                            currentChunkIndex = this@PlaybackService.currentChunkIndex,
                            learningState = stateMachine.state.value,
                            contentComplete = false
                        )
                    }
                    saveProgress()
                    serviceScope.launch { cleanup() }
                }
            }
        }
    }

    fun previousChunk() {
        serviceScope.launch {
            navigationMutex.withLock {
                if (currentChunkIndex > 0) {
                    // 청크 이동은 즉시, 이전 청크의 녹음 정리는 뒤에서
                    val cleanup = detachPendingOperations()
                    currentChunkIndex--
                    stateMachine.onChunkChanged(currentChunkIndex)  // 반복 카운터 리셋
                    stateMachine.stop()
                    stateMachine.play()
                    playCurrentChunk()
                    updatePlaybackState {
                        copy(
                            currentChunkIndex = this@PlaybackService.currentChunkIndex,
                            learningState = stateMachine.state.value,
                            contentComplete = false
                        )
                    }
                    saveProgress()
                    serviceScope.launch { cleanup() }
                }
            }
        }
    }

    /**
     * 청크 재계산(설정 변경) 후 재생 중인 콘텐츠의 청크 교체
     * - 현재 듣던 위치를 담은 새 청크로 인덱스를 옮김
     * - 학습 진행 중이면 그 청크를 처음부터 다시 재생 (텍스트-음성 싱크 유지)
     */
    fun updateChunks(newChunks: List<Chunk>) {
        if (newChunks.isEmpty() || newChunks == chunks) return
        serviceScope.launch {
            navigationMutex.withLock {
                val anchorMs = chunks.getOrNull(currentChunkIndex)?.startMs ?: 0L
                val newIndex = newChunks.indexOfLast { it.startMs <= anchorMs }.coerceAtLeast(0)
                val state = stateMachine.state.value
                val wasActive = state != LearningState.Idle && state != LearningState.Paused

                val cleanup = detachPendingOperations()
                chunks = newChunks
                currentChunkIndex = newIndex
                stateMachine.onChunkChanged(newIndex)
                if (wasActive) {
                    stateMachine.stop()
                    stateMachine.play()
                    playCurrentChunk()
                } else if (state == LearningState.Paused) {
                    // 재개 시 새 청크 처음부터 (resume이 범위 밖 위치를 청크 시작으로 보정)
                    stateMachine.stop()
                    player?.pause()
                }
                updatePlaybackState {
                    copy(
                        currentChunkIndex = newIndex,
                        totalChunks = newChunks.size,
                        isPlaying = wasActive,
                        learningState = stateMachine.state.value,
                        contentComplete = false
                    )
                }
                saveProgress()
                serviceScope.launch { cleanup() }
            }
        }
    }

    fun seekToChunk(index: Int) {
        serviceScope.launch {
            navigationMutex.withLock {
                if (index in chunks.indices) {
                    // 청크 이동은 즉시, 이전 청크의 녹음 정리는 뒤에서
                    val cleanup = detachPendingOperations()
                    currentChunkIndex = index
                    stateMachine.onChunkChanged(currentChunkIndex)  // 반복 카운터 리셋
                    stateMachine.stop()
                    stateMachine.play()
                    playCurrentChunk()
                    updatePlaybackState {
                        copy(
                            currentChunkIndex = this@PlaybackService.currentChunkIndex,
                            learningState = stateMachine.state.value,
                            contentComplete = false
                        )
                    }
                    saveProgress()
                    serviceScope.launch { cleanup() }
                }
            }
        }
    }

    fun updateSettings(settings: LearningSettings) {
        val oldMode = stateMachine.getSettings().playMode
        val newMode = settings.playMode

        // LRLR에서 다른 모드로 전환 시 녹음 관련 작업 취소
        if (oldMode == PlayMode.LRLR && newMode != PlayMode.LRLR) {
            serviceScope.launch {
                recordingJob?.cancel()
                recordingJob = null
                userRecordingJob?.cancel()
                userRecordingJob = null
                if (recordingManager.isCurrentlyRecording()) {
                    recordingManager.stopRecording()
                    recordingManager.deleteRecording(sourceId, currentChunkIndex)
                }
            }
        }

        stateMachine.updateSettings(settings)
        updatePlaybackState { copy(settings = settings) }

        // 진행 중에 모드가 바뀌면 Gap/녹음 단계가 새 모드와 맞지 않아 멈출 수 있음 → 현재 청크를 새 모드로 다시 시작
        val state = stateMachine.state.value
        if (oldMode != newMode && state != LearningState.Idle && state != LearningState.Paused) {
            serviceScope.launch {
                navigationMutex.withLock {
                    val cleanup = detachPendingOperations()
                    stateMachine.onChunkChanged(currentChunkIndex)
                    stateMachine.stop()
                    stateMachine.play()
                    playCurrentChunk()
                    updatePlaybackState { copy(isPlaying = true, learningState = stateMachine.state.value) }
                    serviceScope.launch { cleanup() }
                }
            }
        }
    }

    private fun playCurrentChunk() {
        val chunk = chunks.getOrNull(currentChunkIndex) ?: return
        // 녹음 재생 중 일시정지 후 청크 이동 시 원본 오디오로 복원
        if (isUserRecordingLoaded) {
            player?.setMediaItem(MediaItem.fromUri(audioUri))
            player?.prepare()
            isUserRecordingLoaded = false
        }
        currentChunkEndMs = chunk.endMs
        ensurePrepared()
        player?.seekTo(chunk.startMs)
        player?.play()
        startPositionMonitoring()
    }

    /**
     * 재생 오류(파일 읽기 실패 등)가 한 번 나면 ExoPlayer는 IDLE에 머물러 play()를 불러도 소리가 나지 않음
     * → 재생 전에 다시 준비시키고 남아 있던 오류 표시를 지운다
     */
    private fun ensurePrepared() {
        val p = player ?: return
        if (p.playbackState == Player.STATE_IDLE && p.mediaItemCount > 0) {
            Log.w("PlaybackService", "Player was idle (previous error?), re-preparing")
            p.prepare()
            if (_playbackState.value.error != null) updatePlaybackState { copy(error = null) }
        }
    }

    private fun startPositionMonitoring() {
        stopPositionMonitoring()
        isMonitoringActive = true
        positionHandler.postDelayed(positionMonitorRunnable, POSITION_CHECK_INTERVAL_MS)
    }

    private fun stopPositionMonitoring() {
        isMonitoringActive = false
        positionHandler.removeCallbacks(positionMonitorRunnable)
    }

    /**
     * 청크 전환 시 진행 중인 모든 비동기 작업 취소 및 대기
     * - Gap 타이머 취소
     * - 녹음+Gap 타이머 취소 + 완료 대기 (join)
     * - 녹음 재생 Job 취소 + 완료 대기 (join)
     * - 진행 중인 녹음 중지 (동기적 대기)
     * - 위치 모니터링 중지
     *
     * CRITICAL: recordingJob?.join()을 통해 취소된 Job이 완전히 종료될 때까지 대기
     * 이를 통해 경합 조건 방지 (5-10% 확률로 발생하던 녹음 저장 오류 해결)
     *
     * BUG-C4 Fix: PlaybackController에서 호출 가능하도록 suspend fun으로 노출
     */
    /**
     * 진행 중인 작업을 즉시 멈추고, 녹음 정리(stop + 불완전 파일 삭제)는 반환된 함수로 미룸
     * - 청크 이동이 MediaRecorder 정지를 기다리지 않도록 하기 위함
     * - 정리 작업은 취소된 Job이 끝나길 기다린 뒤 이전 청크의 녹음만 삭제
     */
    private fun detachPendingOperations(): suspend () -> Unit {
        gapJob?.cancel()
        gapJob = null
        gapStartTimeMs = 0L
        val oldRecordingJob = recordingJob?.also { it.cancel() }
        recordingJob = null
        val oldUserRecordingJob = userRecordingJob?.also { it.cancel() }
        userRecordingJob = null
        stopPositionMonitoring()

        val oldSourceId = sourceId
        val oldChunkIndex = currentChunkIndex
        return {
            oldRecordingJob?.join()
            oldUserRecordingJob?.join()
            // 그 사이 새 청크 녹음이 시작됐으면 건드리지 않음
            if (recordingManager.isRecordingFor(oldSourceId, oldChunkIndex)) {
                recordingManager.stopRecording()
                recordingManager.deleteRecording(oldSourceId, oldChunkIndex)
            }
        }
    }

    suspend fun cancelPendingOperations() {
        // Gap 타이머 취소
        gapJob?.cancel()
        gapJob = null

        // 녹음+Gap 타이머 취소 후 완료 대기 (CRITICAL: join으로 경합 방지)
        recordingJob?.let { job ->
            job.cancel()
            try {
                job.join()  // Job이 완전히 종료될 때까지 대기
            } catch (e: CancellationException) {
                // 정상 취소 - 무시
            }
        }
        recordingJob = null

        // 녹음 재생 Job 취소 후 완료 대기
        userRecordingJob?.let { job ->
            job.cancel()
            try {
                job.join()
            } catch (e: CancellationException) {
                // 정상 취소 - 무시
            }
        }
        userRecordingJob = null

        // 위치 모니터링 중지
        stopPositionMonitoring()

        // 진행 중인 녹음 동기적으로 중지 대기
        if (recordingManager.isCurrentlyRecording()) {
            recordingManager.stopRecording()  // suspend - 완료까지 대기
            // 불완전 녹음 삭제
            recordingManager.deleteRecording(sourceId, currentChunkIndex)
        }
    }

    private fun onChunkPlaybackComplete() {
        val result = stateMachine.onPlaybackComplete()
        updatePlaybackState { copy(learningState = stateMachine.state.value) }

        when (result) {
            is TransitionResult.Continue -> handleContinue()
            is TransitionResult.NextChunk -> {
                if (currentChunkIndex < chunks.size - 1) {
                    currentChunkIndex++
                    val newIndex = currentChunkIndex  // 로컬 변수로 캡처
                    stateMachine.play()
                    playCurrentChunk()
                    updatePlaybackState {
                        copy(
                            currentChunkIndex = newIndex,
                            learningState = stateMachine.state.value,
                            contentComplete = false
                        )
                    }
                    saveProgress()
                } else {
                    // D1: End of content - 플레이리스트 자동 전환을 위해 contentComplete 설정
                    stateMachine.stop()
                    updatePlaybackState {
                        copy(
                            isPlaying = false,
                            learningState = LearningState.Idle,
                            contentComplete = true  // D1: 콘텐츠 완료 시그널
                        )
                    }
                    saveProgress(finished = true)
                    Log.d("PlaybackService", "Content complete for sourceId=$sourceId")
                }
            }
            else -> {}
        }
    }

    private fun handleContinue() {
        when (stateMachine.state.value) {
            is LearningState.Gap -> startGapTimer()
            is LearningState.Recording -> startRecordingWithGap()
            is LearningState.GapWithRecording -> startRecordingWithGap()
            is LearningState.Playing, is LearningState.PlayingFirst, is LearningState.PlayingSecond -> {
                playCurrentChunk()
            }
            is LearningState.PlaybackRecording -> playUserRecording()
            else -> {}
        }
    }

    /**
     * B1: Gap 타이머 시작
     * @param remainingTimeMs 남은 시간 (null이면 전체 시간으로 시작)
     */
    private fun startGapTimer(remainingTimeMs: Long? = null) {
        gapJob?.cancel()  // 기존 타이머 취소 (중복 실행 방지)

        val chunk = chunks.getOrNull(currentChunkIndex) ?: return
        val fullGapDuration = (chunk.durationMs * (1 + stateMachine.getSettings().gapRatio)).toLong()
        val gapDuration = remainingTimeMs ?: fullGapDuration

        // B1: 타이머 시작 시간 및 전체 시간 기록
        gapStartTimeMs = SystemClock.elapsedRealtime()
        gapTotalDurationMs = gapDuration

        Log.d("PlaybackService", "startGapTimer: duration=${gapDuration}ms (remaining=${remainingTimeMs != null})")

        gapJob = serviceScope.launch {
            delay(gapDuration)
            gapStartTimeMs = 0L
            onChunkPlaybackComplete()
        }
    }

    /**
     * Gap 중 남은 시간 계산
     * - 녹음 시작 대기 중이라 타이머가 아직 시작 안 됐으면 전체 시간
     */
    private fun remainingGapTimeMs(): Long {
        if (gapStartTimeMs <= 0L) return gapTotalDurationMs
        val elapsed = SystemClock.elapsedRealtime() - gapStartTimeMs
        return maxOf(0L, gapTotalDurationMs - elapsed)
    }

    private fun ResumeResult.remainingGapTimeOrNull(): Long? =
        if (wasInGap) remainingGapTimeMs else null  // Gap 정보 없으면 처음부터

    /**
     * 녹음 + Gap 타이머 시작
     * @param remainingTimeMs 남은 시간 (null이면 전체 시간으로 시작)
     * @param continueExistingRecording true면 새로 녹음하지 않고 일시정지에서 재개된 녹음을 이어감
     */
    private fun startRecordingWithGap(
        remainingTimeMs: Long? = null,
        continueExistingRecording: Boolean = false
    ) {
        recordingJob?.cancel()  // 중복 실행 방지

        val chunk = chunks.getOrNull(currentChunkIndex) ?: return
        val fullGapDuration = (chunk.durationMs * (1 + stateMachine.getSettings().gapRatio)).toLong()
        val gapDuration = remainingTimeMs ?: fullGapDuration
        val targetChunkIndex = currentChunkIndex  // 현재 청크 인덱스 캡처

        // B1: 녹음 시작 전 일시정지돼도 남은 시간을 알 수 있도록 전체 시간 먼저 기록
        gapStartTimeMs = 0L
        gapTotalDurationMs = gapDuration

        // Job 저장하여 청크 전환 시 취소 가능하도록 함 (CRITICAL 버그 수정)
        recordingJob = serviceScope.launch {
            val success = continueExistingRecording ||
                recordingManager.startRecording(sourceId, targetChunkIndex)
            if (!success) {
                // 녹음 실패 시 불완전 파일 삭제 (MEDIUM 버그 수정)
                recordingManager.deleteRecording(sourceId, targetChunkIndex)
                // 녹음 실패 시 (권한 없음 등) LR 모드로 전환
                val result = stateMachine.onRecordingFailed()
                if (result == TransitionResult.SwitchToLRMode) {
                    // LR 모드로 전환됨 - UI 상태 업데이트
                    updatePlaybackState {
                        copy(
                            learningState = stateMachine.state.value,
                            settings = stateMachine.getSettings()
                        )
                    }
                } else {
                    updatePlaybackState { copy(learningState = stateMachine.state.value) }
                }
            }
            // 녹음 준비 시간은 Gap에서 제외하고 여기서부터 시간 측정
            gapStartTimeMs = SystemClock.elapsedRealtime()
            delay(gapDuration)
            gapStartTimeMs = 0L
            if (success) {
                recordingManager.stopRecording()
            }
            // 청크가 변경되지 않았을 때만 완료 처리
            if (currentChunkIndex == targetChunkIndex) {
                onChunkPlaybackComplete()
            }
        }
    }

    private fun playUserRecording(startPositionMs: Long = 0L) {
        val recordingPath = recordingManager.getRecordingPath(sourceId, currentChunkIndex)
        if (recordingPath != null) {
            Log.d("PlaybackService", "playUserRecording: $recordingPath")
            val originalAudioUri = audioUri
            val targetChunkIndex = currentChunkIndex  // 현재 청크 캡처

            player?.setMediaItem(MediaItem.fromUri(recordingPath))
            player?.prepare()
            isUserRecordingLoaded = true

            userRecordingJob = serviceScope.launch {
                try {
                    // Wait for player to be ready (prepare is async)
                    var waitCount = 0
                    while (player?.playbackState != Player.STATE_READY && waitCount < 100) {
                        delay(50)
                        waitCount++
                    }

                    if (player?.playbackState == Player.STATE_READY) {
                        if (startPositionMs > 0) {
                            player?.seekTo(startPositionMs)
                        }
                        player?.play()

                        // Wait for playback to start
                        var startWaitCount = 0
                        while (player?.isPlaying != true && startWaitCount < 50) {
                            delay(20)
                            startWaitCount++
                        }

                        // Wait for playback to complete, checking for chunk change
                        while (player?.isPlaying == true) {
                            delay(50)
                            // 청크 변경 체크
                            if (currentChunkIndex != targetChunkIndex) {
                                Log.d("PlaybackService", "Chunk changed during recording playback, aborting")
                                return@launch
                            }
                        }
                    }

                    // 같은 청크일 때만 원본 미디어 복원
                    if (currentChunkIndex == targetChunkIndex) {
                        player?.setMediaItem(MediaItem.fromUri(originalAudioUri))
                        player?.prepare()
                        isUserRecordingLoaded = false
                        onChunkPlaybackComplete()
                    }
                } finally {
                    // 일시정지 후 재개로 새 Job이 이미 할당됐으면 덮어쓰지 않음
                    if (userRecordingJob === coroutineContext[Job]) {
                        userRecordingJob = null
                    }
                }
            }
        } else {
            Log.d("PlaybackService", "playUserRecording: no recording found")
            onChunkPlaybackComplete()
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_IDLE -> updatePlaybackState { copy(isPlaying = false) }
                Player.STATE_BUFFERING -> { /* buffering */ }
                Player.STATE_READY -> { /* ready */ }
                Player.STATE_ENDED -> {
                    val wasMonitoring = isMonitoringActive
                    stopPositionMonitoring()
                    if (wasMonitoring && !isUserRecordingLoaded) {
                        // 마지막 청크 endMs가 실제 파일 길이 이상이면 위치 감시가 끝을 못 잡음 → 여기서 청크 완료 처리
                        onChunkPlaybackComplete()
                    } else if (!isUserRecordingLoaded) {
                        updatePlaybackState { copy(isPlaying = false, learningState = LearningState.Idle) }
                    }
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            // 버퍼링/prepare 중에도 재생 의도가 있으면 재생 중으로 표시
            updatePlaybackState { copy(isPlaying = isPlaying || player?.playWhenReady == true) }
        }

        override fun onPlayerError(error: PlaybackException) {
            // A4: 에러 메시지를 PlaybackState에 저장하여 UI에 표시
            val errorMessage = when (error.errorCode) {
                PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "오디오 파일을 찾을 수 없습니다"
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "네트워크 연결에 실패했습니다"
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "네트워크가 응답하지 않습니다"
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> "이 오디오는 재생할 수 없습니다"
                PlaybackException.ERROR_CODE_DECODING_FAILED -> "오디오 파일이 손상되었거나 지원하지 않는 형식입니다"
                else -> "오디오 재생 오류: ${error.message ?: "알 수 없는 오류"}"
            }
            Log.e("PlaybackService", "onPlayerError: $errorMessage (code=${error.errorCode})", error)
            updatePlaybackState { copy(isPlaying = false, error = errorMessage) }
        }
    }

    private fun updatePlaybackState(update: PlaybackState.() -> PlaybackState) {
        val newState = _playbackState.value.update()
        // Gap/녹음 중에는 player가 멈춰 있어도 학습은 진행 중
        // (isPlaying=false로 두면 재생 버튼이 play()를 호출해 Gap 타이머가 살아있는 채로 청크를 처음부터 재생)
        _playbackState.value = if (newState.learningState.isPlayerIdleByDesign()) {
            newState.copy(isPlaying = true)
        } else {
            newState
        }
    }

    private fun LearningState.isPlayerIdleByDesign(): Boolean = when (this) {
        LearningState.Gap,
        LearningState.GapWithRecording,
        LearningState.Recording,
        LearningState.PlaybackRecording -> true
        else -> false
    }

    fun hasRecordPermission(): Boolean {
        return recordingManager.hasRecordPermission()
    }

    /** 이어서 학습에 기록할 종류 (미디어 파일을 팟캐스트로 잘못 기록하던 문제) */
    private suspend fun sourceTypeOf(sourceId: String): String =
        if (localFileDao.getFile(sourceId) != null) "LOCAL_FILE" else "PODCAST_EPISODE"

    /** @param finished 끝까지 들었으면 true → ✓ 표시 (한 번 붙으면 다시 들어도 유지) */
    private fun saveProgress(finished: Boolean = false) {
        val state = _playbackState.value
        if (state.sourceId.isEmpty()) return

        serviceScope.launch {
            val wasCompleted = recentLearningDao.getRecentLearning(state.sourceId)?.completed == true
            recentLearningDao.upsertRecentLearning(
                RecentLearningEntity(
                    sourceId = state.sourceId,
                    sourceType = sourceTypeOf(state.sourceId),
                    title = state.title,
                    subtitle = state.subtitle,
                    currentChunkIndex = state.currentChunkIndex,
                    totalChunks = state.totalChunks,
                    thumbnailUrl = state.artworkUrl,
                    lastAccessedAt = System.currentTimeMillis(),
                    completed = finished || wasCompleted
                )
            )
        }
    }

    /**
     * A3: 동기적으로 진행 상황 저장 (onDestroy에서 사용)
     *
     * onDestroy에서 serviceScope 취소 전에 호출하여
     * 재생 진행 상황이 확실히 저장되도록 함
     */
    private fun saveProgressSync() {
        val state = _playbackState.value
        if (state.sourceId.isEmpty()) {
            Log.d("PlaybackService", "saveProgressSync: No content to save")
            return
        }

        try {
            runBlocking(Dispatchers.IO) {
                val wasCompleted = recentLearningDao.getRecentLearning(state.sourceId)?.completed == true
                recentLearningDao.upsertRecentLearning(
                    RecentLearningEntity(
                        sourceId = state.sourceId,
                        sourceType = sourceTypeOf(state.sourceId),
                        title = state.title,
                        subtitle = state.subtitle,
                        currentChunkIndex = state.currentChunkIndex,
                        totalChunks = state.totalChunks,
                        thumbnailUrl = state.artworkUrl,
                        lastAccessedAt = System.currentTimeMillis(),
                        completed = wasCompleted
                    )
                )
                Log.d("PlaybackService", "saveProgressSync: Saved progress - sourceId=${state.sourceId}, chunkIndex=${state.currentChunkIndex}")
            }
        } catch (e: Exception) {
            Log.e("PlaybackService", "saveProgressSync: Failed to save progress", e)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Playback",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Audio playback controls"
            }
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.createNotificationChannel(channel)
        }
    }
}
