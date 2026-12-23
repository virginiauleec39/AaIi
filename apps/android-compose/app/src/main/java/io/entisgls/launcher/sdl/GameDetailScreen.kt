package io.entisgls.launcher.sdl

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Detail page of one library entry — opened by tapping a row.
 *
 * Only what belongs to a single game lives here: cover, name, readiness and
 * the launch button. 编辑 / 引擎设置 / 移出 are **not** repeated here; they are
 * the long-press menu (see [GlassContextMenu]).
 */
@Composable
fun GameDetailScreen(
    controller: EglsController,
    game: ResourceStore.Game,
    backdrop: Backdrop,
    onBack: () -> Unit,
) {
    val palette = Egls.palette
    val cover = controller.covers.images[game.id]
    val context = LocalContext.current
    // 启动 EXE：游戏目录顶层的 .exe 候选（SAF 目录在后台线程读，避免卡首帧）。
    var exes by remember(game.id) { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(game.id) {
        exes = withContext(Dispatchers.IO) { controller.exeCandidates(game) }
    }
    var engine by remember(game.id) {
        // 手动选的启动 EXE 可能只存在按目录存的第二份里（重装/重新导入后），
        // 打开详情页时先把它找回來显示，不要一进来就显示「自动」。
        val stored = EglsPrefs.readEngineForGame(context, game)
        mutableStateOf(
            if (stored.exe.isBlank()) stored.copy(exe = EglsPrefs.readExeChoice(context, game))
            else stored
        )
    }
    // 已保存的选择立刻认，不等目录列表读完；否则列表没读完时点一下会把
    // 选择从「自动」开始切，等于把上次选的汉化 EXE 冲掉。
    val choseManually = engine.exe.isNotEmpty()
    // 存档：导入 zip / WebDAV 上传下载，结果显示在存档卡片里。
    var saveStatus by remember(game.id) { mutableStateOf<String?>(null) }
    var saveBusy by remember(game.id) { mutableStateOf(false) }
    val saveScope = androidx.compose.runtime.rememberCoroutineScope()
    fun runSave(action: suspend () -> String) {
        if (saveBusy) return
        saveBusy = true
        saveScope.launch {
            saveStatus = try {
                withContext(Dispatchers.IO) { action() }
            } catch (error: Exception) {
                "操作失败：${error.message ?: error.javaClass.simpleName}"
            }
            saveBusy = false
        }
    }
    val pickSaveZip = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runSave {
                val dir = SaveSync.gameDir(context, game)
                    ?: return@runSave "读不到游戏目录（SAF 目录需要「所有文件访问」权限）。"
                val count = context.contentResolver.openInputStream(uri)?.use { input ->
                    SaveSync.importZip(dir, input)
                } ?: 0
                if (count > 0) "已导入 $count 个存档文件。" else "这个 zip 里没有可导入的存档文件。"
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
    ) {
        Spacer(Modifier.height(14.dp))

        // ---- Header: back chevron + page title -------------------------------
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
            Spacer(Modifier.width(6.dp))
            Txt("游戏", Modifier.weight(1f), size = 26.sp, weight = FontWeight.Black)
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

        // ---- Cover + name ----------------------------------------------------
        GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(width = 108.dp, height = 144.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(palette.track),
                    contentAlignment = Alignment.Center,
                ) {
                    if (cover != null) {
                        Image(
                            bitmap = cover,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize(),
                        )
                    } else {
                        Txt(
                            game.name.trim().take(1).uppercase().ifEmpty { "?" },
                            size = 40.sp,
                            weight = FontWeight.Black,
                            color = palette.accent,
                        )
                    }
                }
                Spacer(Modifier.width(16.dp))
                Txt(game.name, Modifier.weight(1f), size = 19.sp, weight = FontWeight.Bold, maxLines = 4)
            }
        }

        Spacer(Modifier.height(16.dp))

        // ---- 启动 EXE：点一下切到目录里的下一个 .exe（自动 → a.exe → b.exe → 自动）----
        // 自动时若识别到汉化启动文件（*_sc.exe / *_chs.exe 等），直接显示它，
        // 让用户知道启动会优先加载汉化版，而不是原版 EXE。
        val autoChineseExe = if (choseManually) null else ChinesePatchExe.detect(exes)
        GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
            GlassLinkRow(
                label = "启动 EXE",
                value = when {
                    choseManually -> engine.exe
                    autoChineseExe != null -> "自动（汉化：$autoChineseExe）"
                    else -> "自动"
                },
                onClick = {
                    // 目录列表还没读完时不响应，避免把已保存的选择冲掉。
                    if (exes.isEmpty()) return@GlassLinkRow
                    val options = listOf("") + exes
                    val current = engine.exe.takeIf { it in options } ?: ""
                    val next = options[(options.indexOf(current) + 1) % options.size]
                    val updated = engine.copy(exe = next)
                    engine = updated
                    // 两份都存：按条目 id 的引擎设置 + 按游戏目录的稳定存档。
                    EglsPrefs.writeEngineForGame(context, game, updated)
                    EglsPrefs.writeExeChoice(context, game, next)
                },
                backdrop = backdrop,
                glyph = EglsGlyph.PLAY,
            )
        }

        Spacer(Modifier.height(16.dp))

        // ---- 存档：导入 / WebDAV 同步 ------------------------------------------
        Spacer(Modifier.height(16.dp))
        GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
            GlassLinkRow(
                label = "导入存档",
                value = "zip",
                onClick = { pickSaveZip.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                backdrop = backdrop,
                glyph = EglsGlyph.FOLDER,
                enabled = !saveBusy,
            )
            GlassDivider()
            GlassLinkRow(
                label = "上传存档到 WebDAV",
                onClick = { runSave { SaveSync.upload(context, game) } },
                backdrop = backdrop,
                glyph = EglsGlyph.SDCARD,
                enabled = !saveBusy,
            )
            GlassDivider()
            GlassLinkRow(
                label = "从 WebDAV 下载存档",
                onClick = { runSave { SaveSync.download(context, game) } },
                backdrop = backdrop,
                glyph = EglsGlyph.RESET,
                enabled = !saveBusy,
            )
            saveStatus?.let { status ->
                Spacer(Modifier.height(10.dp))
                Txt(status, size = 12.sp, color = palette.dim, lineHeight = 17.sp)
            }
        }

        Spacer(Modifier.height(16.dp))

        // ---- Launch ----------------------------------------------------------
        GlassButton(
            label = "启动",
            onClick = { controller.launchGame(game.id) },
            backdrop = backdrop,
            modifier = Modifier.fillMaxWidth(),
            glyph = EglsGlyph.PLAY,
            accent = true,
            enabled = !controller.isImporting,
        )

        Spacer(Modifier.height(150.dp))
    }
}

/**
 * The long-press menu: a small liquid-glass card that pops up **next to the
 * pressed row** (not a full-screen dialog) with the per-game actions.
 *
 * @param anchor window coordinates of the long press.
 * @param containerOrigin window coordinates of the overlay container.
 * @param containerSize overlay container size, used to keep the card on screen.
 */
@Composable
fun GlassContextMenu(
    game: ResourceStore.Game,
    anchor: IntOffset,
    containerOrigin: IntOffset,
    containerSize: IntSize,
    backdrop: Backdrop,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onEngineSettings: () -> Unit,
    onRemove: () -> Unit,
) {
    val density = LocalDensity.current
    val items = if (game.legacy) 2 else 3
    val cardWidthPx = with(density) { 188.dp.toPx() }
    val cardHeightPx = with(density) { (46 * items + 20).dp.toPx() }
    val gap = with(density) { 8.dp.toPx() }

    // Local position of the press inside the overlay container.
    val localX = (anchor.x - containerOrigin.x).toFloat()
    val localY = (anchor.y - containerOrigin.y).toFloat()
    // Open to the right/below the finger, then clamp inside the container.
    val x = localX.coerceIn(gap, (containerSize.width - cardWidthPx - gap).coerceAtLeast(gap))
    val y = (localY + gap / 2f).coerceIn(gap, (containerSize.height - cardHeightPx - gap).coerceAtLeast(gap))

    val progress by animateFloatAsState(
        targetValue = 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 900f),
        label = "egls-menu-in",
    )

    Box(Modifier.fillMaxSize()) {
        // Transparent scrim: tap anywhere outside to close.
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Transparent)
                .pointerInput(Unit) { detectTapGestures { onDismiss() } }
        )
        GlassSurface(
            backdrop = backdrop,
            modifier = Modifier
                .graphicsLayer {
                    // Grows out of the finger.
                    translationX = x
                    translationY = y
                    scaleX = 0.86f + 0.14f * progress
                    scaleY = 0.86f + 0.14f * progress
                    alpha = progress
                }
                .width(188.dp),
            shape = RoundedCornerShape(22.dp),
            contentPadding = 10.dp,
            lensLift = 16.dp,
            lensCurvature = 30.dp,
        ) {
            MenuItem("编辑游戏", EglsGlyph.EDIT, onEdit)
            GlassDivider()
            MenuItem("引擎设置", EglsGlyph.SLIDERS, onEngineSettings)
            if (!game.legacy) {
                GlassDivider()
                MenuItem("移出游戏", EglsGlyph.TRASH, onRemove)
            }
        }
    }
}

/** One row of [GlassContextMenu]: icon + label, no description. */
@Composable
private fun MenuItem(label: String, glyph: EglsGlyph, onClick: () -> Unit) {
    val palette = Egls.palette
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(glyph, palette.accent, side = 18.dp)
        Spacer(Modifier.width(10.dp))
        Txt(label, size = 14.sp, weight = FontWeight.Medium)
    }
}
