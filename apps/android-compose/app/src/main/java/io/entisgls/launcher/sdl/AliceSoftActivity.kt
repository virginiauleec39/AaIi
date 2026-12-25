package io.entisgls.launcher.sdl

import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.util.Log
import android.widget.Toast
import org.libsdl.app.SDLActivity
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * AaIi 的第二套运行时：AliceSoft 运行环境（来自 AliceHub，GPL v2）。
 *
 * 一个 Activity 同时承载三个原生引擎，具体由 [getLibraries] 选择：
 *  * system3   — System 1–3
 *  * xsystem35 — System 3.5–3.9
 *  * xsystem4  — System 4.x
 * 三者都以 SDL2 为窗口/输入/音频层，命令行参数与 AliceHub 的
 * XSystem4Activity 保持一致。
 *
 * 启动器在 Intent 里给出 `alice_dir`：直接导入的本地目录，或 SAF 目录映射出的
 * 原路径（需要「所有文件访问」）；游戏始终在原目录运行，不复制（见 [AliceSoftRuntime]）。
 */
class AliceSoftActivity : SDLActivity() {

    private val gameId: String get() = intent?.getStringExtra("game_id").orEmpty()

    private val gameDir: File? by lazy {
        intent?.getStringExtra("alice_dir")?.takeIf { it.isNotBlank() }?.let { File(it) }
            ?: try {
                val game = ResourceStore.game(this, gameId)
                if (game.tree == null) game.directory
                else AliceSoftRuntime.directPath(this, game.tree)
            } catch (error: Exception) {
                Log.w(TAG, "Cannot resolve game $gameId", error)
                null
            }
    }

    /** 运行时选择的引擎；设置里可强制指定，默认按游戏文件自动识别。 */
    private val engine: String by lazy {
        val forced = EglsPrefs.readAliceEngine(this, gameId)
        if (forced != AliceSoftRuntime.ENGINE_AUTO) forced
        else gameDir?.let { AliceSoftRuntime.detectEngine(it) } ?: AliceSoftRuntime.ENGINE_SYSTEM4
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setVolumeControlStream(AudioManager.STREAM_MUSIC)
        applyImmersiveFullscreen()
        val dir = gameDir
        if (dir == null || !dir.isDirectory) {
            Toast.makeText(applicationContext, "游戏目录不可用，请从 AaIi 重新启动。", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersiveFullscreen()
    }

    private fun applyImmersiveFullscreen() {
        // 先取 decorView 触发 DecorView 安装；Android 16 上在 setContentView 之前直接调用
        // window.insetsController 会因 mDecor 为空而抛 NullPointerException。
        val decor = window.decorView
        if (Build.VERSION.SDK_INT >= 30) {
            @Suppress("DEPRECATION")
            window.setDecorFitsSystemWindows(false)
            (decor.windowInsetsController ?: window.insetsController)?.apply {
                hide(android.view.WindowInsets.Type.systemBars())
                systemBarsBehavior =
                    android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
            return
        }
        @Suppress("DEPRECATION")
        decor.systemUiVisibility =
            android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
                android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    override fun getLibraries(): Array<String> = arrayOf("SDL2", engine)

    override fun getArguments(): Array<String> {
        try {
            val root = gameDir ?: run {
                runOnUiThread { finish() }
                return emptyArray()
            }
            val save = File(ResourceStore.storageRoot(this), "alicehub/saves/$gameId")
            if (!save.isDirectory && !save.mkdirs()) {
                Log.w(TAG, "Cannot create save directory $save")
            }
            // 自定义字体（若用户在设置里导入）同时喂给两个字体槽。
            val font = getSharedPreferences("egls_font", MODE_PRIVATE).getString("path", null)
                ?.takeIf { File(it).isFile }
            // 启动日志沿用设置 →「启动日志」读取的同一个文件。
            val log = EglsPrefs.logFile(this)
            log.parentFile?.let { if (!it.isDirectory) it.mkdirs() }
            SDLActivity.nativeSetenv("ALICEHUB_FULL_LOG_PATH", log.absolutePath)
            SDLActivity.nativeSetenv("XSYSTEM4_CRASH_LOG_PATH",
                File(getExternalFilesDir(null) ?: filesDir, "crash.log").absolutePath)
            // 启动页选的 EXE（同名 .ain 优先）
            val exe = intent?.getStringExtra("game_exe").orEmpty()
            val patch = intent?.getStringExtra("game_patch").orEmpty()
            return AliceSoftRuntime.arguments(engine, root, save, font, exe, patch)
        } catch (error: Exception) {
            Log.e(TAG, "Cannot build AliceSoft arguments", error)
            runOnUiThread { finish() }
            return emptyArray()
        }
    }

    override fun setOrientationBis(width: Int, height: Int, resizable: Boolean, hint: String?) {
        // 大多数 AliceSoft 游戏是横屏。
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
    }

    companion object {
        private const val TAG = "AaIi-AliceSoft"
    }
}

/**
 * AliceSoft 引擎识别、命令行构造与 SAF 目录落地（与 AliceHub 的
 * GameCatalog / XSystem4Activity 规则对齐）。
 */
object AliceSoftRuntime {
    const val ENGINE_AUTO = "auto"
    const val ENGINE_SYSTEM4 = "xsystem4"
    const val ENGINE_SYSTEM35 = "xsystem35"
    const val ENGINE_SYSTEM3 = "system3"

    private val STANDARD_BOOT_INI = setOf(
        "alicestart.chs", "alicestart.ini", "alicestart2.ini", "system40.ini",
    )

    /** EGLS（EntisGLS 引擎）的启动配置文件：有这些就走 EGLS。 */
    @JvmStatic
    fun isEglsConfig(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return lower == "cotopha.xml" || lower == "entis-launcher.xml" ||
            lower.endsWith(".noa") || lower.endsWith(".csx")
    }

    /** AliceHub 支持的全部引擎的标记文件；导入游戏目录时放行这些名字。 */
    @JvmStatic
    fun isAliceSoftCandidate(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return lower.endsWith(".ain") || lower.endsWith(".ald") ||
            lower in STANDARD_BOOT_INI || lower == "system39.ini" ||
            lower == "adisk.dat" || lower == "gdisk.dat" || lower == "agame.dat" ||
            lower == "acg.dat" || lower == "acg0.dat" || lower == "acg3.dat"
    }

    /**
     * 按目录里的文件名识别 AliceSoft 引擎（规则来自 AliceHub 的 GameCatalog）；
     * 不是 AliceSoft 游戏返回 null。
     */
    @JvmStatic
    fun detectEngineNames(names: Collection<String>): String? {
        val lower = names.map { it.lowercase(Locale.ROOT) }.toSet()
        val hasLegacy3 = lower.any { it in setOf("adisk.dat", "gdisk.dat", "agame.dat") } &&
            lower.any { it in setOf("acg.dat", "acg0.dat", "acg3.dat") }
        val has4 = lower.any { it.endsWith(".ain") && it != "system39.ain" } ||
            lower.any { it in STANDARD_BOOT_INI }
        val has35 = lower.any {
            it == "system39.ini" || it == "system39.ain" ||
                it.endsWith("sa.ald") || it.endsWith("sa_chs.ald") || it == "adisk.ald"
        }
        return when {
            hasLegacy3 && !has4 && !has35 -> ENGINE_SYSTEM3
            has35 && !has4 -> ENGINE_SYSTEM35
            hasLegacy3 || has35 || has4 -> ENGINE_SYSTEM4
            else -> null
        }
    }

    @JvmStatic
    fun detectEngine(dir: File): String =
        detectEngineNames(dir.listFiles()?.filter { it.isFile }?.map { it.name }.orEmpty())
            ?: ENGINE_SYSTEM4

    /**
     * 运行时自动识别：优先看 EGLS 的配置文件，其次 AliceSoft 的标记文件，
     * 都没有（例如只有 EXE）时交给 EGLS 原生侧提取 IDR_COTOMI。
     */
    @JvmStatic
    fun detectRuntime(names: Collection<String>): String {
        val lower = names.map { it.lowercase(Locale.ROOT) }
        if (lower.any { isEglsConfig(it) }) return EglsPrefs.RUNTIME_EGLS
        if (detectEngineNames(lower) != null) return EglsPrefs.RUNTIME_ALICE
        // SystemNNN：根目录 spt/sys.spt（与 Emberfall 的 SystemNnnHost.canOpen 同一标记）
        if (SystemNnnRuntime.markerNames(lower)) return EglsPrefs.RUNTIME_SYSNNN
        // YU-RIS：*.ypf / pac/*.ypf / 散盘 ysbin
        if (YuRisRuntime.markerNames(lower)) return EglsPrefs.RUNTIME_YURIS
        // CMVS / CVNS：data/pack（start.ps* + script.cpz）或 cmvs*.exe / cvns.exe
        if (CmvsRuntime.markerNames(lower)) return EglsPrefs.RUNTIME_CMVS
        // Ethornell / BGI：system.arc / sysprg.arc / BGI.exe
        if (BgiRuntime.markerNames(lower)) return EglsPrefs.RUNTIME_BGI
        // Kirikiri Z（krkrz，自研）：根目录 *.xp3 封包 / startup.tjs
        if (KrkrzRuntime.markerNames(lower)) return EglsPrefs.RUNTIME_KRKZ
        return EglsPrefs.RUNTIME_EGLS
    }

    @JvmStatic
    @JvmOverloads
    fun arguments(engine: String, root: File, save: File, font: String?, exe: String = "", patch: String = ""): Array<String> {
        val args = ArrayList<String>()
        when (engine) {
            ENGINE_SYSTEM3 -> {
                args += listOf("-gamedir", root.absolutePath, "-savedir", save.absolutePath)
            }
            ENGINE_SYSTEM35 -> {
                val files = root.listFiles()?.map { it.name.lowercase(Locale.ROOT) }.orEmpty()
                args += listOf("-gamedir", root.absolutePath, "-savedir", save.absolutePath)
                if ("system39.ini" in files || "system39.ain" in files) {
                    args += listOf("-saveformat", "system39")
                }
                if (font != null) {
                    args += listOf("-ttfont_gothic", font, "-ttfont_mincho", font)
                }
            }
            else -> {
                args += listOf("--save-folder", save.absolutePath, "--save-format=rsm")
                if (font != null) {
                    args += listOf("--font-gothic", font, "--font-mincho", font)
                }
                args += (patchAin(root, patch) ?: matchingAin(root, exe) ?: launchTarget(root)).absolutePath
            }
        }
        return args.toTypedArray()
    }

    /**
     * 启动页选的 EXE 对应的 System 4 入口：b.exe 优先用同名的 b.ain（忽略大小写）。
     * 汉化 EXE（game_chs.exe / game_sc.exe）没有同名 .ain 时，再找汉化 .ain
     * （game_chs.ain / game_sc.ain / alicestart.chs 对应的入口由目录模式处理），
     * 避免自动选择按字母序挑到原版 .ain。都没有时返回 null，走原来的自动选择。
     */
    /** PatchLoader 识别出的汉化 .ain（game_chs.ain 等）直接作为入口。 */
    private fun patchAin(root: File, patch: String): File? =
        patch.split(',').map { it.trim() }
            .firstOrNull { it.lowercase(Locale.ROOT).endsWith(".ain") && !it.contains('/') }
            ?.let { name -> File(root, name).takeIf { it.isFile } }

    private fun matchingAin(root: File, exe: String): File? {
        if (exe.isBlank()) return null
        val stem = exe.substringBeforeLast('.').lowercase(Locale.ROOT)
        if (stem.isEmpty()) return null
        val files = root.listFiles()?.filter { it.isFile }.orEmpty()
        files.firstOrNull { it.name.equals("$stem.ain", ignoreCase = true) }?.let { return it }
        if (!ChinesePatchExe.isChinesePatchExe(exe)) return null
        // 汉化 .ain 常见命名：<原名>_chs.ain / <原名>_sc.ain / <原名>.chs.ain，
        // 以及与汉化 EXE 只差标记的其它组合；按文件名排序保证结果确定。
        return files
            .filter {
                it.name.lowercase(Locale.ROOT).endsWith(".ain") &&
                    ChinesePatchExe.isChinesePatchExe(
                        it.name.lowercase(Locale.ROOT).removeSuffix(".ain") + ".exe"
                    )
            }
            .sortedBy { it.name.lowercase(Locale.ROOT) }
            .firstOrNull()
    }

    /** System 4 启动目标：有标准启动 ini 时传目录，否则第一个 .ain，再否则目录。 */
    private fun launchTarget(root: File): File {
        val files = root.listFiles()?.filter { it.isFile && !it.name.startsWith(".") }
            ?.sortedBy { it.name.lowercase(Locale.ROOT) }.orEmpty()
        if (files.any { it.name.lowercase(Locale.ROOT) in STANDARD_BOOT_INI }) return root
        files.firstOrNull { it.name.endsWith(".ain", ignoreCase = true) }?.let { return it }
        return root
    }

    /** 给设置页显示的名字。 */
    @JvmStatic
    fun engineLabel(engine: String): String = when (engine) {
        ENGINE_SYSTEM4 -> "System 4.x"
        ENGINE_SYSTEM35 -> "System 3.5–3.9"
        ENGINE_SYSTEM3 -> "System 1–3"
        else -> "自动"
    }

    // --- SAF 目录 -----------------------------------------------------------------

    /**
     * 用户通过系统文件夹选择器加入的目录都是 SAF 树（即使它在机身存储上）。
     * AliceHub 的引擎只认 POSIX 路径：授予「所有文件访问」后，把
     * `primary:Games/Foo` / `XXXX-XXXX:Games/Foo` 这样的树映射成
     * `/storage/emulated/0/Games/Foo` / `/storage/XXXX-XXXX/Games/Foo`，直接在
     * 原目录运行，不复制游戏。未授权时返回 null，由启动器引导授权。
     */
    @JvmStatic
    fun directPath(context: Context, tree: Uri): File? {
        if (Build.VERSION.SDK_INT < 30 || !Environment.isExternalStorageManager()) return null
        val id = try { DocumentsContract.getTreeDocumentId(tree) } catch (_: Exception) { return null }
        val volume = id.substringBefore(':', "")
        val relative = id.substringAfter(':', "")
        val base = if (volume == "primary") Environment.getExternalStorageDirectory() else File("/storage/$volume")
        val dir = if (relative.isEmpty()) base else File(base, relative)
        return dir.takeIf { it.isDirectory && it.canRead() }
    }

    @JvmStatic
    fun hasAllFilesAccess(): Boolean =
        Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()

    private const val TAG = "AaIi-AliceSoft"
}
