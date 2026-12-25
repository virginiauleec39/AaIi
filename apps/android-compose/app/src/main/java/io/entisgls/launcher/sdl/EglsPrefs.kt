package io.entisgls.launcher.sdl

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Engine behaviour of ONE game (引擎设置 is per game, opened from the
 * long-press menu of a library entry).
 *
 * Values are mirrored into the native runtime as command-line flags by
 * [GameActivity]: --hud, --fps-limit, --log-overlay, --log-file.
 *
 * 每个游戏一份独立的 SharedPreferences（`egls_engine_<gameId>`），给某款游戏打开
 * HUD 或关掉帧数限制不会影响其他游戏。
 */
data class EngineSettings(
    /** Draws the frame-rate / frame-time HUD over the game picture. */
    val hud: Boolean = false,
    /** Whether the frame limiter is on. Off = render as fast as possible. */
    val fpsEnabled: Boolean = true,
    /** Frame cap in frames per second used while [fpsEnabled] is on. */
    val fpsLimit: Int = 60,
    /** Draws the live engine log panel over the game picture. */
    val logOverlay: Boolean = false,
    /** 启动 EXE（游戏目录顶层某个 .exe 的文件名）；空串 = 自动（各运行时自己选）。 */
    val exe: String = "",
    /** 运行时：auto 按游戏文件自动识别；egls = EGLS（EntisGLS 引擎）运行时；alice = AliceSoft 运行环境（AliceHub）；yuris = YU-RIS（yuris-kernel）；systemnnn = SystemNNN（Emberfall）。 */
    val runtime: String = EglsPrefs.RUNTIME_AUTO,
    /** AliceSoft 运行时使用哪个引擎：auto / xsystem4 / xsystem35 / system3。 */
    val aliceEngine: String = "auto",
    /** YU-RIS 运行时（yuris-kernel）的引擎设置。 */
    val yuris: YuRisSettings = YuRisSettings(),
    /** SystemNNN 运行时（SystemNNN-Emberfall）的引擎设置。 */
    val systemnnn: SystemNnnSettings = SystemNnnSettings(),
    /** Ethornell / BGI（openbgi）的引擎设置。 */
    val bgi: BgiSettings = BgiSettings(),
    /** CMVS / CVNS（cmvs-rs）的引擎设置。 */
    val cmvs: CmvsSettings = CmvsSettings(),
) {
    /** Actual cap handed to the native pacer; 0 means "no limit". */
    val effectiveFpsLimit: Int get() = if (fpsEnabled) fpsLimit else 0
}

/**
 * YU-RIS 运行时设置（来自 yuris-kernel 的全局设置 + 单游戏覆盖）。
 * 默认值与该仓库 SettingsState / SettingsPrefs 保持一致。
 */
data class YuRisSettings(
    /** 渲染后端：wgpu（GPU）| soft（CPU 软渲染）。GPU 失败时会自动回退 soft 重试一次。 */
    val backend: String = "wgpu",
    /** GPU 接口：auto | gles | vulkan。 */
    val gpuBackend: String = "auto",
    /** 帧率上限。 */
    val fps: Int = 60,
    /** 文本编码（patch 键）：auto | original | gbk | big5 | cp949 | cp1252 | tunnel | utf8。 */
    val patch: String = "auto",
    /** 存档压缩：""（自动判定）| zlib | snappy。 */
    val saveCodec: String = "",
    /** 视频解码：auto | builtin | external。 */
    val movieBackend: String = "auto",
    /** 兼容模式：auto | strict | loose。 */
    val compatMode: String = "auto",
    /** 3D 缩放系数：""（自动）| 1.28 等。 */
    val math3dScale: String = "",
    /** 字体锁定（font_lock）：强制用指定/导入字体覆盖游戏存档里的字体选择。 */
    val fontLock: Boolean = true,
    /** 缺字回退（逐字形）。 */
    val fontFallback: Boolean = false,
    /** 状态浮层（HUD）。 */
    val showHud: Boolean = false,
    /** 版本名角标。 */
    val versionBadge: Boolean = true,
    /** 调试日志（写 logs/yuris-kernel.jsonl，verbose）。 */
    val debugLog: Boolean = false,
    /** 资产异步预取。 */
    val prefetch: Boolean = false,
    /** COPY2 快照延迟物化。 */
    val snapshotDefer: Boolean = false,
    /** 双线性缩放（手机画质）。 */
    val bilinearScale: Boolean = true,
    /** VM opcode 逐条耗时归因。 */
    val vmProfile: Boolean = false,
    /** 资产装载/预取计时。 */
    val assetTiming: Boolean = false,
    /** tick 内部分段计时。 */
    val tickSplit: Boolean = false,
    /** CG 差分计时。 */
    val cgTiming: Boolean = false,
)

/** SystemNNN 运行时设置（来自 SystemNNN-Emberfall 的 tyranor_runtime 设置表）。 */
data class SystemNnnSettings(
    /** 全屏显示。 */
    val fullscreen: Boolean = true,
    /** 帧率限制：AUTO | 30 | 60 | 90 | 120。 */
    val fpsLimit: String = "AUTO",
    /** 阅读字号：60 | 85 | 100 | 115。 */
    val readingSize: String = "85",
    /** EXE 解析器（缺少配置时解析 EXE 补齐存档布局）。 */
    val exeAnalysis: Boolean = true,
    /** 调试模式（左上角显示 FPS / 渲染 / 脚本 / 音频状态）。 */
    val debugMode: Boolean = false,
)

/** Ethornell / BGI（openbgi）引擎设置。 */
data class BgiSettings(
    /** 帧率上限：auto | 30 | 60 | 90 | 120。 */
    val fpsLimit: String = "60",
    /** 双线性缩放（关闭为最近邻）。 */
    val bilinear: Boolean = true,
    /** 启用声音输出。 */
    val audioEnabled: Boolean = true,
    /** 字体语言回退：auto | zh-cn | zh-tw | ja | ko。 */
    val language: String = "auto",
    /** 跳过光盘检测（兼容旧字段名，未使用）。 */
    val noDiscCheck: Boolean = true,
    /**
     * 跳过光盘/注册检测（--no-disc-check）：手机上不可能有 Windows 的 comap.dat，
     * 不跳过的话引导脚本会一直要求放光盘然后退出，所以默认开启。
     */
    val skipDiscCheck: Boolean = true,
    /**
     * 脚本文本编码（--text=）：auto 按文本内容自动判定，其余强制。
     * 汉化版多为 GBK，日文原版为 Shift-JIS；个别游戏两种混用（没翻译的句子仍是 Shift-JIS），
     * 自动模式下按每条字符串分别判定。
     */
    val textEncoding: String = "auto",
    /**
     * 引擎/宿主诊断日志：开启时游戏过程中一直写到应用私有目录的 bgi-log/<游戏>.txt，
     * 游戏里右上角「日志」可随时查看、复制；退出游戏时日志自动删除。
     */
    val logEnabled: Boolean = true,
)

/** CMVS / CVNS（cmvs-rs）引擎设置。 */
data class CmvsSettings(
    /** 帧率上限：auto | 30 | 60 | 90 | 120。 */
    val fpsLimit: String = "60",
    /** 双线性缩放（关闭为最近邻）。 */
    val bilinear: Boolean = true,
    /** 启用原生音频（cmvs-host 内置 AAudio）。 */
    val nativeAudio: Boolean = true,
    /** 自定义字体路径（留空使用系统 CJK 字体）。 */
    val fontPath: String = "",
)

/** Preferences owned by EGLS itself (not by any individual game). */
object EglsPrefs {
    /** Selectable frame caps shown when the limiter switch is on. */
    val FPS_OPTIONS = intArrayOf(30, 45, 60, 90, 120)

    /** Version string shared by the launcher UI. Mirrors `versionName`. */
    const val VERSION = "1.0.6"

    /** 用户群组（Telegram）。 */
    const val GROUP_URL = "https://t.me/aaiigame"
    const val GROUP_LABEL = "t.me/aaiigame"

    /** 开源运行时对应的 GitHub 仓库（免责声明里点击直接跳转）。 */
    data class RuntimeRepo(val label: String, val license: String, val url: String)
    val RUNTIME_REPOS = listOf(
        RuntimeRepo("AliceSoft（AliceHub）", "GPL-2.0", "https://github.com/virginiauleec39/AliceHub"),
        RuntimeRepo("YU-RIS（yuris-kernel）", "GPL-3.0-or-later", "https://github.com/virginiauleec39/yuris-kernel"),
        RuntimeRepo("SystemNNN（SystemNNN-Emberfall）", "GPL-2.0-only", "https://github.com/virginiauleec39/SystemNNN-Emberfall"),
        RuntimeRepo("Ethornell / BGI（openbgi）", "GPL-2.0", "https://github.com/virginiauleec39/openbgi"),
        RuntimeRepo("CMVS / CVNS（cmvs-rs）", "MIT OR Apache-2.0", "https://github.com/virginiauleec39/cmvs-rs"),
    )

    const val RUNTIME_AUTO = "auto"
    const val RUNTIME_EGLS = "egls"
    const val RUNTIME_ALICE = "alice"
    const val RUNTIME_YURIS = "yuris"
    const val RUNTIME_SYSNNN = "systemnnn"
    const val RUNTIME_BGI = "bgi"
    const val RUNTIME_CMVS = "cmvs"
    const val RUNTIME_KRKZ = "krkrz"

    val RUNTIME_ORDER = listOf(
        RUNTIME_AUTO, RUNTIME_EGLS, RUNTIME_ALICE, RUNTIME_YURIS, RUNTIME_SYSNNN,
        RUNTIME_BGI, RUNTIME_CMVS, RUNTIME_KRKZ,
    )

    val BACKEND_OPTIONS = listOf("wgpu", "soft")
    val GPU_OPTIONS = listOf("auto", "gles", "vulkan")
    val PATCH_OPTIONS = listOf("auto", "original", "gbk", "big5", "cp949", "cp1252", "tunnel", "utf8")
    val SAVE_CODEC_OPTIONS = listOf("", "zlib", "snappy")
    val MOVIE_OPTIONS = listOf("auto", "builtin", "external")
    val COMPAT_OPTIONS = listOf("auto", "strict", "loose")
    val MATH3D_OPTIONS = listOf("", "1.28")
    val YURIS_FPS_OPTIONS = intArrayOf(30, 60, 90, 120)
    val SYSNNN_FPS_OPTIONS = listOf("AUTO", "30", "60", "90", "120")
    val SYSNNN_READING_OPTIONS = listOf("60", "85", "100", "115")
    val EXTRA_FPS_OPTIONS = listOf("auto", "30", "60", "90", "120")
    val BGI_LANG_OPTIONS = listOf("auto", "zh-cn", "zh-tw", "ja", "ko")
    /** BGI 脚本文本编码。 */
    val BGI_TEXT_OPTIONS = listOf("auto", "sjis", "gbk", "utf8")

    /** 更新系统读取的 update.json 地址（与仓库根目录的 update.json 同步）。 */
    const val UPDATE_MANIFEST_URL =
        "https://raw.githubusercontent.com/virginiauleec39/AaIi/main/update.json"


    /** Prefix of the per-game SharedPreferences file. */
    private const val ENGINE_PREFS_PREFIX = "egls_engine_"

    fun readRuntime(context: Context, gameId: String): String =
        readEngine(context, gameId).runtime

    fun readAliceEngine(context: Context, gameId: String): String =
        readEngine(context, gameId).aliceEngine

    /** 真正用来启动的运行时：设置里的选择，auto 时按游戏文件识别。 */
    fun resolveRuntime(names: Collection<String>, game: ResourceStore.Game, context: Context): String {
        val chosen = readEngineForGame(context, game).runtime
        return if (chosen == RUNTIME_AUTO) AliceSoftRuntime.detectRuntime(names) else chosen
    }

    fun readEngine(context: Context, gameId: String): EngineSettings =
        readEnginePrefs(context, ENGINE_PREFS_PREFIX + gameId)

    private fun readEnginePrefs(context: Context, prefsName: String): EngineSettings {
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        return EngineSettings(
            hud = prefs.getBoolean("hud", false),
            // 默认开启 60 FPS（与原版运行节奏一致），用户可以自己关掉。
            fpsEnabled = prefs.getBoolean("fps_enabled", true),
            fpsLimit = prefs.getInt("fps_limit", 60).coerceIn(1, 240),
            logOverlay = prefs.getBoolean("log_overlay", false),
            exe = prefs.getString("exe", "") ?: "",
            runtime = prefs.getString("runtime", RUNTIME_AUTO)
                ?.takeIf { it in RUNTIME_ORDER } ?: RUNTIME_AUTO,
            aliceEngine = prefs.getString("alice_engine", "auto") ?: "auto",
            yuris = parseYuRis(prefs.getString("yuris_json", null)),
            systemnnn = parseSystemNnn(prefs.getString("systemnnn_json", null)),
            bgi = parseBgi(prefs.getString("bgi_json", null)),
            cmvs = parseCmvs(prefs.getString("cmvs_json", null)),
        )
    }

    fun writeEngine(context: Context, gameId: String, settings: EngineSettings) =
        writeEnginePrefs(context, ENGINE_PREFS_PREFIX + gameId, settings)

    private fun writeEnginePrefs(context: Context, prefsName: String, settings: EngineSettings) {
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit()
            .putBoolean("hud", settings.hud)
            .putBoolean("fps_enabled", settings.fpsEnabled)
            .putInt("fps_limit", settings.fpsLimit.coerceIn(1, 240))
            .putBoolean("log_overlay", settings.logOverlay)
            .putString("exe", settings.exe)
            .putString("runtime", settings.runtime)
            .putString("alice_engine", settings.aliceEngine)
            .putString("yuris_json", yurisToJson(settings.yuris))
            .putString("systemnnn_json", systemNnnToJson(settings.systemnnn))
            .putString("bgi_json", bgiToJson(settings.bgi))
            .putString("cmvs_json", cmvsToJson(settings.cmvs))
            // 同步落盘：apply() 是异步的，选完启动 EXE 立刻杀掉 App 会丢选择。
            .commit()
    }

    /**
     * 启动 EXE 选择的第二份存档：按游戏目录（SAF 树 URI / 本地路径）存，
     * 不按游戏条目 id。条目 id 是导入时随机生成的，卸载重装、移出再重新
     * 导入都会换 id，只按 id 存的选择就会「消失」，变回自动/原版 EXE。
     */
    private const val EXE_CHOICE_PREFS = "egls_exe_choices"

    /** 游戏目录的稳定键：SAF 用树 URI，本地目录用绝对路径。 */
    fun exeChoiceKey(game: ResourceStore.Game): String =
        game.tree?.toString() ?: game.directory.absolutePath

    fun readExeChoice(context: Context, game: ResourceStore.Game): String =
        context.getSharedPreferences(EXE_CHOICE_PREFS, Context.MODE_PRIVATE)
            .getString(exeChoiceKey(game), "") ?: ""

    fun writeExeChoice(context: Context, game: ResourceStore.Game, exe: String) {
        context.getSharedPreferences(EXE_CHOICE_PREFS, Context.MODE_PRIVATE).edit()
            .putString(exeChoiceKey(game), exe)
            .commit()
    }

    /**
     * 该游戏手动选的启动 EXE：先看按条目 id 存的引擎设置，没有再看按目录
     * 存的第二份；都没有返回空串（自动，启动时识别汉化 EXE）。
     */
    fun manualExe(context: Context, game: ResourceStore.Game): String =
        readEngineForGame(context, game).exe.ifBlank { readExeChoice(context, game) }

    /**
     * 引擎设置的稳定存档：和启动 EXE 一样按游戏目录存一份，不只按条目 id。
     * 条目 id 导入时随机生成，重新导入/换条目后 id 变了，只按 id 存的
     * 文本编码等设置就会「自动变回 auto」。读写都走这里：优先稳定存档，
     * 没有再回退旧的按 id 存档；写时两份都写。
     */
    private fun stablePrefsName(key: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
        return ENGINE_PREFS_PREFIX + "dir_" +
            digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    fun readEngineForGame(context: Context, game: ResourceStore.Game): EngineSettings {
        val stableName = stablePrefsName(exeChoiceKey(game))
        val stable = context.getSharedPreferences(stableName, Context.MODE_PRIVATE)
        return if (stable.contains("yuris_json") || stable.contains("runtime")) {
            readEnginePrefs(context, stableName)
        } else {
            readEngine(context, game.id)
        }
    }

    fun writeEngineForGame(context: Context, game: ResourceStore.Game, settings: EngineSettings) {
        writeEngine(context, game.id, settings)
        writeEnginePrefs(context, stablePrefsName(exeChoiceKey(game)), settings)
        // 运行时 Activity 只拿到游戏目录路径，再按路径存一份供它读取。
        val dirPath = SaveSync.gameDir(context, game)?.absolutePath
        if (dirPath != null) {
            writeEnginePrefs(context, stablePrefsName(dirPath), settings)
        }
    }

    /** 运行时按游戏目录路径读引擎设置（没有稳定存档时回退按 id）。 */
    fun readEngineForDir(context: Context, gameId: String, dirPath: String?): EngineSettings {
        if (dirPath != null) {
            val stableName = stablePrefsName(dirPath)
            val stable = context.getSharedPreferences(stableName, Context.MODE_PRIVATE)
            if (stable.contains("yuris_json") || stable.contains("runtime")) {
                return readEnginePrefs(context, stableName)
            }
        }
        return readEngine(context, gameId)
    }

    /** YU-RIS 设置 → JSON（同时用作 per-game 引擎设置里的 YU-RIS 段）。 */
    fun yurisToJson(y: YuRisSettings): String = JSONObject().apply {
        put("backend", y.backend)
        put("gpuBackend", y.gpuBackend)
        put("fps", y.fps)
        put("patch", y.patch)
        put("saveCodec", y.saveCodec)
        put("movieBackend", y.movieBackend)
        put("compatMode", y.compatMode)
        put("math3dScale", y.math3dScale)
        put("fontLock", y.fontLock)
        put("fontFallback", y.fontFallback)
        put("showHud", y.showHud)
        put("versionBadge", y.versionBadge)
        put("debugLog", y.debugLog)
        put("prefetch", y.prefetch)
        put("snapshotDefer", y.snapshotDefer)
        put("bilinearScale", y.bilinearScale)
        put("vmProfile", y.vmProfile)
        put("assetTiming", y.assetTiming)
        put("tickSplit", y.tickSplit)
        put("cgTiming", y.cgTiming)
    }.toString()

    private fun parseYuRis(raw: String?): YuRisSettings {
        if (raw.isNullOrBlank()) return YuRisSettings()
        return try {
            val o = JSONObject(raw)
            val d = YuRisSettings()
            YuRisSettings(
                backend = o.optString("backend", d.backend).takeIf { it in BACKEND_OPTIONS } ?: d.backend,
                gpuBackend = o.optString("gpuBackend", d.gpuBackend).takeIf { it in GPU_OPTIONS } ?: d.gpuBackend,
                fps = o.optInt("fps", d.fps).coerceIn(15, 240),
                patch = o.optString("patch", d.patch).takeIf { it in PATCH_OPTIONS } ?: d.patch,
                saveCodec = o.optString("saveCodec", d.saveCodec).takeIf { it in SAVE_CODEC_OPTIONS } ?: d.saveCodec,
                movieBackend = o.optString("movieBackend", d.movieBackend).takeIf { it in MOVIE_OPTIONS } ?: d.movieBackend,
                compatMode = o.optString("compatMode", d.compatMode).takeIf { it in COMPAT_OPTIONS } ?: d.compatMode,
                math3dScale = o.optString("math3dScale", d.math3dScale),
                fontLock = o.optBoolean("fontLock", d.fontLock),
                fontFallback = o.optBoolean("fontFallback", d.fontFallback),
                showHud = o.optBoolean("showHud", d.showHud),
                versionBadge = o.optBoolean("versionBadge", d.versionBadge),
                debugLog = o.optBoolean("debugLog", d.debugLog),
                prefetch = o.optBoolean("prefetch", d.prefetch),
                snapshotDefer = o.optBoolean("snapshotDefer", d.snapshotDefer),
                bilinearScale = o.optBoolean("bilinearScale", d.bilinearScale),
                vmProfile = o.optBoolean("vmProfile", d.vmProfile),
                assetTiming = o.optBoolean("assetTiming", d.assetTiming),
                tickSplit = o.optBoolean("tickSplit", d.tickSplit),
                cgTiming = o.optBoolean("cgTiming", d.cgTiming),
            )
        } catch (_: Exception) {
            YuRisSettings()
        }
    }

    fun systemNnnToJson(s: SystemNnnSettings): String = JSONObject().apply {
        put("fullscreen", s.fullscreen)
        put("fpsLimit", s.fpsLimit)
        put("readingSize", s.readingSize)
        put("exeAnalysis", s.exeAnalysis)
        put("debugMode", s.debugMode)
    }.toString()

    /** 给 SystemNNN 播放器（TYN v1 模块协议）的 SETTINGS 负载。 */
    fun systemNnnPayload(s: SystemNnnSettings): String = JSONObject().apply {
        put("version", 1)
        put("values", JSONObject(systemNnnToJson(s)))
    }.toString()

    private fun parseSystemNnn(raw: String?): SystemNnnSettings {
        if (raw.isNullOrBlank()) return SystemNnnSettings()
        return try {
            val o = JSONObject(raw)
            val d = SystemNnnSettings()
            SystemNnnSettings(
                fullscreen = o.optBoolean("fullscreen", d.fullscreen),
                fpsLimit = o.optString("fpsLimit", d.fpsLimit).takeIf { it in SYSNNN_FPS_OPTIONS } ?: d.fpsLimit,
                readingSize = o.optString("readingSize", d.readingSize).takeIf { it in SYSNNN_READING_OPTIONS } ?: d.readingSize,
                exeAnalysis = o.optBoolean("exeAnalysis", d.exeAnalysis),
                debugMode = o.optBoolean("debugMode", d.debugMode),
            )
        } catch (_: Exception) {
            SystemNnnSettings()
        }
    }

    fun bgiToJson(b: BgiSettings): String = JSONObject().apply {
        put("fpsLimit", b.fpsLimit)
        put("bilinear", b.bilinear)
        put("audioEnabled", b.audioEnabled)
        put("language", b.language)
        put("skipDiscCheck", b.skipDiscCheck)
        put("textEncoding", b.textEncoding)
        put("logEnabled", b.logEnabled)
    }.toString()

    private fun parseBgi(raw: String?): BgiSettings {
        if (raw.isNullOrBlank()) return BgiSettings()
        return try {
            val o = JSONObject(raw)
            val d = BgiSettings()
            BgiSettings(
                fpsLimit = o.optString("fpsLimit", d.fpsLimit).takeIf { it in EXTRA_FPS_OPTIONS } ?: d.fpsLimit,
                bilinear = o.optBoolean("bilinear", d.bilinear),
                audioEnabled = o.optBoolean("audioEnabled", d.audioEnabled),
                language = o.optString("language", d.language).takeIf { it in BGI_LANG_OPTIONS } ?: d.language,
                noDiscCheck = o.optBoolean("noDiscCheck", d.noDiscCheck),
                skipDiscCheck = o.optBoolean("skipDiscCheck", d.skipDiscCheck),
                textEncoding = o.optString("textEncoding", d.textEncoding)
                    .takeIf { it in BGI_TEXT_OPTIONS } ?: d.textEncoding,
                logEnabled = o.optBoolean("logEnabled", d.logEnabled),
            )
        } catch (_: Exception) { BgiSettings() }
    }

    fun cmvsToJson(c: CmvsSettings): String = JSONObject().apply {
        put("fpsLimit", c.fpsLimit)
        put("bilinear", c.bilinear)
        put("nativeAudio", c.nativeAudio)
        put("fontPath", c.fontPath)
    }.toString()

    private fun parseCmvs(raw: String?): CmvsSettings {
        if (raw.isNullOrBlank()) return CmvsSettings()
        return try {
            val o = JSONObject(raw)
            val d = CmvsSettings()
            CmvsSettings(
                fpsLimit = o.optString("fpsLimit", d.fpsLimit).takeIf { it in EXTRA_FPS_OPTIONS } ?: d.fpsLimit,
                bilinear = o.optBoolean("bilinear", d.bilinear),
                nativeAudio = o.optBoolean("nativeAudio", d.nativeAudio),
                fontPath = o.optString("fontPath", d.fontPath),
            )
        } catch (_: Exception) { CmvsSettings() }
    }

    /** Human readable frame cap ("关闭" when the limiter is off). */
    fun fpsLabel(limit: Int): String = if (limit <= 0) "关闭" else "$limit FPS"

    /** Next value in the FPS_OPTIONS ring, used by the "帧数上限" row. */
    fun nextFpsLimit(current: Int): Int {
        val index = FPS_OPTIONS.indexOf(current)
        return FPS_OPTIONS[if (index < 0) 2 else (index + 1) % FPS_OPTIONS.size]
    }

    /**
     * Text store of the self-developed Windows registry for one game. The
     * native runtime loads it through --registry-file and seeds the default
     * Windows key tree when the file does not exist yet.
     */
    fun registryFile(context: Context, gameId: String): File =
        File(File(context.filesDir, "registry"), "$gameId.reg")

    /**
     * Where the native runtime mirrors its log lines (`--log-file`). The
     * settings page opens this file so a failed start can be inspected.
     */
    fun logFile(context: Context): File = File(File(context.filesDir, "logs"), "last-run.log")
}
