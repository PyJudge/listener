package com.listener.presentation.podcast

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.listener.data.remote.dto.ITunesPodcast
import com.listener.presentation.components.CircleIconButton
import com.listener.presentation.components.EmptyState
import com.listener.presentation.components.MediaRow
import com.listener.presentation.components.RowDivider
import com.listener.presentation.components.ScreenGutter
import com.listener.presentation.theme.AppIcons
import com.listener.presentation.theme.ListenerAnimation
import com.listener.presentation.theme.ListenerEase

@Composable
fun PodcastSearchScreen(
    onNavigateBack: () -> Unit = {},
    onNavigateToDetail: (String) -> Unit = {},
    viewModel: PodcastViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    // 결과를 스크롤하기 시작하면 키보드를 내린다
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) {
                keyboard?.hide()
                focusManager.clearFocus()
            }
        }
    }

    val subscribedFeeds = remember(uiState.subscriptions) {
        uiState.subscriptions.map { it.feedUrl }.toSet()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 4.dp, end = ScreenGutter, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onNavigateBack) {
                Icon(AppIcons.ArrowBack, contentDescription = "뒤로")
            }
            SearchField(
                query = searchQuery,
                onQueryChange = viewModel::updateSearchQuery,
                onSearch = {
                    keyboard?.hide()
                    focusManager.clearFocus()
                },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
            )
        }

        val content = when {
            uiState.isSearching -> SearchContent.LOADING
            uiState.error != null -> SearchContent.ERROR
            searchQuery.isEmpty() -> SearchContent.PROMPT
            uiState.searchResults.isEmpty() && searchQuery.length >= 2 -> SearchContent.NO_RESULT
            else -> SearchContent.RESULTS
        }

        AnimatedContent(
            targetState = content,
            transitionSpec = {
                fadeIn(tween(ListenerAnimation.OUT_MS, easing = ListenerEase))
                    .togetherWith(fadeOut(tween(ListenerAnimation.OUT_MS, easing = ListenerEase)))
            },
            modifier = Modifier.weight(1f),
            label = "searchContent"
        ) { state ->
            when (state) {
                SearchContent.LOADING -> SkeletonList()
                SearchContent.ERROR -> EmptyState(
                    icon = AppIcons.Error,
                    title = "검색하지 못했습니다",
                    description = uiState.error ?: "알 수 없는 오류"
                )
                SearchContent.PROMPT -> EmptyState(
                    icon = AppIcons.Search,
                    title = "팟캐스트 찾기",
                    description = "이름이나 주제로 팟캐스트를 찾아보십시오"
                )
                SearchContent.NO_RESULT -> EmptyState(
                    icon = AppIcons.Search,
                    title = "검색 결과 없음",
                    description = "다른 검색어로 찾아보십시오"
                )
                SearchContent.RESULTS -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    itemsIndexed(
                        items = uiState.searchResults,
                        key = { _, podcast -> podcast.collectionId }
                    ) { index, podcast ->
                        Column(modifier = Modifier.animateItem()) {
                            SearchResultRow(
                                podcast = podcast,
                                isSubscribed = podcast.feedUrl != null && podcast.feedUrl in subscribedFeeds,
                                onToggleSubscribe = { subscribed ->
                                    if (subscribed) {
                                        podcast.feedUrl?.let { viewModel.unsubscribe(it) }
                                    } else {
                                        viewModel.subscribe(podcast)
                                    }
                                },
                                onClick = { podcast.feedUrl?.let { onNavigateToDetail(it) } }
                            )
                            if (index < uiState.searchResults.lastIndex) RowDivider()
                        }
                    }
                }
            }
        }
    }
}

private enum class SearchContent { LOADING, ERROR, PROMPT, NO_RESULT, RESULTS }

/** 둥근 채움 검색창: 테두리 없이 면 색만. */
@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier
) {
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        decorationBox = { inner ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = AppIcons.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            text = "팟캐스트 검색",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    inner()
                }
                AnimatedVisibility(
                    visible = query.isNotEmpty(),
                    enter = fadeIn(tween(ListenerAnimation.OUT_MS, easing = ListenerEase)) +
                        scaleIn(tween(ListenerAnimation.OUT_MS, easing = ListenerEase), initialScale = 0.8f),
                    exit = fadeOut(tween(ListenerAnimation.OUT_MS, easing = ListenerEase)) +
                        scaleOut(tween(ListenerAnimation.OUT_MS, easing = ListenerEase), targetScale = 0.8f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable { onQueryChange("") },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = AppIcons.Clear,
                            contentDescription = "지우기",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    )
}

@Composable
private fun SearchResultRow(
    podcast: ITunesPodcast,
    isSubscribed: Boolean,
    onToggleSubscribe: (Boolean) -> Unit,
    onClick: () -> Unit
) {
    MediaRow(
        title = podcast.collectionName,
        artworkUrl = podcast.artworkUrl100,
        meta = podcast.artistName,
        onClick = onClick,
        trailing = {
            Crossfade(
                targetState = isSubscribed,
                animationSpec = tween(ListenerAnimation.OUT_MS, easing = ListenerEase),
                label = "subscribe"
            ) { subscribed ->
                CircleIconButton(
                    icon = if (subscribed) AppIcons.Check else AppIcons.Add,
                    contentDescription = if (subscribed) "구독 중" else "구독",
                    onClick = { onToggleSubscribe(subscribed) },
                    filled = subscribed
                )
            }
        }
    )
}

/** 정적 스켈레톤 행 (반짝임 없음). */
@Composable
private fun SkeletonList() {
    val block = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(modifier = Modifier.fillMaxSize()) {
        repeat(5) { index ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ScreenGutter, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(block)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(if (index % 2 == 0) 0.75f else 0.6f)
                            .height(14.dp)
                            .clip(CircleShape)
                            .background(block)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.4f)
                            .height(10.dp)
                            .clip(CircleShape)
                            .background(block)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(block)
                )
            }
            if (index < 4) RowDivider()
        }
    }
}
