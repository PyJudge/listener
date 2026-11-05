package com.listener.presentation.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.listener.R

// 폰트는 앱에 번들 (res/font). 다운로드형 폰트는 GMS/네트워크에 따라 시스템 폰트로 떨어져서 쓰지 않는다.

// Display: Bricolage Grotesque — 제목, 숫자, 플레이어 카운터 (OFL)
val DisplayFontFamily = FontFamily(
    Font(R.font.bricolage_regular, FontWeight.Normal),
    Font(R.font.bricolage_medium, FontWeight.Medium),
    Font(R.font.bricolage_semibold, FontWeight.SemiBold),
    Font(R.font.bricolage_bold, FontWeight.Bold)
)

// Text: Pretendard — 본문, 라벨, 청크 원문, 한글 (OFL, Latin + 한글 음절 서브셋)
val TextFontFamily = FontFamily(
    Font(R.font.pretendard_regular, FontWeight.Normal),
    Font(R.font.pretendard_medium, FontWeight.Medium),
    Font(R.font.pretendard_semibold, FontWeight.SemiBold),
    Font(R.font.pretendard_bold, FontWeight.Bold)
)

val ListenerFontFamily = TextFontFamily

// 한글이 어절 중간에서 끊기지 않게 (Android 13+에서 적용, 그 아래는 무시됨)
private val KoreanLineBreak = LineBreak(
    strategy = LineBreak.Strategy.HighQuality,
    strictness = LineBreak.Strictness.Normal,
    wordBreak = LineBreak.WordBreak.Phrase
)

// 숫자는 항상 고정폭 (카운터, 시간, 진행률이 흔들리지 않게)
private const val TABULAR = "tnum"

// 제목은 좁은 자간, 본문 텍스트는 16sp 이상·행간 1.5
val ListenerTypography = Typography(
    displayLarge = TextStyle(
        lineBreak = KoreanLineBreak,
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 56.sp,
        lineHeight = 58.sp,
        letterSpacing = (-0.045).em
    ),
    displayMedium = TextStyle(
        lineBreak = KoreanLineBreak,
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 44.sp,
        lineHeight = 46.sp,
        letterSpacing = (-0.04).em
    ),
    displaySmall = TextStyle(
        lineBreak = KoreanLineBreak,
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 36.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.035).em
    ),
    headlineLarge = TextStyle(
        lineBreak = KoreanLineBreak,
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 34.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.035).em
    ),
    headlineMedium = TextStyle(
        lineBreak = KoreanLineBreak,
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 30.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.035).em
    ),
    headlineSmall = TextStyle(
        lineBreak = KoreanLineBreak,
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.03).em
    ),
    titleLarge = TextStyle(
        lineBreak = KoreanLineBreak,
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.025).em
    ),
    titleMedium = TextStyle(
        lineBreak = KoreanLineBreak,
        fontFamily = TextFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.005).em
    ),
    titleSmall = TextStyle(
        lineBreak = KoreanLineBreak,
        fontFamily = TextFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        lineBreak = KoreanLineBreak,
        fontFamily = TextFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp
    ),
    bodyMedium = TextStyle(
        lineBreak = KoreanLineBreak,
        fontFamily = TextFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp
    ),
    bodySmall = TextStyle(
        lineBreak = KoreanLineBreak,
        fontFamily = TextFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = TABULAR
    ),
    labelLarge = TextStyle(
        lineBreak = KoreanLineBreak,
        fontFamily = TextFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        lineBreak = KoreanLineBreak,
        fontFamily = TextFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = TABULAR
    ),
    labelSmall = TextStyle(
        lineBreak = KoreanLineBreak,
        fontFamily = TextFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = TABULAR
    )
)

// Player-specific Typography
object PlayerTypography {
    val counter = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 40.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.04).em,
        fontFeatureSettings = TABULAR
    )

    val counterTotal = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 18.sp,
        lineHeight = 20.sp,
        fontFeatureSettings = TABULAR
    )

    val chunkIndex = TextStyle(
        fontFamily = TextFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        fontFeatureSettings = TABULAR
    )

    val label = TextStyle(
        fontFamily = TextFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = TABULAR
    )
}
