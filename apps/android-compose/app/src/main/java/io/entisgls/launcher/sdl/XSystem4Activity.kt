package io.entisgls.launcher.sdl

import android.media.AudioManager
import android.os.Bundle
import android.system.Os
import io.entisgls.sdl2.SDLActivity
import java.io.File

/**
 * AliceSoft / System4 host, running the xsystem4 engine on SDL2.
 *
 * SDL2 is linked statically into libxsystem4.so, and the SDLActivity JNI entry
 * point (nativeRunMain -> SDL_main) lives in the same library, so getLibraries
 * ends with xsystem4: nativeRunMain looks up the entry point in the last
 * library. libcglm.so is a dynamic dependency of xsystem4 and is loaded too.
 */
class XSystem4Activity : SDLActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        // xsystem4 resolves its shaders and default fonts from XSYSTEM4_DATA_DIR.
        // The compiled-in default is /usr/local/share/xsystem4, which does not
        // exist on Android, so unpack shaders/ and fonts/ from the APK assets
        // into filesDir on first launch and point the variable there.
        val dataDir = ensureDataDir()
        Os.setenv("XSYSTEM4_DATA_DIR", dataDir.absolutePath, true)
        super.onCreate(savedInstanceState)
        setVolumeControlStream(AudioManager.STREAM_MUSIC)
    }

    override fun getLibraries(): Array<String> = arrayOf("c++_shared", "cglm", "xsystem4")

    override fun getArguments(): Array<String> {
        val dir = intent.getStringExtra("xsys4_dir")
            ?: throw IllegalStateException("缺少游戏目录：xsystem4 需要游戏根目录")
        val arguments = mutableListOf(dir)
        // xsystem4 reads scripts as GBK/Big5 only when --encoding is passed.
        val encoding = intent.getStringExtra("game_patch_encoding")
        if (!encoding.isNullOrEmpty()) {
            arguments.add("--encoding")
            arguments.add(encoding)
        }
        return arguments.toTypedArray()
    }

    /** Unpacks assets/shaders and assets/fonts into filesDir/xsystem4 on first run. */
    private fun ensureDataDir(): File {
        val target = File(filesDir, "xsystem4")
        val marker = File(target, ".unpacked")
        if (!marker.isFile) {
            for (name in arrayOf("shaders", "fonts")) {
                copyAssetTree(name, File(target, name))
            }
            marker.writeText("ok")
        }
        return target
    }

    private fun copyAssetTree(assetDir: String, dest: File) {
        val children = assets.list(assetDir) ?: return
        dest.mkdirs()
        for (name in children) {
            val rel = "$assetDir/$name"
            val sub = assets.list(rel)
            if (sub != null && sub.isNotEmpty()) {
                copyAssetTree(rel, File(dest, name))
            } else {
                assets.open(rel).use { input ->
                    File(dest, name).outputStream().use { out -> input.copyTo(out) }
                }
            }
        }
    }
}
