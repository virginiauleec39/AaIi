package io.entisgls.launcher.sdl

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsControllerCompat

/**
 * AaIi palette and theme choice.
 *
 * Every screen and every glass surface reads its colours from here, so a
 * single place decides how the launcher looks. The user can follow the
 * system dark / light setting, force the neutral light or dark palette, or
 * pick a colour theme （高斯）; the choice is stored in
 * SharedPreferences and applied immediately, without restarting the app.
 * Colour themes also tint the backdrop gradient and glow that the Liquid
 * Glass surfaces refract, which is what makes the glass read as liquid
 * rather than a flat blur.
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
    /** 高斯模糊主题开关。 */
    val useGlass: Boolean = true,
)

val EglsDarkPalette = EglsPalette(
    dark = true,
    // 中性灰阶打底，上下带一点极淡的明暗差和微光，给液态玻璃留出折射的层次。
    backdropTop = Color(0xFF17171C),
    backdropBottom = Color(0xFF0A0A0D),
    glow = Color(0x33FFFFFF),
    ink = Color(0xFFF2F2F5),
    dim = Color(0xFF9A9AA4),
    accent = Color(0xFFE6E6EC),
    accentDeep = Color(0xFFB8B8C2),
    bubble = Color(0xFFFFFFFF),
    bubbleEdge = Color(0xFFD9D9E2),
    // 薄玻璃：一层很淡的白色，越靠边缘越亮（高光由 GlassSurface 叠加）。
    glassTint = Color(0xCC23232B),
    glassBorder = Color(0x40FFFFFF),
    track = Color(0x33000000),
    danger = Color(0xFFFFA173),
)

val EglsLightPalette = EglsPalette(
    dark = false,
    backdropTop = Color(0xFFFAFAFC),
    backdropBottom = Color(0xFFECECF1),
    glow = Color(0x66FFFFFF),
    ink = Color(0xFF121214),
    dim = Color(0xFF63636C),
    accent = Color(0xFF1C1C20),
    accentDeep = Color(0xFF000000),
    bubble = Color(0xFFFFFFFF),
    bubbleEdge = Color(0xFFCFCFD8),
    glassTint = Color(0xBFFFFFFF),
    glassBorder = Color(0x99FFFFFF),
    track = Color(0x14000000),
    danger = Color(0xFFB4522A),
)




/** 高斯：自研高斯模糊主题（Rust 计算模糊参数，Kotlin 渲染）。 */
val EglsGaussPalette = EglsPalette(
    dark = false,
    backdropTop = Color(0xFFF5F5F7),
    backdropBottom = Color(0xFFE8E8ED),
    glow = Color(0x33FFFFFF),
    ink = Color(0xFF1A1A1E),
    dim = Color(0xFF6E6E76),
    accent = Color(0xFF3A3A42),
    accentDeep = Color(0xFF1A1A1E),
    bubble = Color(0xFFFFFFFF),
    bubbleEdge = Color(0xFFE2E2E8),
    glassTint = Color(0xBFFFFFFF),
    glassBorder = Color(0x99FFFFFF),
    track = Color(0x14000000),
    danger = Color(0xFFB4522A),
    useGlass = true,
)

/** 设置 → 外观 → 主题 里可切换的主题，点一下切到下一个。 */
enum class EglsThemeChoice(val id: String, val label: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅色"),
    DARK("dark", "深色");

    companion object {
        fun fromId(id: String?): EglsThemeChoice =
            entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

/**
 * 当前主题选择：Compose 状态 + SharedPreferences 持久化。
 * 设置页改它，[EglsTheme] 立刻重组出新配色，不用重启。
 */
object EglsAppearance {
    private const val PREFS = "egls_appearance"
    private const val KEY_THEME = "theme"
    private var loaded = false

    var choice by mutableStateOf(EglsThemeChoice.SYSTEM)
        private set

    /** 首次进入时从偏好读回上次的选择（MainActivity 启动时调用）。 */
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        choice = EglsThemeChoice.fromId(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_THEME, null)
        )
    }

    fun set(context: Context, next: EglsThemeChoice) {
        choice = next
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_THEME, next.id).apply()
    }

    /** 点一下切到下一个主题（设置页「主题」一行用）。 */
    fun cycle(context: Context) {
        val all = EglsThemeChoice.entries
        set(context, all[(choice.ordinal + 1) % all.size])
    }
}

val LocalEglsPalette = staticCompositionLocalOf { EglsDarkPalette }

/** Shorthand: `Egls.palette.accent` inside composables. */
object Egls {
    val palette: EglsPalette
        @Composable get() = LocalEglsPalette.current
}

/** 按当前主题选择应用配色；系统栏图标明暗跟着配色走。 */
@Composable
fun EglsTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    remember { EglsAppearance.load(context); true }
    val systemDark = isSystemInDarkTheme()
    val palette = when (EglsAppearance.choice) {
        EglsThemeChoice.SYSTEM -> if (systemDark) EglsDarkPalette else EglsLightPalette
        EglsThemeChoice.LIGHT -> EglsLightPalette
        EglsThemeChoice.DARK -> EglsDarkPalette
    }
    // 强制浅/深或彩色主题时，状态栏/导航栏图标也要跟着变，不然会看不清。
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowInsetsControllerCompat(window, view).apply {
            isAppearanceLightStatusBars = !palette.dark
            isAppearanceLightNavigationBars = !palette.dark
        }
    }
    CompositionLocalProvider(LocalEglsPalette provides palette, content = content)
}
