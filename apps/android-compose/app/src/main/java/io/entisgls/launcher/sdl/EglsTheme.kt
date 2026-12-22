package io.entisgls.launcher.sdl

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * EGLS palette.
 *
 * Two complete palettes exist and the one that matches the system setting is
 * used (no in-app switch): dark for night, light for day. Every screen and
 * every glass surface reads its colours from here, so a single place decides
 * how the launcher looks.
 */
@Immutable
data class EglsPalette(
    val dark: Boolean,
    val backdropTop: Color,
    val backdropBottom: Color,
    val glow: Color,
    val ink: Color,
    val dim: Color,
    val accent: Color,
    val accentDeep: Color,
    val bubble: Color,
    val bubbleEdge: Color,
    val glassTint: Color,
    val glassBorder: Color,
    val track: Color,
    val danger: Color,
)

val EglsDarkPalette = EglsPalette(
    dark = true,
    // EGLS 1.2.2 起：纯中性灰阶（黑 / 白 / 灰），上下底色完全相同，
    // 界面上不再有任何蓝色调或渐变色。
    backdropTop = Color(0xFF0C0C0E),
    backdropBottom = Color(0xFF0C0C0E),
    glow = Color(0x00000000),
    ink = Color(0xFFF2F2F5),
    dim = Color(0xFF9A9AA4),
    accent = Color(0xFFE6E6EC),
    accentDeep = Color(0xFFB8B8C2),
    bubble = Color(0xFFFFFFFF),
    bubbleEdge = Color(0xFFD9D9E2),
    // 更薄的玻璃：只留一层很淡的白色，越靠边缘越亮。
    glassTint = Color(0x1AFFFFFF),
    glassBorder = Color(0x33FFFFFF),
    track = Color(0x33000000),
    danger = Color(0xFFFFA173),
)

val EglsLightPalette = EglsPalette(
    dark = false,
    backdropTop = Color(0xFFF6F6F8),
    backdropBottom = Color(0xFFF6F6F8),
    glow = Color(0x00000000),
    ink = Color(0xFF121214),
    dim = Color(0xFF63636C),
    accent = Color(0xFF1C1C20),
    accentDeep = Color(0xFF000000),
    bubble = Color(0xFFFFFFFF),
    bubbleEdge = Color(0xFFCFCFD8),
    glassTint = Color(0x47FFFFFF),
    glassBorder = Color(0x8CFFFFFF),
    track = Color(0x14000000),
    danger = Color(0xFFB4522A),
)

val LocalEglsPalette = staticCompositionLocalOf { EglsDarkPalette }

/** Shorthand: `Egls.palette.accent` inside composables. */
object Egls {
    val palette: EglsPalette
        @Composable get() = LocalEglsPalette.current
}

/** Applies the palette that follows the system dark / light setting. */
@Composable
fun EglsTheme(content: @Composable () -> Unit) {
    val palette = if (isSystemInDarkTheme()) EglsDarkPalette else EglsLightPalette
    CompositionLocalProvider(LocalEglsPalette provides palette, content = content)
}
