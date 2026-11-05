package com.listener.presentation.theme

import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 아트워크에서 뽑은 대표색. 화면의 색은 UI가 아니라 아트워크에서 온다.
 * 같은 URL은 한 번만 계산한다.
 */
private val artworkColorCache = ConcurrentHashMap<String, Int>()

@Composable
fun rememberArtworkColor(url: String?): Color? {
    val context = LocalContext.current
    var color by remember(url) { mutableStateOf(url?.let { artworkColorCache[it] }?.let { Color(it) }) }

    LaunchedEffect(url) {
        if (url == null || color != null) return@LaunchedEffect
        val request = ImageRequest.Builder(context)
            .data(url)
            .allowHardware(false)
            .size(128)
            .build()
        val result = context.imageLoader.execute(request)
        val bitmap = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap ?: return@LaunchedEffect
        val argb = withContext(Dispatchers.Default) {
            val palette = Palette.from(bitmap).maximumColorCount(16).generate()
            (palette.vibrantSwatch ?: palette.dominantSwatch ?: palette.mutedSwatch)?.rgb
        } ?: return@LaunchedEffect
        artworkColorCache[url] = argb
        color = Color(argb)
    }
    return color
}

/**
 * 아트워크 색을 바탕에 섞은 면. 다크는 28%, 라이트는 16%만 섞어서
 * 글자 대비는 바탕 그대로 유지한다. 아트워크가 없으면 기본 면.
 */
@Composable
fun artworkTone(url: String?, base: Color = Ground, darkAmount: Float = 0.28f, lightAmount: Float = 0.16f): Color {
    val art = rememberArtworkColor(url)
    val isDark = LocalListenerColors.current.isDark
    val target = if (art == null) base else lerp(base, art, if (isDark) darkAmount else lightAmount)
    val animated by animateColorAsState(target, tween(400, easing = ListenerEase), label = "artworkTone")
    return animated
}
