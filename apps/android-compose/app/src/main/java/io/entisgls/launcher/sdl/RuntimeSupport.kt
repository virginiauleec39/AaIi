package io.entisgls.launcher.sdl

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import java.io.File
import java.util.Locale

/**
 * Shared support logic across runtimes, independent of any one engine:
 *  - SAF directory to local POSIX path (native runtimes such as YU-RIS, SystemNNN and
 *    CMVS only accept POSIX paths)
 *  - runtime auto-detection (EGLS config plus each runtime's marker files)
 */
object RuntimeSupport {

    /** EGLS (EntisGLS engine) launch config files; any of these selects EGLS. */
    @JvmStatic
    fun isEglsConfig(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return lower == "cotopha.xml" || lower == "entis-launcher.xml" ||
            lower.endsWith(".noa") || lower.endsWith(".csx")
    }

    /**
     * Runtime auto-detection: check EGLS config files first, then the SystemNNN, YU-RIS,
     * CMVS and BGI marker files. When none match (an EXE-only folder, for example), fall
     * back to EGLS and let the native side extract IDR_COTOMI.
     */
    @JvmStatic
    fun detectRuntime(names: Collection<String>): String {
        val lower = names.map { it.lowercase(Locale.ROOT) }
        if (lower.any { isEglsConfig(it) }) return EglsPrefs.RUNTIME_EGLS
        // SystemNNN: spt/sys.spt in the root (the same marker as Emberfall's SystemNnnHost.canOpen)
        if (SystemNnnRuntime.markerNames(lower)) return EglsPrefs.RUNTIME_SYSNNN
        // YU-RIS: *.ypf, pac/*.ypf, or a loose-install ysbin
        if (YuRisRuntime.markerNames(lower)) return EglsPrefs.RUNTIME_YURIS
        // CMVS / CVNS: data/pack (start.ps* plus script.cpz) or cmvs*.exe / cvns.exe
        if (CmvsRuntime.markerNames(lower)) return EglsPrefs.RUNTIME_CMVS
        // Ethornell / BGI: system.arc / sysprg.arc / BGI.exe
        if (BgiRuntime.markerNames(lower)) return EglsPrefs.RUNTIME_BGI
        // AliceSoft / System4: xsystem4 locates the game through System40.ini or AliceStart.ini.
        if (lower.any { it == "system40.ini" || it == "alicestart.ini" }) return EglsPrefs.RUNTIME_XSYSTEM4
        return EglsPrefs.RUNTIME_EGLS
    }

    // SAF directories.

    /**
     * Directories added through the system folder picker are always SAF trees, even on
     * internal storage. Native engines only accept POSIX paths, so once "all files access"
     * is granted a tree like `primary:Games/Foo` or `XXXX-XXXX:Games/Foo` maps to
     * `/storage/emulated/0/Games/Foo` or `/storage/XXXX-XXXX/Games/Foo` and the game runs
     * in place without copying. Returns null when access has not been granted, and the
     * launcher then guides the user to grant it.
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
}
