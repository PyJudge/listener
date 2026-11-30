package com.listener.presentation.navigation

import com.listener.presentation.theme.ListenerEase
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.listener.presentation.home.HomeScreen
import com.listener.presentation.media.MediaFileScreen
import com.listener.presentation.player.FullScreenPlayerScreen
import com.listener.presentation.playlist.FolderDetailScreen
import com.listener.presentation.playlist.PlaylistDetailScreen
import com.listener.presentation.playlist.PlaylistScreen
import com.listener.presentation.podcast.PodcastDetailScreen
import com.listener.presentation.podcast.PodcastScreen
import com.listener.presentation.podcast.PodcastSearchScreen
import com.listener.presentation.settings.SettingsScreen
import com.listener.presentation.transcription.TranscriptionQueueScreen
import com.listener.presentation.transcription.TranscriptionScreen

@Composable
fun ListenerNavHost(
    navController: NavHostController,
    modifier: Modifier = Modifier,
    onNavigateToPlayer: (sourceId: String) -> Unit = {}
) {
    NavHost(
        navController = navController,
        startDestination = Screen.Home.route,
        modifier = modifier,
        // 탭끼리는 짧은 크로스페이드, 하위 화면은 옆에서 살짝 밀려 들어오고, 플레이어는 아래에서 올라온다
        enterTransition = {
            when {
                targetState.destination.route.isPlayer() ->
                    slideInVertically(tween(320, easing = ListenerEase)) { it } + fadeIn(tween(160))
                targetState.destination.route.isTab() && initialState.destination.route.isTab() ->
                    fadeIn(tween(180))
                else -> fadeIn(tween(240)) + slideInHorizontally(tween(280, easing = ListenerEase)) { it / 6 }
            }
        },
        exitTransition = {
            when {
                targetState.destination.route.isPlayer() -> fadeOut(tween(240))
                else -> fadeOut(tween(160))
            }
        },
        popEnterTransition = {
            fadeIn(tween(220))
        },
        popExitTransition = {
            when {
                initialState.destination.route.isPlayer() ->
                    slideOutVertically(tween(260, easing = ListenerEase)) { it } + fadeOut(tween(260))
                else -> fadeOut(tween(180)) + slideOutHorizontally(tween(220, easing = ListenerEase)) { it / 6 }
            }
        }
    ) {
        composable(Screen.Home.route) {
            HomeScreen(
                onNavigateToPlayer = { sourceId ->
                    navController.navigate(Screen.FullScreenPlayer.createRoute(sourceId)) { launchSingleTop = true }
                },
                onPlayFromHome = { sourceId ->
                    navController.navigate(Screen.FullScreenPlayer.createRoute(sourceId, autoPlay = true)) { launchSingleTop = true }
                },
                onNavigateToPodcastDetail = { feedUrl ->
                    navController.navigate(Screen.PodcastDetail.createRoute(feedUrl)) { launchSingleTop = true }
                },
                onNavigateToPodcast = {
                    navController.navigate(Screen.Podcast.route) {
                        popUpTo(navController.graph.startDestinationId) {
                            saveState = true
                        }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                onNavigateToContinueLearning = {
                    navController.navigate(Screen.Playlist.route) {
                        popUpTo(navController.graph.startDestinationId) {
                            saveState = true
                        }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                onNavigateToTranscription = { sourceId ->
                    // 학습 시작 = 바로 플레이어로 (전사가 안 됐으면 플레이어에서 준비한 뒤 재생)
                    navController.navigate(Screen.FullScreenPlayer.createRoute(sourceId, autoPlay = true)) { launchSingleTop = true }
                }
            )
        }

        composable(Screen.Playlist.route) {
            PlaylistScreen(
                onNavigateToPlaylistDetail = { playlistId ->
                    navController.navigate(Screen.PlaylistDetail.createRoute(playlistId)) { launchSingleTop = true }
                },
                onNavigateToFolderDetail = { folderId ->
                    navController.navigate(Screen.FolderDetail.createRoute(folderId)) { launchSingleTop = true }
                },
                onNavigateToPlayer = { sourceId ->
                    navController.navigate(Screen.FullScreenPlayer.createRoute(sourceId)) { launchSingleTop = true }
                },
                onNavigateToTranscription = { sourceId ->
                    // 학습 시작 = 바로 플레이어로 (전사가 안 됐으면 플레이어에서 준비한 뒤 재생)
                    navController.navigate(Screen.FullScreenPlayer.createRoute(sourceId, autoPlay = true)) { launchSingleTop = true }
                }
            )
        }

        composable(
            route = Screen.PlaylistDetail.route,
            arguments = listOf(navArgument("playlistId") { type = NavType.LongType })
        ) { backStackEntry ->
            val playlistId = backStackEntry.arguments?.getLong("playlistId") ?: 0L
            PlaylistDetailScreen(
                playlistId = playlistId,
                onNavigateBack = { navController.popBackStack() },
                onNavigateToPlayer = { sourceId ->
                    navController.navigate(Screen.FullScreenPlayer.createRoute(sourceId, playlistId)) { launchSingleTop = true }
                },
                onNavigateToTranscription = { sourceId ->
                    // 학습 시작 = 바로 플레이어로 (전사가 안 됐으면 플레이어에서 준비한 뒤 재생)
                    navController.navigate(Screen.FullScreenPlayer.createRoute(sourceId, autoPlay = true)) { launchSingleTop = true }
                }
            )
        }

        composable(
            route = Screen.FolderDetail.route,
            arguments = listOf(navArgument("folderId") { type = NavType.LongType })
        ) { backStackEntry ->
            val folderId = backStackEntry.arguments?.getLong("folderId") ?: 0L
            FolderDetailScreen(
                folderId = folderId,
                onNavigateBack = { navController.popBackStack() },
                onNavigateToPlayer = { sourceId ->
                    navController.navigate(Screen.FullScreenPlayer.createRoute(sourceId)) { launchSingleTop = true }
                },
                onNavigateToTranscription = { sourceId ->
                    // 학습 시작 = 바로 플레이어로 (전사가 안 됐으면 플레이어에서 준비한 뒤 재생)
                    navController.navigate(Screen.FullScreenPlayer.createRoute(sourceId, autoPlay = true)) { launchSingleTop = true }
                }
            )
        }

        composable(Screen.Podcast.route) {
            PodcastScreen(
                onNavigateToSearch = { navController.navigate(Screen.PodcastSearch.route) { launchSingleTop = true } },
                onNavigateToDetail = { feedUrl ->
                    navController.navigate(Screen.PodcastDetail.createRoute(feedUrl)) { launchSingleTop = true }
                }
            )
        }

        composable(Screen.PodcastSearch.route) {
            PodcastSearchScreen(
                onNavigateBack = { navController.popBackStack() },
                onNavigateToDetail = { feedUrl ->
                    navController.navigate(Screen.PodcastDetail.createRoute(feedUrl)) { launchSingleTop = true }
                }
            )
        }

        composable(
            route = Screen.PodcastDetail.route,
            arguments = listOf(
                navArgument("feedUrl") { type = NavType.StringType },
                navArgument("episodeId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { backStackEntry ->
            val feedUrl = Screen.PodcastDetail.decodeUrl(
                backStackEntry.arguments?.getString("feedUrl") ?: ""
            )
            PodcastDetailScreen(
                feedUrl = feedUrl,
                focusEpisodeId = backStackEntry.arguments?.getString("episodeId")
                    ?.let { Screen.PodcastDetail.decodeUrl(it) },
                onNavigateBack = { navController.popBackStack() },
                onNavigateToTranscription = { sourceId ->
                    // 학습 시작 = 바로 플레이어로 (전사가 안 됐으면 플레이어에서 준비한 뒤 재생)
                    navController.navigate(Screen.FullScreenPlayer.createRoute(sourceId, autoPlay = true)) { launchSingleTop = true }
                }
            )
        }

        composable(Screen.MediaFile.route) {
            MediaFileScreen(
                onNavigateToTranscription = { sourceId ->
                    // 학습 시작 = 바로 플레이어로 (전사가 안 됐으면 플레이어에서 준비한 뒤 재생)
                    navController.navigate(Screen.FullScreenPlayer.createRoute(sourceId, autoPlay = true)) { launchSingleTop = true }
                }
            )
        }

        composable(Screen.Settings.route) {
            SettingsScreen()
        }

        composable(
            route = Screen.Transcription.route,
            arguments = listOf(navArgument("sourceId") { type = NavType.StringType })
        ) { backStackEntry ->
            val sourceId = backStackEntry.arguments?.getString("sourceId") ?: ""
            TranscriptionScreen(
                sourceId = sourceId,
                onNavigateBack = { navController.popBackStack() },
                onTranscriptionComplete = {
                    navController.popBackStack()
                    onNavigateToPlayer(sourceId)
                },
                onNavigateToSettings = {
                    navController.popBackStack()
                    navController.navigate(Screen.Settings.route) {
                        popUpTo(navController.graph.startDestinationId) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
            )
        }

        composable(Screen.TranscriptionQueue.route) {
            TranscriptionQueueScreen(
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Screen.FullScreenPlayer.route,
            arguments = listOf(
                navArgument("sourceId") { type = NavType.StringType },
                navArgument("playlistId") {
                    type = NavType.LongType
                    defaultValue = Screen.FullScreenPlayer.NO_PLAYLIST
                },
                navArgument("autoPlay") {
                    type = NavType.BoolType
                    defaultValue = false
                }
            )
        ) { backStackEntry ->
            val sourceId = backStackEntry.arguments?.getString("sourceId") ?: ""
            val playlistId = backStackEntry.arguments?.getLong("playlistId")
                ?.takeIf { it != Screen.FullScreenPlayer.NO_PLAYLIST }
            FullScreenPlayerScreen(
                sourceId = sourceId,
                openPlaylistId = playlistId,
                autoPlay = backStackEntry.arguments?.getBoolean("autoPlay") ?: false,
                onOpenSource = { destination ->
                    // 플레이어는 내리고(미니 플레이어로 계속 재생) 원래 화면으로 이동
                    navController.popBackStack()
                    when (destination) {
                        is com.listener.presentation.player.PlayerViewModel.SourceDestination.PodcastEpisode ->
                            navController.navigate(
                                Screen.PodcastDetail.createRoute(destination.feedUrl, destination.episodeId)
                            ) { launchSingleTop = true }
                        com.listener.presentation.player.PlayerViewModel.SourceDestination.MediaFiles ->
                            navController.navigate(Screen.MediaFile.route) {
                                popUpTo(navController.graph.startDestinationId) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                    }
                },
                onNavigateBack = { navController.popBackStack() },
                onNavigateToTranscription = { transcriptionSourceId ->
                    // D2: 전사 미완료 시 TranscriptionScreen으로 이동
                    navController.popBackStack()
                    navController.navigate(Screen.Transcription.createRoute(transcriptionSourceId)) { launchSingleTop = true }
                }
            )
        }
    }
}

private fun String?.isPlayer(): Boolean = this?.startsWith("player/") == true

private fun String?.isTab(): Boolean =
    this != null && Screen.bottomNavItems.any { it.route == this }
