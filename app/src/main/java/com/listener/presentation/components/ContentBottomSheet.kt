package com.listener.presentation.components

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import com.listener.presentation.theme.AppIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.listener.presentation.theme.ListenerTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContentBottomSheet(
    title: String,
    subtitle: String,
    description: String?,
    durationMs: Long?,
    pubDate: Long?,
    onDismiss: () -> Unit,
    artworkUrl: String? = null,
    onStartLearning: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onAddToQueue: (() -> Unit)? = null,
    sheetState: SheetState = rememberModalBottomSheetState()
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(MaterialTheme.colorScheme.outline)
            )
        }
    ) {
        ContentBottomSheetContent(
            artworkUrl = artworkUrl,
            title = title,
            subtitle = subtitle,
            description = description,
            durationMs = durationMs,
            pubDate = pubDate,
            onStartLearning = onStartLearning,
            onAddToPlaylist = onAddToPlaylist,
            onAddToQueue = onAddToQueue
        )
    }
}

@Composable
private fun ContentBottomSheetContent(
    title: String,
    artworkUrl: String? = null,
    subtitle: String,
    description: String?,
    durationMs: Long?,
    pubDate: Long?,
    onStartLearning: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onAddToQueue: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 40.dp)
    ) {
        Spacer(modifier = Modifier.height(8.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (artworkUrl != null) {
                Artwork(imageUrl = artworkUrl, size = 56)
                Spacer(modifier = Modifier.width(14.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val metaInfo = buildMetaInfo(durationMs, pubDate)
                if (metaInfo.isNotEmpty()) {
                    Text(
                        text = metaInfo,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )

        // Description - scrollable with larger height
        if (!description.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(20.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(20.dp))

            val cleanDescription = description.replace(Regex("<[^>]*>"), "").trim()
            ExpandableText(text = cleanDescription, collapsedLines = 6)
        }

        Spacer(modifier = Modifier.height(32.dp))

        // Buttons
        ListenerButton(
            text = "학습 시작",
            onClick = onStartLearning,
            icon = AppIcons.PlayArrow,
            style = ButtonStyle.Primary,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(10.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ListenerButton(
                text = "플레이리스트",
                onClick = onAddToPlaylist,
                icon = AppIcons.PlaylistAdd,
                style = ButtonStyle.Outline,
                modifier = Modifier.weight(1f)
            )
            if (onAddToQueue != null) {
                ListenerButton(
                    text = "대기열",
                    onClick = onAddToQueue,
                    icon = AppIcons.Queue,
                    style = ButtonStyle.Outline,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

private fun buildMetaInfo(durationMs: Long?, pubDate: Long?): String {
    val parts = mutableListOf<String>()

    durationMs?.let {
        val minutes = TimeUnit.MILLISECONDS.toMinutes(it)
        parts.add("${minutes}분")
    }

    // 0은 날짜를 해석하지 못한 피드 (RssParser.UNKNOWN_PUB_DATE)
    pubDate?.takeIf { it > 0L }?.let {
        val dateFormat = SimpleDateFormat("yyyy.MM.dd", Locale.getDefault())
        parts.add(dateFormat.format(Date(it)))
    }

    return parts.joinToString(" · ")
}

@Preview(showBackground = true)
@Composable
private fun ContentBottomSheetContentPreview() {
    ListenerTheme {
        ContentBottomSheetContent(
            title = "EP.289 How to Sound Natural",
            subtitle = "All Ears English",
            description = "So in today's episode, we're going to talk about how native speakers actually sound when they're having a casual conversation...",
            durationMs = 25 * 60 * 1000L,
            pubDate = System.currentTimeMillis(),
            onStartLearning = {},
            onAddToPlaylist = {}
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ContentBottomSheetContentNoDescriptionPreview() {
    ListenerTheme {
        ContentBottomSheetContent(
            title = "Audio Recording.m4a",
            subtitle = "미디어 파일",
            description = null,
            durationMs = 5 * 60 * 1000L,
            pubDate = null,
            onStartLearning = {},
            onAddToPlaylist = {}
        )
    }
}
