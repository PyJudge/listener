package com.listener.presentation.theme

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

// 모든 UI 단계에 같은 이징, 바운스·오버슈트 없음
val ListenerEase = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

object ListenerAnimation {
    const val PRESS_MS = 90
    const val OUT_MS = 200
    const val SLIDE_MS = 240

    val ScreenEnter: EnterTransition = fadeIn(animationSpec = tween(SLIDE_MS)) + slideInHorizontally(
        initialOffsetX = { it / 8 },
        animationSpec = tween(SLIDE_MS, easing = ListenerEase)
    )

    val ScreenExit: ExitTransition = fadeOut(animationSpec = tween(OUT_MS)) + slideOutHorizontally(
        targetOffsetX = { -it / 8 },
        animationSpec = tween(OUT_MS, easing = ListenerEase)
    )

    val BottomSheetEnter: EnterTransition = fadeIn(animationSpec = tween(OUT_MS)) + slideInVertically(
        initialOffsetY = { it },
        animationSpec = tween(SLIDE_MS, easing = ListenerEase)
    )

    val BottomSheetExit: ExitTransition = fadeOut(animationSpec = tween(150)) + slideOutVertically(
        targetOffsetY = { it },
        animationSpec = tween(OUT_MS, easing = ListenerEase)
    )

    val FadeThrough: Pair<EnterTransition, ExitTransition> =
        fadeIn(animationSpec = tween(OUT_MS)) to fadeOut(animationSpec = tween(OUT_MS))
}

/**
 * 누르면 1dp 가라앉고 0.985로 줄어든다 (90ms in / 200ms out).
 * 카드, 버튼, 행 등 탭 가능한 모든 표면에 같은 값을 쓴다.
 */
fun Modifier.pressFeedback(interactionSource: InteractionSource): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val progress by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = tween(if (pressed) ListenerAnimation.PRESS_MS else ListenerAnimation.OUT_MS, easing = ListenerEase),
        label = "press"
    )
    graphicsLayer {
        val s = 1f - 0.015f * progress
        scaleX = s
        scaleY = s
        translationY = 1.dp.toPx() * progress
    }
}
