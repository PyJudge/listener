package com.listener.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.listener.ListenerApp
import com.listener.MainActivity
import com.listener.R
import com.listener.domain.repository.TranscriptionRepository
import com.listener.domain.repository.TranscriptionState
import com.listener.domain.repository.TranscriptionStep
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Foreground Service for background transcription
 * - Keeps CPU awake with WakeLock
 * - Shows progress notification
 * - Protected from system killing when app is in background
 */
@AndroidEntryPoint
class TranscriptionForegroundService : Service() {

    companion object {
        private const val TAG = "TranscriptionService"
        private const val NOTIFICATION_ID = 2001
        private val CHANNEL_ID = ListenerApp.CHANNEL_TRANSCRIPTION

        const val ACTION_START = "com.listener.action.START_TRANSCRIPTION"
        const val ACTION_CANCEL = "com.listener.action.CANCEL_TRANSCRIPTION"
        const val EXTRA_SOURCE_ID = "sourceId"
        const val EXTRA_LANGUAGE = "language"

        private const val WAKE_LOCK_TAG = "Listener::TranscriptionWakeLock"
        private const val WAKE_LOCK_TIMEOUT_MS = 30 * 60 * 1000L // 30 minutes

        fun createStartIntent(context: Context, sourceId: String, language: String): Intent {
            return Intent(context, TranscriptionForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_SOURCE_ID, sourceId)
                putExtra(EXTRA_LANGUAGE, language)
            }
        }

        fun createCancelIntent(context: Context): Intent {
            return Intent(context, TranscriptionForegroundService::class.java).apply {
                action = ACTION_CANCEL
            }
        }
    }

    @Inject
    lateinit var transcriptionRepository: TranscriptionRepository

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var transcriptionJob: Job? = null
    // 완료/오류 후 지연 종료 작업 (새 전사가 시작되면 취소해야 함)
    @Volatile private var stopJob: Job? = null
    // 이 서비스가 지금 보호하고 있는 전사의 sourceId
    private var currentSourceId: String? = null
    // 가장 최근 start 요청 id (오래된 stop 요청이 새 전사를 끊지 않도록)
    @Volatile private var lastStartId: Int = 0
    private var wakeLock: PowerManager.WakeLock? = null
    private var notificationManager: NotificationManager? = null

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "Service onCreate")
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // Notification channel is created in ListenerApp.onCreate()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "onStartCommand: action=${intent?.action}, startId=$startId")
        lastStartId = startId

        when (intent?.action) {
            ACTION_START -> {
                val sourceId = intent.getStringExtra(EXTRA_SOURCE_ID)
                val language = intent.getStringExtra(EXTRA_LANGUAGE)

                if (sourceId != null && language != null) {
                    startTranscription(sourceId, language)
                } else {
                    Log.e(TAG, "Missing sourceId or language")
                    stopSelf()
                }
            }
            ACTION_CANCEL -> {
                cancelTranscription()
            }
            else -> {
                Log.w(TAG, "Unknown action: ${intent?.action}")
                stopSelf()
            }
        }

        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        Log.d(TAG, "Service onDestroy")
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startTranscription(sourceId: String, language: String) {
        Log.i(TAG, "Foreground service started for transcription: sourceId=$sourceId")

        // 이전 전사의 지연 종료가 남아 있으면 취소 (새 전사가 보호 없이 돌지 않도록)
        stopJob?.cancel()
        stopJob = null
        currentSourceId = sourceId

        // Start foreground with initial notification
        startForeground(NOTIFICATION_ID, createNotification("준비 중...", 0))

        // Acquire wake lock to keep CPU running
        acquireWakeLock()

        // Cancel any existing observation job
        transcriptionJob?.cancel()

        // Observe transcription state and update notification
        // Note: The actual transcription is started by Repository, not here
        transcriptionJob = serviceScope.launch {
            var hasSeenProgress = false
            transcriptionRepository.transcriptionState.collect { state ->
                when (state) {
                    is TranscriptionState.InProgress -> {
                        if (state.sourceId != sourceId) return@collect
                        hasSeenProgress = true
                        val (stepText, progress) = getProgressInfo(state)
                        updateNotification(stepText, progress)
                    }
                    is TranscriptionState.Complete -> {
                        // 다른 소스(이전 실행)의 완료는 무시
                        if (state.sourceId != sourceId) {
                            Log.d(TAG, "Ignoring Complete for other source ${state.sourceId}")
                            return@collect
                        }
                        Log.i(TAG, "Transcription complete: ${state.chunkCount} chunks")
                        showCompletionNotification(state.chunkCount)
                        stopSelfDelayed()
                    }
                    is TranscriptionState.Error -> {
                        // 다른 소스(이전 실행)의 오류는 무시
                        if (state.sourceId != sourceId) {
                            Log.d(TAG, "Ignoring Error for other source ${state.sourceId}")
                            return@collect
                        }
                        Log.e(TAG, "Transcription error: ${state.message}")
                        showErrorNotification(state.message)
                        stopSelfDelayed()
                    }
                    TranscriptionState.Idle -> {
                        // Only stop if we've seen progress before (meaning transcription was cancelled)
                        // Ignore initial Idle state
                        if (hasSeenProgress) {
                            Log.d(TAG, "Transcription cancelled, stopping service")
                            stopSelfDelayed(keepNotification = false)
                        } else {
                            Log.d(TAG, "Initial Idle state, waiting for transcription to start")
                        }
                    }
                }
            }
        }
    }

    private fun cancelTranscription() {
        Log.i(TAG, "Cancelling transcription")
        stopJob?.cancel()
        transcriptionJob?.cancel()
        transcriptionRepository.cancelTranscription()
        releaseWakeLock()
        stopSelf()
    }

    /**
     * @param keepNotification true면 완료/오류 알림을 서비스 종료 후에도 남긴다
     */
    private fun stopSelfDelayed(keepNotification: Boolean = true) {
        stopJob?.cancel()
        val startIdAtSchedule = lastStartId
        // onStartCommand와 같은 메인 스레드에서 실행해 새 시작 요청과 경합하지 않게 한다
        stopJob = serviceScope.launch(Dispatchers.Main) {
            kotlinx.coroutines.delay(1000) // Short delay to ensure notification is shown
            if (startIdAtSchedule != lastStartId) {
                // 그 사이 새 전사 시작 요청이 왔으면 서비스를 유지한다
                Log.d(TAG, "Newer start request arrived, keeping service alive")
                return@launch
            }
            ServiceCompat.stopForeground(
                this@TranscriptionForegroundService,
                if (keepNotification) ServiceCompat.STOP_FOREGROUND_DETACH
                else ServiceCompat.STOP_FOREGROUND_REMOVE
            )
            releaseWakeLock()
            stopSelfResult(startIdAtSchedule)
        }
    }

    private fun getProgressInfo(state: TranscriptionState.InProgress): Pair<String, Int> {
        return when (state.step) {
            TranscriptionStep.DOWNLOADING -> {
                "다운로드 중..." to (state.downloadProgress * 100).toInt()
            }
            TranscriptionStep.PREPROCESSING -> {
                "압축 중..." to (state.preprocessProgress * 100).toInt()
            }
            TranscriptionStep.TRANSCRIBING -> {
                "전사 중..." to (state.transcriptionProgress * 100).toInt()
            }
            TranscriptionStep.PROCESSING -> {
                "청크 만드는 중..." to 95
            }
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock == null) {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                WAKE_LOCK_TAG
            ).apply {
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
            Log.d(TAG, "WakeLock acquired")
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let {
            if (it.isHeld) {
                it.release()
                Log.d(TAG, "WakeLock released")
            }
        }
        wakeLock = null
    }

    private fun createNotification(text: String, progress: Int): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val cancelIntent = PendingIntent.getService(
            this,
            1,
            createCancelIntent(this),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("전사")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setProgress(100, progress, progress == 0)
            .addAction(0, "취소", cancelIntent)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun updateNotification(text: String, progress: Int) {
        val notification = createNotification(text, progress)
        notificationManager?.notify(NOTIFICATION_ID, notification)
    }

    private fun showCompletionNotification(chunkCount: Int) {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("전사 완료")
            .setContentText("청크 ${chunkCount}개로 나눴습니다")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setAutoCancel(true)
            .build()
        notificationManager?.notify(NOTIFICATION_ID, notification)
    }

    private fun showErrorNotification(message: String) {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("전사 실패")
            .setContentText(message)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setAutoCancel(true)
            .build()
        notificationManager?.notify(NOTIFICATION_ID, notification)
    }
}
