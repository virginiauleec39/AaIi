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
 * pick a colour theme （海蓝 / 樱粉 / 紫晶）; the choice is stored in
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
    glassTint = Color(0x1AFFFFFF),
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
    glassTint = Color(0x47FFFFFF),
    glassBorder = Color(0x99FFFFFF),
    track = Color(0x14000000),
    danger = Color(0xFFB4522A),
)

/** 海蓝：深海蓝底 + 青色微光，玻璃折射出水感。 */
val EglsOceanPalette = EglsPalette(
    dark = true,
    backdropTop = Color(0xFF07304A),
    backdropBottom = Color(0xFF03141F),
    glow = Color(0x552DD4BF),
    ink = Color(0xFFECF8FF),
    dim = Color(0xFF9FC3D8),
    accent = Color(0xFF7DD3FC),
    accentDeep = Color(0xFF38BDF8),
    bubble = Color(0xFFA5F3FC),
    bubbleEdge = Color(0xFF67E8F9),
    glassTint = Color(0x267DD3FC),
    glassBorder = Color(0x597DD3FC),
    track = Color(0x33000000),
    danger = Color(0xFFFFA173),
)

/** 樱粉：浅粉底 + 粉色微光，柔和的浅色玻璃。 */
val EglsSakuraPalette = EglsPalette(
    dark = false,
    backdropTop = Color(0xFFFFF1F5),
    backdropBottom = Color(0xFFFCE7F3),
    glow = Color(0x66F9A8D4),
    ink = Color(0xFF3F1226),
    dim = Color(0xFF8A5A6B),
    accent = Color(0xFFDB2777),
    accentDeep = Color(0xFF9D174D),
    bubble = Color(0xFFFFFFFF),
    bubbleEdge = Color(0xFFF9A8D4),
    glassTint = Color(0x40FFFFFF),
    glassBorder = Color(0x99FFFFFF),
    track = Color(0x14DB2777),
    danger = Color(0xFFB4522A),
)

/** 紫晶：深紫底 + 紫色微光，夜里更沉浸。 */
val EglsVioletPalette = EglsPalette(
    dark = true,
    backdropTop = Color(0xFF241243),
    backdropBottom = Color(0xFF0D0618),
    glow = Color(0x55A78BFA),
    ink = Color(0xFFF5F0FF),
    dim = Color(0xFFB8A9D9),
    accent = Color(0xFFC4B5FD),
    accentDeep = Color(0xFF8B5CF6),
    bubble = Color(0xFFEDE9FE),
    bubbleEdge = Color(0xFFC4B5FD),
    glassTint = Color(0x26A78BFA),
    glassBorder = Color(0x59A78BFA),
    track = Color(0x33000000),
    danger = Color(0xFFFFA173),
)

/** 设置 → 外观 → 主题 里可切换的主题，点一下切到下一个。 */
enum class EglsThemeChoice(val id: String, val label: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅色"),
    DARK("dark", "深色"),
    OCEAN("ocean", "海蓝"),
    SAKURA("sakura", "樱粉"),
    VIOLET("violet", "紫晶");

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
        EglsThemeChoice.OCEAN -> EglsOceanPalette
        EglsThemeChoice.SAKURA -> EglsSakuraPalette
        EglsThemeChoice.VIOLET -> EglsVioletPalette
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
