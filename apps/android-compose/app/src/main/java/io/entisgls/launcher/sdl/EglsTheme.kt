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
 * pick a colour theme (Gauss). The choice is stored in
 * SharedPreferences and applied immediately, without restarting the app.
 * Colour themes also tint the backdrop gradient and glow that the Liquid
 * Glass surfaces refract, which is what makes the glass read as liquid rather
 * than a flat blur.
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
    /** Page background, a solid color. */
    val background: Color,
    /** Card and surface base color. */
    val surface: Color,
    /** Stroke color. */
    val line: Color,
    /** Text drawn on the accent color. */
    val onAccent: Color,
    /** Whether the blur theme is on. */
    val useGlass: Boolean = true,
)

val EglsDarkPalette = EglsPalette(
    dark = true,
    // Neutral grey base, with a faint light difference top to bottom and a
    // slight glow, giving the liquid glass something to refract.
    backdropTop = Color(0xFF17171C),
    backdropBottom = Color(0xFF0A0A0D),
    glow = Color(0x33FFFFFF),
    ink = Color(0xFFF2F2F5),
    dim = Color(0xFF9A9AA4),
    accent = Color(0xFFE6E6EC),
    accentDeep = Color(0xFFB8B8C2),
    bubble = Color(0xFFFFFFFF),
    bubbleEdge = Color(0xFFD9D9E2),
    // Thin glass: a very light white that gets brighter toward the edges. The
    // highlight is layered on by GlassSurface.
    glassTint = Color(0xCC23232B),
    glassBorder = Color(0x40FFFFFF),
    track = Color(0x33000000),
    danger = Color(0xFFFFA173),
    background = Color(0xFF0E0E11),
    surface = Color(0xFF17171B),
    line = Color(0xFF2A2A31),
    onAccent = Color(0xFF0C0C0E),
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
    background = Color(0xFFF4F4F6),
    surface = Color(0xFFFFFFFF),
    line = Color(0xFFE2E2E8),
    onAccent = Color(0xFFFFFFFF),
)




/** Gauss: the blur theme. Rust computes the blur parameters, Kotlin renders them. */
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
    background = Color(0xFFF2F2F4),
    surface = Color(0xFFFFFFFF),
    line = Color(0xFFE2E2E8),
    onAccent = Color(0xFFFFFFFF),
    useGlass = true,
)

/** Theme picked in Settings > Appearance > Theme; one tap moves to the next one. */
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
 * Current theme choice: Compose state persisted in SharedPreferences. Changing
 * it in Settings makes [EglsTheme] recompose with the new palette right away,
 * without a restart.
 */
object EglsAppearance {
    private const val PREFS = "egls_appearance"
    private const val KEY_THEME = "theme"
    private var loaded = false

    var choice by mutableStateOf(EglsThemeChoice.SYSTEM)
        private set

    /** Reads the saved choice on first entry; MainActivity calls this at startup. */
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

    /** Moves to the next theme on tap, used by the Theme row in Settings. */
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

/** Applies the palette for the current theme choice and matches the system bar icons to it. */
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
    // When the light/dark choice is forced, or a colored theme is active, the
    // status and navigation bar icons have to follow or they become unreadable.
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
