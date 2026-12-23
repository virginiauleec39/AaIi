package io.entisgls.launcher.sdl

import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop

/**
 * Game library page.
 *
 * Deliberately plain: a title, the folders the user added and the status of the
 * selected one. Nothing is bundled with the APK — every entry is a folder the
 * user granted through the system picker.
 *
 * Interaction model:
 *  * tap an entry → open its detail page ([onOpen]);
 *  * long press an entry → action menu (移出 / 引擎设置 / 编辑).
 */
@Composable
fun HomeScreen(
    controller: EglsController,
    backdrop: Backdrop,
    onAddGame: () -> Unit,
    onOpen: (String) -> Unit,
    // 长按：把按压点在窗口里的坐标一起交出去，菜单就贴着手指弹出。
    onLongPress: (ResourceStore.Game, IntOffset) -> Unit,
    // 右上角 ⓘ：关于界面（检查更新 / 免责声明 / 用户群组）。
    onOpenAbout: () -> Unit = {},
) {
    val palette = Egls.palette
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
    ) {
        Spacer(Modifier.height(18.dp))

        // ---- Title -----------------------------------------------------------
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt("AaIi", Modifier.weight(1f), size = 30.sp, weight = FontWeight.Black)
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onOpenAbout,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(EglsGlyph.INFO, palette.dim, side = 22.dp)
            }
            Spacer(Modifier.size(8.dp))
            StatusPill(
                when (controller.check) {
                    EglsController.Check.READY -> "就绪"
                    EglsController.Check.CHECKING -> "检查中"
                    EglsController.Check.BLOCKED -> "不可用"
                },
                emphasize = controller.check == EglsController.Check.READY,
            )
        }
        Spacer(Modifier.height(16.dp))

        // ---- One-shot notice -------------------------------------------------
        controller.notice?.let { message ->
            GlassSurface(
                backdrop = backdrop,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { controller.notice = null },
                tint = palette.accent.copy(alpha = 0.16f),
                contentPadding = 14.dp,
            ) {
                Txt(message, size = 13.sp, lineHeight = 18.sp)
            }
            Spacer(Modifier.height(10.dp))
        }

        // ---- Import progress -------------------------------------------------
        controller.importState?.takeIf { it.running }?.let { state ->
            GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Txt(
                        state.message.ifEmpty { "正在导入…" },
                        Modifier.weight(1f),
                        size = 12.sp,
                        color = palette.dim,
                        maxLines = 2,
                    )
                    Spacer(Modifier.size(8.dp))
                    Txt(
                        "取消",
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { controller.cancelImport() },
                        size = 12.sp,
                        weight = FontWeight.SemiBold,
                        color = palette.accent,
                    )
                }
                Spacer(Modifier.height(8.dp))
                GlassProgress(
                    permille = state.permille,
                    indeterminate = state.permille < 0,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(10.dp))
        }

        // ---- Library ---------------------------------------------------------
        if (controller.games.isEmpty()) {
            GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 18.dp) {
                Txt("还没有游戏", size = 16.sp, weight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                GlassButton(
                    label = "添加游戏文件夹",
                    onClick = onAddGame,
                    backdrop = backdrop,
                    glyph = EglsGlyph.FOLDER,
                    accent = true,
                    enabled = !controller.isImporting,
                )
            }
        } else {
            GlassSurface(
                backdrop = backdrop,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = 6.dp,
            ) {
                controller.games.forEachIndexed { index, game ->
                    val selected = game.id == controller.selectedId
                    // 行在窗口中的位置，长按坐标要加上它才是屏幕坐标。
                    var rowOrigin by remember(game.id) { androidx.compose.runtime.mutableStateOf(IntOffset.Zero) }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (selected) palette.accent.copy(alpha = 0.12f) else Color.Transparent)
                            .onGloballyPositioned { coordinates ->
                                rowOrigin = IntOffset(
                                    coordinates.positionInWindow().x.roundToInt(),
                                    coordinates.positionInWindow().y.roundToInt(),
                                )
                            }
                            // Tap = open the detail page, long press = popup menu.
                            .pointerInput(game.id) {
                                detectTapGestures(
                                    onTap = {
                                        controller.select(game.id)
                                        onOpen(game.id)
                                    },
                                    onLongPress = { offset ->
                                        controller.select(game.id)
                                        onLongPress(
                                            game,
                                            IntOffset(
                                                rowOrigin.x + offset.x.roundToInt(),
                                                rowOrigin.y + offset.y.roundToInt(),
                                            ),
                                        )
                                    },
                                )
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Cover art: cached local image or VNDB fetch, with the
                        // game's initial as a neutral placeholder meanwhile.
                        GameCover(controller, game, selected)
                        Spacer(Modifier.size(12.dp))
                        Column(Modifier.weight(1f)) {
                            Txt(
                                game.name,
                                size = 15.sp,
                                weight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 2,
                            )
                        }
                        if (selected) {
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(palette.accent)
                            )
                        }
                    }
                    if (index != controller.games.lastIndex) GlassDivider()
                }
            }
        }

        // Clears the floating buttons and the navigation bar.
        Spacer(Modifier.height(180.dp))
    }
}

/**
 * 48x64dp book-style cover for one library entry. The bitmap is loaded off
 * the main thread by [GameCoverLoader] (local art first, then VNDB); until it
 * arrives a glass tile with the game's initial is shown.
 */
@Composable
private fun GameCover(
    controller: EglsController,
    game: ResourceStore.Game,
    selected: Boolean,
) {
    val palette = Egls.palette
    val bitmap = controller.covers.images[game.id]
    Box(
        Modifier
            .size(width = 48.dp, height = 64.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) palette.accent.copy(alpha = 0.22f) else palette.track),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        } else {
            Txt(
                game.name.trim().take(1).uppercase().ifEmpty { "?" },
                size = 20.sp,
                weight = FontWeight.Black,
                color = if (selected) palette.accent else palette.dim,
            )
        }
    }
}
