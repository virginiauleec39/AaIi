package io.entisgls.launcher.sdl

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.entisgls.launcher.sdl.glass.Backdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Settings page.
 *
 * Rules followed here:
 *  * one control per row: label on the left, control on the right;
 *  * no descriptions, subtitles, footers or feature blurbs anywhere;
 *  * engine options are per game and live on [EngineSettingsScreen].
 *
 * Groups: appearance, font, storage and permissions, Codes32 registry, game,
 * save sync, about.
 */
@Composable
fun SettingsScreen(
    controller: EglsController,
    backdrop: Backdrop,
    onOpenRegistry: () -> Unit,
    onOpenLogs: () -> Unit,
    onCheckPermissions: () -> Unit,
    onEditPsb: () -> Unit,
    onPickDriver: () -> Unit,
    onPickFont: () -> Unit,
    onClearFont: () -> Unit,
    customFontName: String?,
    allFilesAccess: Boolean,
    onAllFilesAccess: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenWebDav: () -> Unit,
) {
    val context = LocalContext.current
    val palette = Egls.palette
    // uiMode carries the system night mode; the palette follows it.
    val systemDark = LocalConfiguration.current.uiMode and 0x30 == 0x20
    // Volumes the app can see: internal storage plus every SD card and USB volume.
    val volumes = remember { StorageVolumes.labels(context) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
    ) {
        Spacer(Modifier.height(18.dp))
        Txt("设置", size = 30.sp, weight = FontWeight.Black)
        Spacer(Modifier.height(18.dp))

        // Theme cycles on each tap: follow system, light, dark, Material 3
        // Expressive, Mochi UI, Miuix. It applies at once and is remembered
        // for the next launch.
        SectionLabel("外观")
        GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
            GlassLinkRow(
                label = "主题",
                value = EglsAppearance.choice.label,
                onClick = { EglsAppearance.cycle(context) },
                backdrop = backdrop,
                glyph = EglsGlyph.SLIDERS,
            )
            GlassDivider()
            ValueRow(
                label = "当前配色",
                value = if (palette.dark) "深色" else "浅色",
            )
            GlassDivider()
            ValueRow(label = "系统外观", value = if (systemDark) "深色" else "浅色")
        }

        Spacer(Modifier.height(18.dp))

        // Font
        SectionLabel("字体")
        GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
            GlassLinkRow(
                label = "自定义字体",
                value = customFontName ?: "未设置",
                onClick = onPickFont,
                backdrop = backdrop,
                glyph = EglsGlyph.FOLDER,
            )
            if (customFontName != null) {
                GlassDivider()
                GlassLinkRow(
                    label = "移除自定义字体",
                    onClick = onClearFont,
                    backdrop = backdrop,
                    glyph = EglsGlyph.RESET,
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        // Storage and permissions
        SectionLabel("存储与权限")
        GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
            GlassLinkRow(
                label = "检查权限",
                onClick = onCheckPermissions,
                backdrop = backdrop,
                glyph = EglsGlyph.SHIELD,
            )
            GlassDivider()
            GlassLinkRow(
                label = "存储卷",
                value = if (volumes.size <= 1) "内置存储" else "${volumes.size} 个",
                onClick = onCheckPermissions,
                backdrop = backdrop,
                glyph = EglsGlyph.SDCARD,
            )
            GlassDivider()
            GlassLinkRow(
                label = "所有文件访问",
                value = if (allFilesAccess) "已允许" else "未允许",
                onClick = onAllFilesAccess,
                backdrop = backdrop,
                glyph = EglsGlyph.SHIELD,
            )
            GlassDivider()
            GlassLinkRow(
                label = "启动日志",
                onClick = onOpenLogs,
                backdrop = backdrop,
                glyph = EglsGlyph.TERMINAL,
            )
        }

        Spacer(Modifier.height(18.dp))

        // Codes32 registry
        SectionLabel("Codes32 注册表")
        GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
            GlassLinkRow(
                label = "手动注册表",
                onClick = onOpenRegistry,
                backdrop = backdrop,
                glyph = EglsGlyph.TERMINAL,
                enabled = controller.selected != null,
            )
            GlassDivider()
            GlassLinkRow(
                label = "重置为默认",
                onClick = { controller.resetRegistry() },
                backdrop = backdrop,
                glyph = EglsGlyph.RESET,
                enabled = controller.selected != null,
            )
        }

        Spacer(Modifier.height(18.dp))

        // Game
        SectionLabel("游戏")
        GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
            GlassLinkRow(
                label = "PSB 参数",
                onClick = onEditPsb,
                backdrop = backdrop,
                glyph = EglsGlyph.SLIDERS,
                enabled = controller.selected != null,
            )
            GlassDivider()
            GlassLinkRow(
                label = "E-mote 驱动",
                onClick = onPickDriver,
                backdrop = backdrop,
                glyph = EglsGlyph.DRIVER,
                enabled = controller.selected != null && !controller.isImporting,
            )
        }

        Spacer(Modifier.height(18.dp))

        // Save sync
        SectionLabel("存档同步")
        GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
            val webDav = SaveSync.loadConfig(context)
            GlassLinkRow(
                label = "WebDAV",
                value = if (webDav.configured) "已配置" else "未配置",
                onClick = onOpenWebDav,
                backdrop = backdrop,
                glyph = EglsGlyph.SDCARD,
            )
        }

        Spacer(Modifier.height(18.dp))

        // About
        // Check for updates, disclaimer and user group live in the About
        // screen; Settings only links there.
        SectionLabel("关于")
        GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
            GlassLinkRow(
                label = "关于 AaIi",
                value = EglsPrefs.VERSION,
                onClick = onOpenAbout,
                backdrop = backdrop,
                glyph = EglsGlyph.INFO,
            )
        }

        Spacer(Modifier.height(150.dp))
    }
}

/**
 * Engine settings of one game, opened from that game's long-press menu.
 * The switches store their values in `egls_engine_<gameId>`, so each game
 * keeps its own HUD, frame cap and log choices.
 */
@Composable
fun EngineSettingsScreen(
    game: ResourceStore.Game,
    controller: EglsController,
    backdrop: Backdrop,
    onBack: () -> Unit,
    onRuntimeChanged: () -> Unit = {},
) {
    val context = LocalContext.current
    val palette = Egls.palette
    var engine by remember(game.id) { mutableStateOf(EglsPrefs.readEngineForGame(context, game)) }
    fun update(next: EngineSettings) {
        // This screen does not edit the launch EXE, so keep the latest saved
        // choice instead of overwriting the localized EXE picked on the detail
        // screen with the stale state from when the page opened.
        val merged = next.copy(exe = EglsPrefs.manualExe(context, game))
        engine = merged
        EglsPrefs.writeEngineForGame(context, game, merged)
    }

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
                    .padding(end = 8.dp)
                    .clickable { onBack() },
                contentAlignment = Alignment.Center,
            ) {
                Glyph(EglsGlyph.BACK, palette.ink, side = 20.dp)
            }
            Txt(game.name, Modifier.weight(1f), size = 22.sp, weight = FontWeight.Black, maxLines = 2)
        }
        Spacer(Modifier.height(18.dp))

        // The runtime row never shows "automatic": an undetected AUTO runtime
        // is resolved from the game files, and the detected name is written
        // back after a run.
        val displayedRuntime = remember(engine.runtime, game.id) {
            if (engine.runtime == EglsPrefs.RUNTIME_AUTO) {
                val names = runCatching { game.directory.list()?.toList() ?: emptyList() }.getOrDefault(emptyList())
                RuntimeSupport.detectRuntime(names)
            } else engine.runtime
        }
        GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
            GlassLinkRow(
                label = "运行时",
                value = runtimeLabel(displayedRuntime),
                onClick = {
                    val next = nextIn(EglsPrefs.RUNTIME_ORDER, displayedRuntime)
                    update(engine.copy(runtime = next))
                    onRuntimeChanged()
                },
                backdrop = backdrop,
                glyph = EglsGlyph.SLIDERS,
            )
        }

        when (engine.runtime) {
            EglsPrefs.RUNTIME_YURIS -> {
                Spacer(Modifier.height(18.dp))
                SectionLabel("YU-RIS · 渲染与画面")
                GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
                    val y = engine.yuris
                    fun setY(next: YuRisSettings) = update(engine.copy(yuris = next))
                    GlassLinkRow(
                        label = "渲染后端",
                        value = when (y.backend) { "soft" -> "soft (CPU)"; else -> "wgpu (GPU)" },
                        onClick = { setY(y.copy(backend = nextIn(EglsPrefs.BACKEND_OPTIONS, y.backend))) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassLinkRow(
                        label = "GPU 接口",
                        value = y.gpuBackend,
                        onClick = { setY(y.copy(gpuBackend = nextIn(EglsPrefs.GPU_OPTIONS, y.gpuBackend))) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassLinkRow(
                        label = "帧率上限",
                        value = "${y.fps} FPS",
                        onClick = {
                            val order = EglsPrefs.YURIS_FPS_OPTIONS.toList()
                            val next = order[(order.indexOf(y.fps).coerceAtLeast(0) + 1) % order.size]
                            setY(y.copy(fps = next))
                        },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "双线性缩放",
                        checked = y.bilinearScale,
                        onCheckedChange = { setY(y.copy(bilinearScale = it)) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "状态浮层",
                        checked = y.showHud,
                        onCheckedChange = { setY(y.copy(showHud = it)) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "版本名角标",
                        checked = y.versionBadge,
                        onCheckedChange = { setY(y.copy(versionBadge = it)) },
                        backdrop = backdrop,
                    )
                }

                Spacer(Modifier.height(18.dp))
                SectionLabel("YU-RIS · 兼容与文本")
                GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
                    val y = engine.yuris
                    fun setY(next: YuRisSettings) = update(engine.copy(yuris = next))
                    GlassLinkRow(
                        label = "文本编码",
                        value = y.patch,
                        onClick = { setY(y.copy(patch = nextIn(EglsPrefs.PATCH_OPTIONS, y.patch))) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassLinkRow(
                        label = "存档压缩",
                        value = y.saveCodec.ifEmpty { "自动判定" },
                        onClick = { setY(y.copy(saveCodec = nextIn(EglsPrefs.SAVE_CODEC_OPTIONS, y.saveCodec))) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassLinkRow(
                        label = "视频解码",
                        value = when (y.movieBackend) { "builtin" -> "内置软解"; "external" -> "系统硬解"; else -> "自动" },
                        onClick = { setY(y.copy(movieBackend = nextIn(EglsPrefs.MOVIE_OPTIONS, y.movieBackend))) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassLinkRow(
                        label = "兼容模式",
                        value = y.compatMode,
                        onClick = { setY(y.copy(compatMode = nextIn(EglsPrefs.COMPAT_OPTIONS, y.compatMode))) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassLinkRow(
                        label = "3D 缩放系数",
                        value = y.math3dScale.ifBlank { "自动" },
                        onClick = { setY(y.copy(math3dScale = nextIn(EglsPrefs.MATH3D_OPTIONS, y.math3dScale))) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "字体锁定",
                        checked = y.fontLock,
                        onCheckedChange = { setY(y.copy(fontLock = it)) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "缺字回退",
                        checked = y.fontFallback,
                        onCheckedChange = { setY(y.copy(fontFallback = it)) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    // translate.json in the game directory loads automatically on start (see YuRisActivity).
                    ValueRow("翻译文件", if (java.io.File(game.directory, "translate.json").isFile) "已发现 translate.json" else "自动检测")
                }

                Spacer(Modifier.height(18.dp))
                SectionLabel("YU-RIS · 性能与调试")
                GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
                    val y = engine.yuris
                    fun setY(next: YuRisSettings) = update(engine.copy(yuris = next))
                    GlassSwitchRow(
                        label = "资产预取",
                        checked = y.prefetch,
                        onCheckedChange = { setY(y.copy(prefetch = it)) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "快照延迟",
                        checked = y.snapshotDefer,
                        onCheckedChange = { setY(y.copy(snapshotDefer = it)) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "调试日志",
                        checked = y.debugLog,
                        onCheckedChange = { setY(y.copy(debugLog = it)) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "VM 归因",
                        checked = y.vmProfile,
                        onCheckedChange = { setY(y.copy(vmProfile = it)) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "资产计时",
                        checked = y.assetTiming,
                        onCheckedChange = { setY(y.copy(assetTiming = it)) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "tick 分段",
                        checked = y.tickSplit,
                        onCheckedChange = { setY(y.copy(tickSplit = it)) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "CG 计时",
                        checked = y.cgTiming,
                        onCheckedChange = { setY(y.copy(cgTiming = it)) },
                        backdrop = backdrop,
                    )
                }
            }
            EglsPrefs.RUNTIME_SYSNNN -> {
                Spacer(Modifier.height(18.dp))
                SectionLabel("SystemNNN · 引擎设置")
                GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
                    val n = engine.systemnnn
                    fun setN(next: SystemNnnSettings) = update(engine.copy(systemnnn = next))
                    GlassSwitchRow(
                        label = "全屏显示",
                        checked = n.fullscreen,
                        onCheckedChange = { setN(n.copy(fullscreen = it)) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassLinkRow(
                        label = "帧率限制",
                        value = if (n.fpsLimit == "AUTO") "AUTO" else "${n.fpsLimit} FPS",
                        onClick = { setN(n.copy(fpsLimit = nextIn(EglsPrefs.SYSNNN_FPS_OPTIONS, n.fpsLimit))) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassLinkRow(
                        label = "阅读字号",
                        value = "${n.readingSize}%",
                        onClick = { setN(n.copy(readingSize = nextIn(EglsPrefs.SYSNNN_READING_OPTIONS, n.readingSize))) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "EXE 解析器",
                        checked = n.exeAnalysis,
                        onCheckedChange = { setN(n.copy(exeAnalysis = it)) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "调试模式",
                        checked = n.debugMode,
                        onCheckedChange = { setN(n.copy(debugMode = it)) },
                        backdrop = backdrop,
                    )
                }
            }
            EglsPrefs.RUNTIME_BGI -> {
                Spacer(Modifier.height(18.dp))
                SectionLabel("Ethornell / BGI（ethornell-rs）· 引擎设置")
                GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
                    val b = engine.bgi
                    fun setB(next: BgiSettings) = update(engine.copy(bgi = next))
                    GlassLinkRow(
                        label = "帧率上限",
                        value = if (b.fpsLimit == "auto") "自动" else "${b.fpsLimit} FPS",
                        onClick = { setB(b.copy(fpsLimit = nextIn(EglsPrefs.EXTRA_FPS_OPTIONS, b.fpsLimit))) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "双线性过滤",
                        checked = b.bilinear,
                        onCheckedChange = { setB(b.copy(bilinear = it)) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "声音输出",
                        checked = b.audioEnabled,
                        onCheckedChange = { setB(b.copy(audioEnabled = it)) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassLinkRow(
                        label = "字体语言",
                        value = when (b.language) {
                            "auto" -> "自动"
                            "zh-cn" -> "简体中文"
                            "zh-tw" -> "繁体中文"
                            "ja" -> "日本語"
                            else -> "한국어"
                        },
                        onClick = { setB(b.copy(language = nextIn(EglsPrefs.BGI_LANG_OPTIONS, b.language))) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassLinkRow(
                        label = "文本编码",
                        value = when (b.textEncoding) {
                            "sjis" -> "Shift-JIS（日文）"
                            "gbk" -> "GBK（简体中文）"
                            "utf8" -> "UTF-8"
                            else -> "自动判定"
                        },
                        onClick = { setB(b.copy(textEncoding = nextIn(EglsPrefs.BGI_TEXT_OPTIONS, b.textEncoding))) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    // Localized EXE: user picks an exe from the game directory; empty means none.
                    var exeOptions by remember(game.id) { mutableStateOf<List<String>>(emptyList()) }
                    LaunchedEffect(game.id) {
                        exeOptions = withContext(Dispatchers.IO) { controller.exeCandidates(game) }
                    }
                    GlassLinkRow(
                        label = "汉化 EXE",
                        value = b.chsExe.ifEmpty { "未选择" },
                        onClick = {
                            val next = nextIn(listOf("") + exeOptions, b.chsExe)
                            var nb = b.copy(chsExe = next)
                            // Picking a localized EXE switches the text encoding to GBK, unless the encoding was chosen manually.
                            if (next.isNotEmpty() && b.textEncoding == "auto") nb = nb.copy(textEncoding = "gbk")
                            setB(nb)
                        },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "跳过光盘/注册检测",
                        checked = b.skipDiscCheck,
                        onCheckedChange = { setB(b.copy(skipDiscCheck = it)) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    // With logging on, the game shows a log button in the top-right corner to view or copy it. The log file is deleted on exit either way.
                    GlassSwitchRow(
                        label = "日志",
                        checked = b.logEnabled,
                        onCheckedChange = { setB(b.copy(logEnabled = it)) },
                        backdrop = backdrop,
                    )
                }
            }
            EglsPrefs.RUNTIME_CMVS -> {
                Spacer(Modifier.height(18.dp))
                SectionLabel("CMVS / CVNS（cmvs-rs）· 引擎设置")
                GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
                    val c = engine.cmvs
                    fun setC(next: CmvsSettings) = update(engine.copy(cmvs = next))
                    GlassLinkRow(
                        label = "帧率上限",
                        value = if (c.fpsLimit == "auto") "自动" else "${c.fpsLimit} FPS",
                        onClick = { setC(c.copy(fpsLimit = nextIn(EglsPrefs.EXTRA_FPS_OPTIONS, c.fpsLimit))) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "双线性过滤",
                        checked = c.bilinear,
                        onCheckedChange = { setC(c.copy(bilinear = it)) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "原生音频（AAudio）",
                        checked = c.nativeAudio,
                        onCheckedChange = { setC(c.copy(nativeAudio = it)) },
                        backdrop = backdrop,
                    )
                }
            }
            else -> {
                Spacer(Modifier.height(18.dp))
                GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
                    GlassSwitchRow(
                        label = "HUD 显示",
                        checked = engine.hud,
                        onCheckedChange = { update(engine.copy(hud = it)) },
                        backdrop = backdrop,
                    )
                    GlassDivider()
                    GlassSwitchRow(
                        label = "帧数限制",
                        checked = engine.fpsEnabled,
                        onCheckedChange = { update(engine.copy(fpsEnabled = it)) },
                        backdrop = backdrop,
                    )
                    if (engine.fpsEnabled) {
                        GlassDivider()
                        GlassLinkRow(
                            label = "帧数上限",
                            value = EglsPrefs.fpsLabel(engine.fpsLimit),
                            onClick = { update(engine.copy(fpsLimit = EglsPrefs.nextFpsLimit(engine.fpsLimit))) },
                            backdrop = backdrop,
                        )
                    }
                    GlassDivider()
                    GlassSwitchRow(
                        label = "日志显示",
                        checked = engine.logOverlay,
                        onCheckedChange = { update(engine.copy(logOverlay = it)) },
                        backdrop = backdrop,
                    )
                }
            }
        }

        Spacer(Modifier.height(150.dp))
    }
}

private fun runtimeLabel(runtime: String): String = when (runtime) {
    EglsPrefs.RUNTIME_EGLS -> "EGLS"
    EglsPrefs.RUNTIME_YURIS -> "YU-RIS"
    EglsPrefs.RUNTIME_SYSNNN -> "SystemNNN"
    EglsPrefs.RUNTIME_BGI -> "Ethornell/BGI"
    EglsPrefs.RUNTIME_CMVS -> "CMVS"
    EglsPrefs.RUNTIME_XSYSTEM4 -> "xsystem4"
    else -> "EGLS"
}

/** Cycle to the next option; an unknown current value starts at the first. */
private fun <T> nextIn(order: List<T>, current: T): T =
    order[(order.indexOf(current).coerceAtLeast(0) + 1) % order.size]

/** Plain label and value row: no description, no interaction. */
@Composable
private fun ValueRow(label: String, value: String) {
    val palette = Egls.palette
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(label, size = 15.sp, weight = FontWeight.Medium)
        Txt(value, size = 14.sp, color = palette.dim)
    }
}
