package io.entisgls.launcher.sdl

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.delay

/**
 * 启动页：打开 App 时先停留一小会儿的品牌页，液态玻璃卡片里是 AaIi 与版本号，
 * 淡入后自动进入游戏库。点一下可以跳过等待。
 */
@Composable
fun SplashScreen(backdrop: Backdrop, onDone: () -> Unit) {
    val palette = Egls.palette
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        shown = true
        delay(1300)
        onDone()
    }
    val fade by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(durationMillis = 450),
        label = "splash-fade",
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
        GlassSurface(
            backdrop = backdrop,
            modifier = Modifier
                .padding(horizontal = 44.dp)
                .fillMaxWidth()
                .alpha(fade)
                .graphicsLayer {
                    val scale = 0.96f + 0.04f * fade
                    scaleX = scale
                    scaleY = scale
                },
            contentPadding = 28.dp,
        ) {
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Txt("AaIi", size = 44.sp, weight = FontWeight.Black, color = palette.ink)
                Spacer(Modifier.height(8.dp))
                Txt(
                    "多引擎 Galgame 运行环境",
                    size = 13.sp,
                    color = palette.dim,
                )
                Spacer(Modifier.height(14.dp))
                StatusPill("版本 ${EglsPrefs.VERSION}", emphasize = true)
            }
        }
    }
}

/**
 * 关于界面：版本、检查更新、免责声明、用户群组与开源运行时仓库，
 * 入口在首页（启动页）右上角的 ⓘ。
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

        // ---- 品牌卡 -----------------------------------------------------------
        GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 22.dp) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Txt("AaIi", size = 36.sp, weight = FontWeight.Black)
                Spacer(Modifier.height(6.dp))
                Txt("多引擎 Galgame 运行环境", size = 13.sp, color = palette.dim)
                Spacer(Modifier.height(12.dp))
                StatusPill("版本 ${EglsPrefs.VERSION}", emphasize = true)
            }
        }
        Spacer(Modifier.height(18.dp))

        // ---- 更新 / 免责 / 群组 -------------------------------------------------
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
                label = "用户群组",
                value = EglsPrefs.GROUP_LABEL,
                onClick = onOpenGroup,
                backdrop = backdrop,
                glyph = EglsGlyph.CHAT,
            )
        }
        Spacer(Modifier.height(18.dp))

        // ---- 开源运行时 ---------------------------------------------------------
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
        Spacer(Modifier.height(150.dp))
    }
}
