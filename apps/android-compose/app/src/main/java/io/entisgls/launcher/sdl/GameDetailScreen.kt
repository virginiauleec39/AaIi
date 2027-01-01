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
import io.entisgls.launcher.sdl.glass.Backdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Detail page of one library entry, opened by tapping a row.
 *
 * Only what belongs to a single game lives here: cover, name, readiness and
 * the launch button. Edit, engine settings and remove are not repeated here;
 * they live in the long-press menu (see [GlassContextMenu]).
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
    // Launch EXE: .exe candidates at the top of the game folder. SAF trees are
    // read on a background thread so the first frame does not stall.
    var exes by remember(game.id) { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(game.id) {
        exes = withContext(Dispatchers.IO) { controller.exeCandidates(game) }
    }
    var engine by remember(game.id) {
        // A manually picked launch EXE may only exist in the per-directory second
        // copy (after reinstall or re-import). Look it up when the page opens
        // instead of starting out on "auto".
        val stored = EglsPrefs.readEngineForGame(context, game)
        mutableStateOf(
            if (stored.exe.isBlank()) stored.copy(exe = EglsPrefs.readExeChoice(context, game))
            else stored
        )
    }
    // Trust a saved choice immediately instead of waiting for the directory list
    // to load. Otherwise a tap before the list arrives starts the choice from
    // "auto" and overwrites the previously picked Chinese-patched EXE.
    val choseManually = engine.exe.isNotEmpty()
    // Saves: import a zip or upload and download through WebDAV; the result is
    // shown in the save card.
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

        // Header: back chevron and page title.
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

        // Cover and name.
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


        // Saves: import and WebDAV sync.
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

        // Launch.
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
 * The long-press menu: a small liquid-glass card that pops up next to the
 * pressed row (not a full-screen dialog) with the per-game actions.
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

    // Press position inside the overlay container.
    val localX = (anchor.x - containerOrigin.x).toFloat()
    val localY = (anchor.y - containerOrigin.y).toFloat()
    // Open to the right and below the finger, then clamp inside the container.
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

/** One row of [GlassContextMenu]: icon and label, no description. */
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
