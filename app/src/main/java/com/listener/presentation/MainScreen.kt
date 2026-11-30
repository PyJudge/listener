package com.listener.presentation

import com.listener.presentation.theme.AppIcons
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.listener.domain.repository.TranscriptionRepository
import com.listener.domain.repository.TranscriptionState
import com.listener.presentation.navigation.ListenerBottomBar
import com.listener.presentation.navigation.ListenerNavHost
import com.listener.presentation.navigation.Screen
import com.listener.presentation.player.MiniPlayer
import com.listener.presentation.player.PlayerViewModel

@Composable
fun MainScreen(
    playerViewModel: PlayerViewModel = hiltViewModel(),
    transcriptionRepository: TranscriptionRepository
) {
    val navController = rememberNavController()
    val playbackState by playerViewModel.playbackState.collectAsState()
    val transcriptionState by transcriptionRepository.transcriptionState.collectAsState()

    // FullScreenPlayer 화면에서는 미니 플레이어 숨김
    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentBackStackEntry?.destination?.route
    val isFullScreenPlayer = currentRoute?.startsWith("player/") == true

    val showMiniPlayer = (playbackState.isPlaying || playbackState.sourceId.isNotEmpty())
        && !isFullScreenPlayer

    // 전사 진행 중일 때 FAB 위치에 모래시계 표시
    val isOnTranscriptionScreen = currentRoute?.startsWith("transcription/") == true
    val isTranscribing = transcriptionState is TranscriptionState.InProgress && !isOnTranscriptionScreen
    val transcribingSourceId = (transcriptionState as? TranscriptionState.InProgress)?.sourceId

    Scaffold(
        bottomBar = {
            Column {
                // Mini Player
                AnimatedVisibility(
                    visible = showMiniPlayer,
                    enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                    // 전체 플레이어로 커질 때는 바로 숨김 — 같이 미끄러져 내려가면 아래 여백이 매 프레임 바뀌어
                    // 올라오는 플레이어 화면이 계속 다시 배치되며 버벅임
                    exit = if (isFullScreenPlayer) androidx.compose.animation.ExitTransition.None
                    else slideOutVertically(targetOffsetY = { it }) + fadeOut()
                ) {
                    MiniPlayer(
                        state = playbackState,
                        onPlayPause = { playerViewModel.togglePlayPause() },
                        onNext = { playerViewModel.nextChunk() },
                        onPrevious = { playerViewModel.previousChunk() },
                        onExpand = {
                            if (playbackState.sourceId.isNotEmpty()) {
                                navController.navigate(Screen.FullScreenPlayer.createRoute(playbackState.sourceId)) {
                                    launchSingleTop = true
                                }
                            }
                        }
                    )
                }

                // Bottom Navigation
                ListenerBottomBar(navController = navController)
            }
        },
        floatingActionButton = {
            // 전사 진행 중일 때만 모래시계 FAB 표시
            if (isTranscribing && transcribingSourceId != null) {
                FloatingActionButton(
                    onClick = {
                        navController.navigate(Screen.Transcription.createRoute(transcribingSourceId)) {
                            launchSingleTop = true
                        }
                    },
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary
                ) {
                    Icon(
                        imageVector = AppIcons.HourglassBottom,
                        contentDescription = "전사 중"
                    )
                }
            }
        }
    ) { paddingValues ->
        ListenerNavHost(
            navController = navController,
            // 위쪽 인셋은 각 화면이 직접 처리한다 (아트워크 톤이 상태바 아래까지 이어지도록)
            modifier = Modifier
                .padding(bottom = paddingValues.calculateBottomPadding())
                .consumeWindowInsets(WindowInsets.navigationBars),
            onNavigateToPlayer = { sourceId ->
                navController.navigate(Screen.FullScreenPlayer.createRoute(sourceId)) {
                    launchSingleTop = true
                }
            }
        )
    }
}
