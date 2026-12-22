package io.entisgls.launcher.sdl

import android.content.Context
import android.content.Intent
import java.io.File
import java.util.Locale

/**
 * AaIi 的第三套运行时：YU-RIS（yuris-kernel，libyu_host_android.so）。
 * 自动识别只看强标记：根目录 / pac 下的 *.ypf，或散盘目录 ysbin。
 */
object YuRisRuntime {
    @JvmStatic
    fun markerNames(names: Collection<String>): Boolean = names.any {
        val lower = it.lowercase(Locale.ROOT)
        lower.endsWith(".ypf") || lower == "ysbin" || lower == "ysbin/"
    }

    @JvmStatic
    fun markerDir(dir: File): Boolean =
        dir.isDirectory && (File(dir, "ysbin").isDirectory ||
            (dir.listFiles()?.any { it.isFile && it.name.endsWith(".ypf", ignoreCase = true) } == true) ||
            (File(dir, "pac").listFiles()?.any { it.isFile && it.name.endsWith(".ypf", ignoreCase = true) } == true))

    /** 应用缓存目录：yuris-kernel 的外部解码临时文件等。 */
    @JvmStatic
    fun cacheDir(context: Context): File = File(context.cacheDir, "yu-runtime").apply { mkdirs() }
}

/**
 * AaIi 的第四套运行时：SystemNNN（SystemNNN-Emberfall，libsystemnnn.so + 内置播放器）。
 * 识别标记与 Emberfall 的 SystemNnnHost.canOpen 相同：游戏根目录存在 spt/sys.spt。
 */
object SystemNnnRuntime {
    const val ACTION_LAUNCH = "com.tyranor.runtime.action.LAUNCH"
    const val EXTRA_PREFIX = "com.tyranor.runtime.extra."
    const val PLAYER_ACTIVITY = "com.tyranor.runtime.systemnnn.PlayerActivity"

    @JvmStatic
    fun hasMarker(dir: File): Boolean = File(dir, "spt/sys.spt").isFile

    @JvmStatic
    fun markerNames(names: Collection<String>): Boolean = names.any {
        val lower = it.lowercase(Locale.ROOT)
        lower == "spt" || lower == "spt/sys.spt" || lower == "sys.spt"
    }

    /**
     * 构造 TYN v1 模块协议的显式 Intent（与 SystemNnnHost.createLaunchIntent 一致）：
     * 播放器直接从 FOLDER_PATH 启动，不再走它自己的选目录首页；SETTINGS 传单游戏引擎设置。
     */
    @JvmStatic
    fun launchIntent(context: Context, dir: File, title: String, settings: SystemNnnSettings): Intent =
        Intent().setClassName(context.packageName, PLAYER_ACTIVITY)
            .setAction(ACTION_LAUNCH)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_PREFIX + "FOLDER_PATH", dir.absolutePath)
            .putExtra(EXTRA_PREFIX + "GAME_TITLE", title)
            .putExtra(EXTRA_PREFIX + "PROTOCOL_VERSION", 1)
            .putExtra(EXTRA_PREFIX + "SETTINGS", EglsPrefs.systemNnnPayload(settings))
}
/**
 * AaIi 的第五套运行时：Ethornell / BGI（openbgi，C99 重实现，libopenbgi + JNI 宿主）。
 * 识别标记与 openbgi 的启动文件一致：根目录 system.arc / sysprg.arc，或 BGI.exe。
 */
object BgiRuntime {
    @JvmStatic
    fun markerNames(names: Collection<String>): Boolean = names.any {
        val lower = it.lowercase(Locale.ROOT)
        lower == "system.arc" || lower == "sysprg.arc" || lower == "bgi.exe" || lower == "ethornell"
    }

    @JvmStatic
    fun markerDir(dir: File): Boolean = dir.isDirectory && (
        File(dir, "system.arc").isFile || File(dir, "sysprg.arc").isFile ||
            File(dir, "BGI.exe").isFile || File(dir, "bgi.exe").isFile)

    @JvmStatic
    fun isRuntimeAvailable(context: Context): Boolean =
        File(context.applicationInfo.nativeLibraryDir, "libopenbgi_host.so").isFile
}

/**
 * AaIi 的第七套运行时：CMVS / CVNS（Shizuku-in/cmvs-rs，libcmvs_host.so）。
 * 识别标记与 cmvs-rs 的 GameFiles::discover 一致：data/pack/start.ps3（或 ps2/pss）
 * + data/pack/script.cpz，或根目录的 cmvs.exe / cmvs32.exe / cmvs64.exe / cvns.exe。
 */
object CmvsRuntime {
    @JvmStatic
    fun markerNames(names: Collection<String>): Boolean = names.any {
        val lower = it.lowercase(Locale.ROOT)
        lower == "data/pack/script.cpz" || lower == "data/pack/start.ps3" ||
            lower == "data/pack/start.ps2" || lower == "data/pack/start.pss" ||
            lower == "cmvs.exe" || lower == "cmvs32.exe" || lower == "cmvs64.exe" || lower == "cvns.exe" ||
            lower == "script.cpz" || lower == "start.ps3"
    }

    @JvmStatic
    fun markerDir(dir: File): Boolean = dir.isDirectory && (
        File(dir, "data/pack/script.cpz").isFile ||
            (File(dir, "data/pack/start.ps3").isFile || File(dir, "data/pack/start.ps2").isFile ||
                File(dir, "data/pack/start.pss").isFile) ||
            listOf("cmvs.exe", "cmvs32.exe", "cmvs64.exe", "cvns.exe").any { File(dir, it).isFile })

    @JvmStatic
    fun isRuntimeAvailable(context: Context): Boolean =
        File(context.applicationInfo.nativeLibraryDir, "libcmvs_host.so").isFile

    /** 游戏是否具备最低启动文件（start 脚本 + script.cpz 或已知可执行文件）。 */
    @JvmStatic
    fun hasStartData(dir: File): Boolean {
        val pack = File(dir, "data/pack")
        val start = File(pack, "start.ps3").isFile || File(pack, "start.ps2").isFile || File(pack, "start.pss").isFile
        val archive = File(pack, "script.cpz").isFile
        return (start && archive) || listOf("cmvs.exe", "cmvs32.exe", "cmvs64.exe", "cvns.exe").any { File(dir, it).isFile }
    }
}
