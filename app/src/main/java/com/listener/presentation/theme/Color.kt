package com.listener.presentation.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// ===== Sage =====
// 화면의 90% 이상은 무채색, 색은 세이지 한 가지(주요 동작·현재 위치·선택)만 쓴다.
// 다크(S2 회색빛 세이지)와 라이트(L1 종이 + 세이지) 두 벌, 시스템 설정을 따른다.

@Immutable
data class ListenerColors(
    val isDark: Boolean,
    val ground: Color,          // 앱 배경
    val surfaceLow: Color,      // 바, 시트
    val surfaceBase: Color,     // 카드, 행 배경
    val surfaceHigh: Color,     // 눌림, 선택, 입력 필드
    val surfaceHighest: Color,  // 트랙, 비활성 칩
    val ink: Color,             // 본문
    val inkMuted: Color,        // 라벨, 날짜, 메타
    val inkFaint: Color,        // 비활성 아이콘, 플레이스홀더
    val hairline: Color,        // 잉크 12% — 구분선, 테두리
    val accent: Color,          // 세이지
    val accentInk: Color,       // 세이지 위 글자/아이콘
    val accentDim: Color,       // 세이지 옅은 배경 — 활성 칩, 빈 상태 원
    val record: Color,          // 녹음 중, 에러, 삭제
    val success: Color,
    val warning: Color
)

val SageDarkColors = ListenerColors(
    isDark = true,
    ground = Color(0xFF141716),
    surfaceLow = Color(0xFF181B1A),
    surfaceBase = Color(0xFF1D2120),
    surfaceHigh = Color(0xFF262B29),
    surfaceHighest = Color(0xFF303634),
    ink = Color(0xFFE6E5DF),
    inkMuted = Color(0xFF9CA39F),
    inkFaint = Color(0xFF626A66),
    hairline = Color(0x1FE6E5DF),
    accent = Color(0xFF859A91),
    accentInk = Color(0xFF0F1412),
    accentDim = Color(0x2E859A91),
    record = Color(0xFFFF6B83),
    success = Color(0xFF8FBF9F),
    warning = Color(0xFFE2BE7C)
)

val PaperSageColors = ListenerColors(
    isDark = false,
    ground = Color(0xFFFAF9F6),
    surfaceLow = Color(0xFFF4F3EF),
    surfaceBase = Color(0xFFEFEEE9),
    surfaceHigh = Color(0xFFE7E6E0),
    surfaceHighest = Color(0xFFDDDCD5),
    ink = Color(0xFF1D211F),
    inkMuted = Color(0xFF5C6460),
    inkFaint = Color(0xFF9AA19D),
    hairline = Color(0x1F1D211F),
    accent = Color(0xFF4F6B60),
    accentInk = Color(0xFFFAF9F6),
    accentDim = Color(0x1F4F6B60),
    record = Color(0xFFC8364F),
    success = Color(0xFF3F7D57),
    warning = Color(0xFFA9741F)
)

val LocalListenerColors = staticCompositionLocalOf { SageDarkColors }

// 화면 코드에서 바로 쓰는 토큰 (현재 테마 값을 읽는다)
val Ground: Color @Composable @ReadOnlyComposable get() = LocalListenerColors.current.ground
val SurfaceLow: Color @Composable @ReadOnlyComposable get() = LocalListenerColors.current.surfaceLow
val SurfaceBase: Color @Composable @ReadOnlyComposable get() = LocalListenerColors.current.surfaceBase
val SurfaceHigh: Color @Composable @ReadOnlyComposable get() = LocalListenerColors.current.surfaceHigh
val SurfaceHighest: Color @Composable @ReadOnlyComposable get() = LocalListenerColors.current.surfaceHighest
val Ink: Color @Composable @ReadOnlyComposable get() = LocalListenerColors.current.ink
val InkMuted: Color @Composable @ReadOnlyComposable get() = LocalListenerColors.current.inkMuted
val InkFaint: Color @Composable @ReadOnlyComposable get() = LocalListenerColors.current.inkFaint
val Hairline: Color @Composable @ReadOnlyComposable get() = LocalListenerColors.current.hairline
val Accent: Color @Composable @ReadOnlyComposable get() = LocalListenerColors.current.accent
val AccentInk: Color @Composable @ReadOnlyComposable get() = LocalListenerColors.current.accentInk
val AccentDim: Color @Composable @ReadOnlyComposable get() = LocalListenerColors.current.accentDim
val RecordRed: Color @Composable @ReadOnlyComposable get() = LocalListenerColors.current.record
val SuccessGreen: Color @Composable @ReadOnlyComposable get() = LocalListenerColors.current.success
val WarningAmber: Color @Composable @ReadOnlyComposable get() = LocalListenerColors.current.warning
