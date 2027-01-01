package io.entisgls.launcher.sdl

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Engine settings for one game. The engine settings page is opened from the
 * long-press menu of a library entry, so every entry has its own.
 *
 * The launch EXE and the PSB parameters reach the native runtime as --config
 * and --psb-key from [EglsController] / [GameActivity].
 *
 * Each game has its own SharedPreferences file (`egls_engine_<gameId>`), so
 * turning on the HUD or lifting the frame cap for one game leaves the others
 * alone.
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
    /** Launch EXE: file name of a top-level .exe in the game directory. Empty = auto, each runtime picks its own. */
    val exe: String = "",
    /** Runtime: auto detects from the game files; egls = EGLS (EntisGLS engine); yuris = YU-RIS (yuris-kernel); systemnnn = SystemNNN (Emberfall). */
    val runtime: String = EglsPrefs.RUNTIME_AUTO,
    /** Engine settings for the YU-RIS runtime (yuris-kernel). */
    val yuris: YuRisSettings = YuRisSettings(),
    /** Engine settings for the SystemNNN runtime (SystemNNN-Emberfall). */
    val systemnnn: SystemNnnSettings = SystemNnnSettings(),
    /** Engine settings for Ethornell / BGI (ethornell-rs). */
    val bgi: BgiSettings = BgiSettings(),
    /** Engine settings for CMVS / CVNS (cmvs-rs). */
    val cmvs: CmvsSettings = CmvsSettings(),
) {
    /** Actual cap handed to the native pacer; 0 means "no limit". */
    val effectiveFpsLimit: Int get() = if (fpsEnabled) fpsLimit else 0
}

/**
 * YU-RIS runtime settings: yuris-kernel's global settings plus per-game
 * overrides. The defaults match SettingsState / SettingsPrefs in that repo.
 */
data class YuRisSettings(
    /** Render backend: wgpu (GPU) or soft (CPU). A failed GPU start falls back to soft and retries once. */
    val backend: String = "wgpu",
    /** GPU API: auto, gles or vulkan. */
    val gpuBackend: String = "auto",
    val fps: Int = 60,
    /** Text encoding (the patch key): auto, original, gbk, big5, cp949, cp1252, tunnel or utf8. */
    val patch: String = "auto",
    /** Save compression: empty (auto), zlib or snappy. */
    val saveCodec: String = "",
    /** Video decoding: auto, builtin or external. */
    val movieBackend: String = "auto",
    /** Compatibility mode: auto, strict or loose. */
    val compatMode: String = "auto",
    /** 3D scale factor: empty (auto) or a value such as 1.28. */
    val math3dScale: String = "",
    /** Font lock (font_lock): force the chosen or imported font over the game's saved font choice. */
    val fontLock: Boolean = true,
    /** Per-glyph fallback for missing glyphs. */
    val fontFallback: Boolean = false,
    /** Status overlay (HUD). */
    val showHud: Boolean = false,
    /** Version name badge. */
    val versionBadge: Boolean = true,
    /** Debug log: verbose output written to logs/yuris-kernel.jsonl. */
    val debugLog: Boolean = false,
    /** Async asset prefetch. */
    val prefetch: Boolean = false,
    /** Delayed materialization of COPY2 snapshots. */
    val snapshotDefer: Boolean = false,
    /** Bilinear scaling, the cheaper look on a phone screen. */
    val bilinearScale: Boolean = true,
    /** Per-opcode VM timing breakdown. */
    val vmProfile: Boolean = false,
    /** Timing for asset loading and prefetch. */
    val assetTiming: Boolean = false,
    /** Per-phase timing inside the tick. */
    val tickSplit: Boolean = false,
    /** Timing for CG diff updates. */
    val cgTiming: Boolean = false,
)

/** SystemNNN runtime settings, from the tyranor_runtime settings table in SystemNNN-Emberfall. */
data class SystemNnnSettings(
    /** Fullscreen display. */
    val fullscreen: Boolean = true,
    /** Frame limit: AUTO, 30, 60, 90 or 120. */
    val fpsLimit: String = "AUTO",
    /** Reading font size: 60, 85, 100 or 115. */
    val readingSize: String = "85",
    /** EXE analysis: parses the EXE to fill in the save layout when config is missing. */
    val exeAnalysis: Boolean = true,
    /** Debug mode: FPS, render, script and audio status in the top-left corner. */
    val debugMode: Boolean = false,
)

/** Ethornell / BGI (ethornell-rs) engine settings. */
data class BgiSettings(
    /** Frame limit: auto, 30, 60, 90 or 120. */
    val fpsLimit: String = "60",
    /** Bilinear scaling; off is nearest neighbour. */
    val bilinear: Boolean = true,
    /** Enable audio output. */
    val audioEnabled: Boolean = true,
    /** Font language fallback: auto, zh-cn, zh-tw, ja or ko. */
    val language: String = "auto",
    /** Skip disc check. Kept for the old field name; unused. */
    val noDiscCheck: Boolean = true,
    /**
     * Skip disc/registry checks (--no-disc-check). A phone can never have the
     * Windows comap.dat, and without this the boot script keeps asking for the
     * disc and then exits, so it defaults to on.
     */
    val skipDiscCheck: Boolean = true,
    /**
     * Script text encoding (--text=): auto detects from the text, anything
     * else forces it. Chinese translations are usually GBK, the Japanese
     * originals Shift-JIS, and some games mix both (untranslated lines stay
     * Shift-JIS), so auto decides per string.
     */
    val textEncoding: String = "auto",
    /** Translated EXE (file name): the entry point the user picked, empty = none. */
    val chsExe: String = "",
    /**
     * Engine and host diagnostic log. While on, the game writes to
     * bgi-log/<game>.txt in the app's private directory for the whole session.
     * The "log" button in the top-right corner can show and copy it at any
     * time; the file is deleted when the game exits.
     */
    val logEnabled: Boolean = true,
)

/** CMVS / CVNS (cmvs-rs) engine settings. */
data class CmvsSettings(
    /** Frame limit: auto, 30, 60, 90 or 120. */
    val fpsLimit: String = "60",
    /** Bilinear scaling; off is nearest neighbour. */
    val bilinear: Boolean = true,
    /** Native audio. The cmvs-rs host always plays audio, so this has no effect; kept for the UI. */
    val nativeAudio: Boolean = true,
    /** Custom font path; empty uses the system CJK font. */
    val fontPath: String = "",
)

/** Preferences owned by EGLS itself (not by any individual game). */
object EglsPrefs {
    /** Selectable frame caps shown when the limiter switch is on. */
    val FPS_OPTIONS = intArrayOf(30, 45, 60, 90, 120)

    /** Version string shared by the launcher UI. Mirrors `versionName`. */
    const val VERSION = "1.0.6"

    /** Telegram group. */
    const val GROUP_URL = "https://t.me/aaiigame"
    const val GROUP_LABEL = "t.me/aaiigame"

    /** GitHub repo for each open-source runtime; the disclaimer links straight to them. */
    data class RuntimeRepo(val label: String, val license: String, val url: String)
    val RUNTIME_REPOS = listOf(
        RuntimeRepo("YU-RIS（yuris-kernel）", "GPL-3.0-or-later", "https://github.com/virginiauleec39/yuris-kernel"),
        RuntimeRepo("SystemNNN（SystemNNN-Emberfall）", "GPL-2.0-only", "https://github.com/virginiauleec39/SystemNNN-Emberfall"),
        RuntimeRepo("Ethornell / BGI（ethornell-rs）", "MPL-2.0", "https://github.com/xmoezzz/ethornell-rs"),
        RuntimeRepo("CMVS / CVNS（cmvs-rs）", "MIT OR Apache-2.0", "https://github.com/virginiauleec39/cmvs-rs"),
        RuntimeRepo("xsystem4（System4 / AliceSoft）", "GPL-2.0-only", "https://github.com/xsystem4/xsystem4"),
    )

    const val RUNTIME_AUTO = "auto"
    const val RUNTIME_EGLS = "egls"
    const val RUNTIME_YURIS = "yuris"
    const val RUNTIME_SYSNNN = "systemnnn"
    const val RUNTIME_BGI = "bgi"
    const val RUNTIME_CMVS = "cmvs"
    const val RUNTIME_XSYSTEM4 = "xsystem4"

    val RUNTIME_ORDER = listOf(
        RUNTIME_EGLS, RUNTIME_YURIS, RUNTIME_SYSNNN,
        RUNTIME_BGI, RUNTIME_CMVS, RUNTIME_XSYSTEM4,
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
    /** BGI script text encoding. */
    val BGI_TEXT_OPTIONS = listOf("auto", "sjis", "gbk", "utf8")

    /** update.json the update system reads, kept in sync with the one at the repo root. */
    const val UPDATE_MANIFEST_URL =
        "https://raw.githubusercontent.com/virginiauleec39/AaIi/main/update.json"


    /** Prefix of the per-game SharedPreferences file. */
    private const val ENGINE_PREFS_PREFIX = "egls_engine_"

    fun readRuntime(context: Context, gameId: String): String =
        readEngine(context, gameId).runtime

    /** Whether BGI text should be read as GBK: gbk when picked explicitly, and auto only when the user picked a translated EXE. */
    fun bgiWantsGbk(b: BgiSettings): Boolean {
        if (b.textEncoding == "gbk") return true
        if (b.textEncoding != "auto") return false
        return b.chsExe.isNotEmpty()
    }

    /** The runtime actually used to launch: the stored choice, or detection from the game files when it is auto. */
    fun resolveRuntime(names: Collection<String>, game: ResourceStore.Game, context: Context): String {
        val chosen = readEngineForGame(context, game).runtime
        return if (chosen == RUNTIME_AUTO) RuntimeSupport.detectRuntime(names) else chosen
    }

    fun readEngine(context: Context, gameId: String): EngineSettings =
        readEnginePrefs(context, ENGINE_PREFS_PREFIX + gameId)

    private fun readEnginePrefs(context: Context, prefsName: String): EngineSettings {
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        return EngineSettings(
            hud = prefs.getBoolean("hud", false),
            // On by default at 60 FPS, the original pace; the user can turn it off.
            fpsEnabled = prefs.getBoolean("fps_enabled", true),
            fpsLimit = prefs.getInt("fps_limit", 60).coerceIn(1, 240),
            logOverlay = prefs.getBoolean("log_overlay", false),
            exe = prefs.getString("exe", "") ?: "",
            runtime = prefs.getString("runtime", RUNTIME_AUTO)
                ?.takeIf { it in RUNTIME_ORDER } ?: RUNTIME_AUTO,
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
            .putString("yuris_json", yurisToJson(settings.yuris))
            .putString("systemnnn_json", systemNnnToJson(settings.systemnnn))
            .putString("bgi_json", bgiToJson(settings.bgi))
            .putString("cmvs_json", cmvsToJson(settings.cmvs))
            // commit(), not apply(): apply() is async, and killing the app right after picking a launch EXE loses the choice.
            .commit()
    }

    /**
     * Second copy of the launch EXE choice, keyed by the game directory (SAF
     * tree URI or local path) rather than by the library entry id. The id is
     * random per import: uninstalling and reinstalling, or removing and
     * re-importing a game, gives it a new id, and a choice stored only under
     * the id would look lost and fall back to auto or the original EXE.
     */
    private const val EXE_CHOICE_PREFS = "egls_exe_choices"

    /** Stable key for a game directory: the tree URI for SAF, the absolute path for a local folder. */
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
     * Launch EXE picked by hand for this game: the engine settings keyed by
     * entry id first, then the second copy keyed by directory. Empty when
     * neither has one, which means auto and the translated EXE is detected at
     * launch.
     */
    fun manualExe(context: Context, game: ResourceStore.Game): String =
        readEngineForGame(context, game).exe.ifBlank { readExeChoice(context, game) }

    /**
     * Stable store for engine settings: like the launch EXE, a copy keyed by
     * the game directory instead of only by entry id. The id is generated on
     * import, so re-importing or replacing the entry changes it and settings
     * stored only under the id (text encoding and so on) would silently go
     * back to auto. Both reads and writes go through here: the stable copy
     * first, then the old per-id store as a fallback; writes update both.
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
        // The runtime Activity only gets the game directory path, so store a copy under that path for it to read.
        val dirPath = SaveSync.gameDir(context, game)?.absolutePath
        if (dirPath != null) {
            writeEnginePrefs(context, stablePrefsName(dirPath), settings)
        }
    }

    /** Runtime reads engine settings by game directory path, falling back to the id when there is no stable copy. */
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

    /** YU-RIS settings to JSON, also used as the YU-RIS section of the per-game engine settings. */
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
        put("chsExe", b.chsExe)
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
                chsExe = o.optString("chsExe", d.chsExe).takeIf { it != "auto" } ?: d.chsExe,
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

    /** Human readable frame cap, "关闭" when the limiter is off. */
    fun fpsLabel(limit: Int): String = if (limit <= 0) "关闭" else "$limit FPS"

    /** Next value in the FPS_OPTIONS ring, used by the frame cap row. */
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
