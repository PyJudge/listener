package com.listener

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.listener.domain.repository.TranscriptionRepository
import com.listener.presentation.MainScreen
import com.listener.presentation.theme.ListenerTheme
import com.listener.service.RechunkOnStartupManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var rechunkOnStartupManager: RechunkOnStartupManager

    @Inject
    lateinit var transcriptionRepository: TranscriptionRepository

    @Inject
    lateinit var oneOffCleanupManager: com.listener.service.OneOffCleanupManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 플레이리스트에 없는 항목 중 7일 넘게 안 들은 것의 오디오·전사 정리
        if (savedInstanceState == null) oneOffCleanupManager.runInBackground()
        setContent {
            ListenerTheme {
                val isRechunking by rechunkOnStartupManager.isRechunking.collectAsStateWithLifecycle()

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    // 재계산 중에도 화면(탐색 상태)을 바꾸지 않고 위에 안내만 띄움
                    Box(modifier = Modifier.fillMaxSize()) {
                        MainScreen(transcriptionRepository = transcriptionRepository)
                        if (isRechunking) {
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .statusBarsPadding()
                                    .padding(top = 8.dp),
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                                shadowElevation = 4.dp
                            ) {
                                Text(
                                    text = "청크를 다시 나누는 중…",
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
