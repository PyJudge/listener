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
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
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
 * 아트워크의 색조만 빌린 면. 밝기는 바탕(base) 그대로 두고 채도만 낮게 얹어서,
 * 글자 대비가 바뀌지 않고 탁해지지도 않는다. 노랑~올리브 계열(35~80°)은 어두운
 * 바탕에서 누렇게 뜨므로 채도를 더 낮춘다. 아트워크가 없거나 무채색이면 바탕 그대로.
 * (darkAmount/lightAmount는 채도 상한 배율로 쓴다: 1.0이 기본)
 */
@Composable
fun artworkTone(url: String?, base: Color = Ground, darkAmount: Float = 1f, lightAmount: Float = 1f): Color {
    val art = rememberArtworkColor(url)
    val isDark = LocalListenerColors.current.isDark
    val target = if (art == null) base else toneFrom(art, base, if (isDark) darkAmount else lightAmount, isDark)
    val animated by animateColorAsState(target, tween(400, easing = ListenerEase), label = "artworkTone")
    return animated
}

private fun toneFrom(art: Color, base: Color, strength: Float, isDark: Boolean): Color {
    val artHsl = FloatArray(3).also { ColorUtils.colorToHSL(art.toArgb(), it) }
    val baseHsl = FloatArray(3).also { ColorUtils.colorToHSL(base.toArgb(), it) }
    val hue = artHsl[0]
    if (artHsl[1] < 0.12f) return base // 거의 무채색 아트워크
    val murky = hue in 35f..80f
    val cap = when {
        murky -> if (isDark) 0.10f else 0.14f
        isDark -> 0.24f
        else -> 0.26f
    } * strength.coerceIn(0f, 1.5f)
    val saturation = minOf(artHsl[1], cap)
    // 바탕 밝기에서 아주 조금만 옮겨 색이 보이게 한다 (다크는 밝게, 라이트는 어둡게)
    val lightness = if (isDark) baseHsl[2] + 0.025f else baseHsl[2] - 0.03f
    return Color(ColorUtils.HSLToColor(floatArrayOf(hue, saturation, lightness.coerceIn(0f, 1f))))
}
