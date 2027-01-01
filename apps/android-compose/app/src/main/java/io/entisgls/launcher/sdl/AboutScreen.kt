package io.entisgls.launcher.sdl

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.entisgls.launcher.sdl.glass.Backdrop
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/**
 * Splash screen: a slow theme-coloured glow drifts behind the AaIi wordmark,
 * which fades in letter by letter while a glass progress bar runs along the
 * bottom. The library opens when it finishes; a tap skips it.
 */
@Composable
fun SplashScreen(backdrop: Backdrop, onDone: () -> Unit) {
    val palette = Egls.palette
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        shown = true
        delay(1600)
        onDone()
    }
    val progress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(durationMillis = 1400, easing = LinearEasing),
        label = "splash-progress",
    )
    val drift by rememberInfiniteTransition(label = "splash-drift").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 6000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "splash-drift-value",
    )

    Box(
        Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onDone() },
        contentAlignment = Alignment.Center,
    ) {
        // Two theme-coloured glows drift toward and away from each other behind the wordmark.
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val sway = sin(drift * PI.toFloat()) * w * 0.08f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(palette.glow, Color.Transparent),
                    center = Offset(w * 0.30f + sway, h * 0.38f),
                    radius = w * 0.75f,
                ),
                radius = w * 0.75f,
                center = Offset(w * 0.30f + sway, h * 0.38f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        palette.accent.copy(alpha = if (palette.dark) 0.16f else 0.10f),
                        Color.Transparent,
                    ),
                    center = Offset(w * 0.74f - sway, h * 0.62f),
                    radius = w * 0.70f,
                ),
                radius = w * 0.70f,
                center = Offset(w * 0.74f - sway, h * 0.62f),
            )
        }

        Column(
            Modifier.padding(horizontal = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Each letter fades in and rises in turn as progress advances.
            Row {
                "AaIi".forEachIndexed { index, letter ->
                    val letterProgress = ((progress * 1.6f) - index * 0.18f).coerceIn(0f, 1f)
                    Txt(
                        letter.toString(),
                        size = 64.sp,
                        weight = FontWeight.Black,
                        color = palette.ink,
                        modifier = Modifier
                            .alpha(letterProgress)
                            .graphicsLayer { translationY = (1f - letterProgress) * 26f },
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Txt(
                "多引擎 Galgame 运行环境",
                size = 14.sp,
                color = palette.dim,
                modifier = Modifier.alpha(((progress - 0.35f) / 0.4f).coerceIn(0f, 1f)),
            )
            Spacer(Modifier.height(28.dp))
            // Glass progress bar.
            GlassSurface(
                backdrop = backdrop,
                modifier = Modifier.fillMaxWidth(0.72f),
                shape = RoundedCornerShape(999.dp),
                contentPadding = 4.dp,
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(progress.coerceAtLeast(0.04f))
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .alpha(0.9f),
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(
                                    palette.accent.copy(alpha = 0.45f),
                                    palette.accent,
                                )
                            )
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Txt(
                "版本 ${EglsPrefs.VERSION}",
                size = 12.sp,
                color = palette.dim,
                modifier = Modifier.alpha(((progress - 0.55f) / 0.4f).coerceIn(0f, 1f)),
            )
        }
    }
}

/**
 * About screen, reached from Settings -> About. Update checks, the disclaimer
 * and the user group live here, not in Settings.
 */
@Composable
fun AboutScreen(
    backdrop: Backdrop,
    updateStatus: String?,
    onCheckUpdate: () -> Unit,
    onOpenDisclaimer: () -> Unit,
    onOpenGroup: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val palette = Egls.palette
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onBack,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(EglsGlyph.BACK, palette.ink, side = 20.dp)
            }
            Spacer(Modifier.size(6.dp))
            Txt("关于", size = 26.sp, weight = FontWeight.Black)
        }
        Spacer(Modifier.height(16.dp))

        // Brand card.
        GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 26.dp) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Txt("AaIi", size = 44.sp, weight = FontWeight.Black)
                Spacer(Modifier.height(8.dp))
                Txt(
                    "在手机上运行你自己的 Galgame\nEGLS · YU-RIS · SystemNNN · BGI · CMVS",
                    size = 13.sp,
                    color = palette.dim,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(14.dp))
                StatusPill("版本 ${EglsPrefs.VERSION}", emphasize = true)
            }
        }
        Spacer(Modifier.height(18.dp))

        // Update, disclaimer and group entries.
        GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
            GlassLinkRow(
                label = "检查更新",
                value = updateStatus ?: EglsPrefs.VERSION,
                onClick = onCheckUpdate,
                backdrop = backdrop,
                glyph = EglsGlyph.RESET,
            )
            GlassDivider()
            GlassLinkRow(
                label = "免责声明",
                onClick = onOpenDisclaimer,
                backdrop = backdrop,
                glyph = EglsGlyph.SHIELD,
            )
            GlassDivider()
            GlassLinkRow(
                label = "意见反馈",
                value = "GitHub Issue",
                onClick = { openUrl(context, "https://github.com/virginiauleec39/AaIi/issues/new") },
                backdrop = backdrop,
                glyph = EglsGlyph.CHAT,
            )
            GlassDivider()
            GlassLinkRow(
                label = "QQ 群",
                value = "1057709529",
                onClick = { openUrl(context, "https://qun.qq.com/universal-share/share?ac=1&authKey=zWRnO3V5e5Bm%2FUBD9S5EfGEue4E2v07F6UCXVwa311RlDfsv2zRTmaXiiPnMidlI&busi_data=eyJncm91cENvZGUiOiIxMDU3NzA5NTI5IiwidG9rZW4iOiJ4UzFxQTVNWkpGWEE0MEJDVk9kcDUzSHRyUzgwZVQ4dGpCNUlRdDhVWktrL3ZZTmQyK0JDYlc1UlBZZWNUZ2lBIiwidWluIjoiMjQ3MjU3NzAyMSJ9&data=GReIz3-Zg-9gtB4k8015P_iZBRvYETSvWAcqiSAVW7iJoUYEQUGxfZKvJbJ4TncydR4_XJ5x4KBbuFek-2rFuA&svctype=4&tempid=h5_group_info") },
                backdrop = backdrop,
                glyph = EglsGlyph.CHAT,
            )
            GlassDivider()
            GlassLinkRow(
                label = "用户群组",
                value = EglsPrefs.GROUP_LABEL,
                onClick = onOpenGroup,
                backdrop = backdrop,
                glyph = EglsGlyph.CHAT,
            )
        }
        Spacer(Modifier.height(18.dp))

        // Open-source runtimes.
        SectionLabel("开源运行时")
        GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
            EglsPrefs.RUNTIME_REPOS.forEachIndexed { index, repo ->
                if (index > 0) GlassDivider()
                GlassLinkRow(
                    label = repo.label,
                    value = repo.license,
                    onClick = { openUrl(context, repo.url) },
                    backdrop = backdrop,
                    glyph = EglsGlyph.INFO,
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        Txt(
            "AaIi 只提供运行环境，不包含任何游戏内容。游戏版权归各自的权利人所有，请支持正版。",
            size = 12.sp,
            color = palette.dim,
            lineHeight = 18.sp,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
        Spacer(Modifier.height(150.dp))
    }
}
