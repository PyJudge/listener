package com.listener.presentation.navigation

import com.listener.presentation.theme.AppIcons
import androidx.compose.ui.graphics.vector.ImageVector
import java.net.URLDecoder
import java.net.URLEncoder

sealed class Screen(
    val route: String,
    val title: String = "",
    val selectedIcon: ImageVector? = null,
    val unselectedIcon: ImageVector? = null
) {
    data object Home : Screen(
        route = "home",
        title = "홈",
        selectedIcon = AppIcons.Home,
        unselectedIcon = AppIcons.Home
    )

    data object Playlist : Screen(
        route = "playlist",
        title = "플레이리스트",
        selectedIcon = AppIcons.QueueMusic,
        unselectedIcon = AppIcons.QueueMusic
    )

    data object PlaylistDetail : Screen(route = "playlist/{playlistId}") {
        fun createRoute(playlistId: Long) = "playlist/$playlistId"
    }

    data object FolderDetail : Screen(route = "folder/{folderId}") {
        fun createRoute(folderId: Long) = "folder/$folderId"
    }

    data object Podcast : Screen(
        route = "podcast",
        title = "팟캐스트",
        selectedIcon = AppIcons.Podcasts,
        unselectedIcon = AppIcons.Podcasts
    )

    data object PodcastSearch : Screen(route = "podcast/search")

    data object PodcastDetail : Screen(route = "podcast/{feedUrl}?episodeId={episodeId}") {
        /** episodeId를 주면 그 에피소드로 스크롤하고 상세 시트를 띄운다 (플레이어 상단을 눌렀을 때) */
        fun createRoute(feedUrl: String, episodeId: String? = null): String {
            val base = "podcast/${URLEncoder.encode(feedUrl, "UTF-8")}"
            return if (episodeId == null) base else "$base?episodeId=${URLEncoder.encode(episodeId, "UTF-8")}"
        }

        fun decodeUrl(encodedUrl: String): String {
            return URLDecoder.decode(encodedUrl, "UTF-8")
        }
    }

    data object MediaFile : Screen(
        route = "media",
        title = "미디어",
        selectedIcon = AppIcons.AudioFile,
        unselectedIcon = AppIcons.AudioFile
    )

    data object Settings : Screen(
        route = "settings",
        title = "설정",
        selectedIcon = AppIcons.Settings,
        unselectedIcon = AppIcons.Settings
    )

    data object Transcription : Screen(route = "transcription/{sourceId}") {
        fun createRoute(sourceId: String) = "transcription/$sourceId"
    }

    data object TranscriptionQueue : Screen(route = "transcription_queue")

    data object FullScreenPlayer : Screen(route = "player/{sourceId}?playlistId={playlistId}&autoPlay={autoPlay}") {
        const val NO_PLAYLIST = -1L
        /**
         * playlistId를 주면 플레이리스트 모드(항목 간 이동, 다음 항목 자동 재생)로 연다
         * autoPlay면 열자마자 재생한다 (홈 "이어서 듣기" 카드의 재생 버튼)
         */
        fun createRoute(sourceId: String, playlistId: Long? = null, autoPlay: Boolean = false): String {
            val params = buildList {
                if (playlistId != null) add("playlistId=$playlistId")
                if (autoPlay) add("autoPlay=true")
            }
            return if (params.isEmpty()) "player/$sourceId" else "player/$sourceId?${params.joinToString("&")}"
        }
    }

    companion object {
        val bottomNavItems = listOf(Home, Playlist, Podcast, MediaFile, Settings)
    }
}
