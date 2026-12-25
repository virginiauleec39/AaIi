package io.entisgls.launcher.sdl

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.entisgls.launcher.sdl.glass.layerBackdrop
import io.entisgls.launcher.sdl.glass.rememberLayerBackdrop
import io.entisgls.launcher.sdl.glass.drawBackdrop




/**
 * EGLS launcher entry point.
 *
 * One Compose activity with two icon tabs (game library / settings) over a
 * single Liquid Glass backdrop layer. The game itself runs in [GameActivity]
 * (SDL3 + the native WineDvlo runtime).
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Edge-to-edge: the Compose root pads itself with safeDrawing insets, so
        // the particle backdrop flows under the status and navigation bars.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // Transparent navigation bar: Android would otherwise paint a translucent
        // scrim behind it for contrast, which reads as a solid "wall" at the bottom.
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        // System bar icons follow the system theme, matching the Compose palette.
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
        // 先读回上次选的主题，第一帧就是用户选的配色，不闪一下系统配色。
        EglsAppearance.load(this)
        setContent { EglsTheme { EglsRoot() } }
    }
}

@Composable
private fun EglsRoot() {
    val context = LocalContext.current
    val activity = LocalActivity.current as? ComponentActivity
    val controller = remember { EglsController(context.applicationContext) }
    val backdrop = rememberLayerBackdrop()
    val palette = Egls.palette

    var tab by rememberSaveable { mutableIntStateOf(0) }
    // Detail page of one library entry (null = the plain library list).
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    // Per-game engine settings page (null = closed).
    var engineGameId by rememberSaveable { mutableStateOf<String?>(null) }
    // Long-press menu target + where the finger was (window coordinates).
    var menuGame by remember { mutableStateOf<ResourceStore.Game?>(null) }
    var menuAnchor by remember { mutableStateOf(androidx.compose.ui.unit.IntOffset.Zero) }
    var editGame by remember { mutableStateOf<ResourceStore.Game?>(null) }
    var removeGame by remember { mutableStateOf<ResourceStore.Game?>(null) }
    var showPsbDialog by remember { mutableStateOf(false) }
    var showRegistryDialog by remember { mutableStateOf(false) }
    var showPermissionDialog by remember { mutableStateOf(false) }
    var showLogDialog by remember { mutableStateOf(false) }
    var showDisclaimerDialog by remember { mutableStateOf(false) }
    // 启动页（打开 App 时的品牌页，淡入后自动进入；点一下跳过）。
    var splashDone by remember { mutableStateOf(false) }
    // 关于界面（首页右上角 ⓘ 进入）。
    var showAbout by remember { mutableStateOf(false) }
    var showWebDavDialog by remember { mutableStateOf(false) }
    var showAiTranslateDialog by remember { mutableStateOf(false) }
    // Window position / size of the overlay container, used to place the menu.
    var rootOrigin by remember { mutableStateOf(androidx.compose.ui.unit.IntOffset.Zero) }
    var rootSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }

    // A removed entry must not leave a page open on a dead id.
    val detailGame = controller.gameById(detailId)
    val engineGame = controller.gameById(engineGameId)
    // Closed outside composition so a removal or a reload can drop the page.
    androidx.compose.runtime.LaunchedEffect(detailId, engineGameId, controller.games) {
        if (detailId != null && controller.gameById(detailId) == null) detailId = null
        if (engineGameId != null && controller.gameById(engineGameId) == null) engineGameId = null
    }
    // System back walks the pages back before leaving the activity.
    androidx.activity.compose.BackHandler(enabled = menuGame != null) { menuGame = null }
    androidx.activity.compose.BackHandler(enabled = engineGameId != null) { engineGameId = null }
    androidx.activity.compose.BackHandler(enabled = engineGameId == null && detailId != null) { detailId = null }
    androidx.activity.compose.BackHandler(enabled = showAbout) { showAbout = false }

    // Attach the importer listener on resume (also refreshes readiness after
    // returning from a game) and detach it on pause.
    DisposableEffect(activity) {
        if (activity == null) {
            controller.attach()
            onDispose { controller.detach() }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> controller.attach()
                    Lifecycle.Event.ON_PAUSE -> controller.detach()
                    else -> Unit
                }
            }
            activity.lifecycle.addObserver(observer)
            onDispose {
                activity.lifecycle.removeObserver(observer)
                controller.detach()
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose { controller.dispose() }
    }

    // System folder picker: a game is a tree the user grants read/write on.
    val pickTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                context.contentResolver.takePersistableUriPermission(tree, flags)
                controller.beginImport(tree)
            } catch (error: SecurityException) {
                controller.notice = "所选文件夹没有读写授权，请重新选择可写的游戏文件夹。"
            }
        }
    }
    // Document picker for an optional E-mote driver DLL (copied as data only).
    val pickDriver = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) controller.importDriver(uri)
    }
    // Document picker for a custom font (TTF / OTF / TTC / OTC).
    val pickFont = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) controller.importCustomFont(uri)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(palette.backdropTop)
            .onGloballyPositioned { coordinates ->
                rootOrigin = androidx.compose.ui.unit.IntOffset(
                    coordinates.positionInWindow().x.toInt(),
                    coordinates.positionInWindow().y.toInt(),
                )
                rootSize = coordinates.size
            }
    ) {
        // Particle layer recorded by the Liquid Glass backdrop: every glass
        // surface samples, blurs and refracts it (and the rising bubbles).
        EglsBubbleBackdrop(Modifier.matchParentSize().layerBackdrop(backdrop))

        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    showAbout -> AboutScreen(
                        backdrop = backdrop,
                        updateStatus = controller.updateStatus,
                        onCheckUpdate = { controller.checkUpdates(manual = true) },
                        onOpenDisclaimer = { showDisclaimerDialog = true },
                        onOpenGroup = { openGroup(context) },
                        onBack = { showAbout = false },
                    )
                    // Per-game engine settings (from the long-press menu).
                    engineGame != null -> EngineSettingsScreen(
                        game = engineGame,
                        backdrop = backdrop,
                        onBack = { engineGameId = null },
                        onRuntimeChanged = { controller.refreshReadinessIfSelected(engineGame.id) },
                    )
                    tab == 0 && detailGame != null -> GameDetailScreen(
                        controller = controller,
                        game = detailGame,
                        backdrop = backdrop,
                        onBack = { detailId = null },
                    )
                    tab == 1 -> AiScreen(controller = controller, backdrop = backdrop)
                    tab == 0 -> HomeScreen(
                        controller = controller,
                        backdrop = backdrop,
                        onAddGame = { if (!controller.isImporting) pickTree.launch(null) },
                        onOpen = { id -> detailId = id },
                        onLongPress = { game, anchor ->
                            menuAnchor = anchor
                            menuGame = game
                        },
                    )
                    else -> SettingsScreen(
                        controller = controller,
                        backdrop = backdrop,
                        onOpenRegistry = { showRegistryDialog = true },
                        onOpenLogs = { showLogDialog = true },
                        onCheckPermissions = { showPermissionDialog = true },
                        onEditPsb = { showPsbDialog = true },
                        onPickDriver = { pickDriver.launch(arrayOf("*/*")) },
                        onPickFont = { pickFont.launch(arrayOf("*/*")) },
                        onClearFont = { controller.clearCustomFont() },
                        customFontName = controller.customFontName,
                        allFilesAccess = AliceSoftRuntime.hasAllFilesAccess(),
                        onAllFilesAccess = { requestAllFilesAccess(context, controller) },
                        onOpenAbout = { showAbout = true },
                        onOpenWebDav = { showWebDavDialog = true },
                        onOpenAiTranslate = { showAiTranslateDialog = true },
                    )
                }
            }
            // Room for the floating navigation bar.
            Spacer(Modifier.height(92.dp))
        }

        // Floating (detached) navigation bar, centred at the bottom.
        GlassNavBar(
            backdrop = backdrop,
            glyphs = listOf(EglsGlyph.LIBRARY, EglsGlyph.CHAT, EglsGlyph.SLIDERS),
            current = tab,
            onSelect = {
                tab = it
                detailId = null
                engineGameId = null
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 64.dp, vertical = 14.dp)
                .fillMaxWidth(),
        )

        // Floating actions: launch (primary) + add folder (secondary), classic
        // Material FAB placement above the navigation bar.
        if (tab == 0 && detailGame == null && engineGame == null) {
            Column(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 20.dp, bottom = 96.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MiniGlassFab(
                    backdrop = backdrop,
                    glyph = EglsGlyph.PLUS,
                    onClick = { if (!controller.isImporting) pickTree.launch(null) },
                )
                EglsFab(
                    glyph = EglsGlyph.PLAY,
                    onClick = { controller.launch() },
                    enabled = controller.canLaunch,
                )
            }
        }

        // Long-press menu: small glass card anchored at the finger.
        menuGame?.let { game ->
            GlassContextMenu(
                game = game,
                anchor = menuAnchor,
                containerOrigin = rootOrigin,
                containerSize = rootSize,
                backdrop = backdrop,
                onDismiss = { menuGame = null },
                onEdit = { menuGame = null; editGame = game },
                onEngineSettings = { menuGame = null; engineGameId = game.id },
                onRemove = { menuGame = null; removeGame = game },
            )
        }

        if (showPsbDialog) {
            PsbKeyDialog(controller = controller, backdrop = backdrop, onDismiss = { showPsbDialog = false })
        }
        if (showPermissionDialog) {
            PermissionsDialog(controller = controller, backdrop = backdrop, onDismiss = { showPermissionDialog = false })
        }
        if (showLogDialog) {
            StartupLogDialog(backdrop = backdrop, onDismiss = { showLogDialog = false })
        }
        if (showRegistryDialog) {
            RegistryDialog(controller = controller, backdrop = backdrop, onDismiss = { showRegistryDialog = false })
        }
        if (showAiTranslateDialog) {
            AiTranslateDialog(backdrop = backdrop, onDismiss = { showAiTranslateDialog = false })
        }
        if (showWebDavDialog) {
            WebDavDialog(backdrop = backdrop, onDismiss = { showWebDavDialog = false })
        }
        if (showDisclaimerDialog) {
            DisclaimerDialog(backdrop = backdrop, onDismiss = { showDisclaimerDialog = false })
        }
        if (controller.needsAllFilesAccess) {
            AllFilesAccessDialog(
                backdrop = backdrop,
                onDismiss = { controller.needsAllFilesAccess = false },
                onGrant = {
                    controller.needsAllFilesAccess = false
                    requestAllFilesAccess(context, controller)
                },
            )
        }
        editGame?.let { game ->
            EditGameDialog(controller = controller, game = game, backdrop = backdrop, onDismiss = { editGame = null })
        }
        removeGame?.let { game ->
            RemoveGameDialog(controller = controller, game = game, backdrop = backdrop, onDismiss = { removeGame = null })
        }
        if (!splashDone) {
            SplashScreen(backdrop = backdrop, onDone = { splashDone = true })
        }
        controller.updateInfo?.let { info ->
            UpdateDialog(info = info, backdrop = backdrop, onDismiss = { controller.dismissUpdate() })
        }
    }
}

    /** Opens the system page for "all files access" (optional; lets the AliceSoft runtime read local folders in place). */
    private fun requestAllFilesAccess(context: android.content.Context, controller: EglsController) {
        if (AliceSoftRuntime.hasAllFilesAccess()) {
            controller.notice = "已允许所有文件访问。"
            return
        }
        try {
            val intent = if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    android.net.Uri.parse("package:" + context.packageName),
                )
            } else {
                android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + context.packageName))
            }
            context.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (error: Exception) {
            controller.notice = "无法打开系统设置：${error.message}"
        }
    }

/** Smaller glass variant of the floating button, used for "add folder". */
@Composable
private fun MiniGlassFab(
    backdrop: io.entisgls.launcher.sdl.glass.Backdrop,
    glyph: EglsGlyph,
    onClick: () -> Unit,
) {
    val palette = Egls.palette
    Box(
        Modifier
            .size(48.dp)
            .drawBackdrop(
                backdrop = backdrop,
                shape = { CircleShape },
                effects = {
                    vibrancy()
                    blur(4.dp.toPx())
                    lens(10.dp.toPx(), 22.dp.toPx())
                },
                onDrawSurface = { drawRect(palette.glassTint) },
            )
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Glyph(glyph, palette.ink, side = 20.dp)
    }
}
