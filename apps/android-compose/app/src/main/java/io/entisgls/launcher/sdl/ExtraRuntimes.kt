package io.entisgls.launcher.sdl

import android.content.Context
import android.content.Intent
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID

/**
 * AaIi's third runtime: YU-RIS (yuris-kernel, libyu_host_android.so).
 * Auto-detection only uses strong markers: *.ypf in the root or under pac/, or a
 * loose-install ysbin directory.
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

    /** App cache directory, for yuris-kernel external decode temp files and the like. */
    @JvmStatic
    fun cacheDir(context: Context): File = File(context.cacheDir, "yu-runtime").apply { mkdirs() }
}

/**
 * AaIi's fourth runtime: SystemNNN (libsystemnnn.so plus the built-in player).
 * Same detection marker as Emberfall's SystemNnnHost.canOpen: spt/sys.spt in the game root.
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
     * Build the explicit Intent for the TYN v1 module protocol (same as SystemNnnHost.createLaunchIntent):
     * the player launches straight from FOLDER_PATH instead of its own folder-picker home screen.
     * This player version ignores the SETTINGS extra and reads its settings from its own
     * SharedPreferences: fullscreen lives in the per-game display settings
     * (systemnnn_display_<path UUID>), reading size (androidReadingSizePercent) in the global
     * systemnnn_player. Frame rate limit, EXE resolution and debug mode have no counterpart
     * in this version and are ignored.
     */
    @JvmStatic
    fun launchIntent(context: Context, dir: File, title: String, settings: SystemNnnSettings): Intent {
        val canonical = try {
            dir.canonicalFile
        } catch (_: IOException) {
            dir.absoluteFile
        }
        val id = UUID.nameUUIDFromBytes(canonical.path.toByteArray(Charsets.UTF_8)).toString()
        // The player reads settings from its own :systemnnn process, so commit() to disk before launching.
        context.getSharedPreferences("systemnnn_display_$id", Context.MODE_PRIVATE).edit()
            .putBoolean("fullscreen", settings.fullscreen)
            .commit()
        context.getSharedPreferences("systemnnn_player", Context.MODE_PRIVATE).edit()
            .putInt("androidReadingSizePercent", settings.readingSize.toIntOrNull() ?: 85)
            .commit()
        return Intent().setClassName(context.packageName, PLAYER_ACTIVITY)
            .setAction(ACTION_LAUNCH)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_PREFIX + "FOLDER_PATH", canonical.path)
            .putExtra(EXTRA_PREFIX + "GAME_TITLE", title)
            .putExtra(EXTRA_PREFIX + "PROTOCOL_VERSION", 1)
    }
}
/**
 * AaIi's fifth runtime: Ethornell / BGI (ethornell-rs, a Rust mobile engine with
 * libethornell_mobile and a JNI host).
 * Detection uses the same markers as the ethornell-rs launcher: system.arc / sysprg.arc in
 * the root, or a BGI-family executable. The original BGI.exe and the BGI.chs.exe /
 * BGI_chs.exe variants used by translation groups all match bgi*.exe.
 */
object BgiRuntime {
    @JvmStatic
    fun isBgiExecutable(lower: String): Boolean =
        lower.startsWith("bgi") && lower.endsWith(".exe")

    @JvmStatic
    fun markerNames(names: Collection<String>): Boolean = names.any {
        val lower = it.lowercase(Locale.ROOT)
        lower == "system.arc" || lower == "sysprg.arc" || lower == "ethornell" ||
            isBgiExecutable(lower)
    }

    @JvmStatic
    fun markerDir(dir: File): Boolean =
        dir.isDirectory && markerNames(dir.list()?.toList() ?: emptyList())

    @JvmStatic
    fun isRuntimeAvailable(context: Context): Boolean =
        File(context.applicationInfo.nativeLibraryDir, "libethornell_mobile.so").isFile
}

/**
 * AaIi's seventh runtime: CMVS / CVNS (cmvs-rs, NativeActivity host with libcmvs_android.so).
 * Detection matches cmvs-rs GameFiles::discover: data/pack/start.ps3 (or ps2/pss) plus
 * data/pack/script.cpz, or cmvs.exe / cmvs32.exe / cmvs64.exe / cvns.exe in the root.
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
        File(context.applicationInfo.nativeLibraryDir, "libcmvs_android.so").isFile

    /** Whether the game has the minimum launch files (a start script plus script.cpz, or a known executable). */
    @JvmStatic
    fun hasStartData(dir: File): Boolean {
        val pack = File(dir, "data/pack")
        val start = File(pack, "start.ps3").isFile || File(pack, "start.ps2").isFile || File(pack, "start.pss").isFile
        val archive = File(pack, "script.cpz").isFile
        return (start && archive) || listOf("cmvs.exe", "cmvs32.exe", "cmvs64.exe", "cvns.exe").any { File(dir, it).isFile }
    }
}
