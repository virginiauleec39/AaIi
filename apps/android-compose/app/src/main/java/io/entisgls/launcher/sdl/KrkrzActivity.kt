package io.entisgls.launcher.sdl

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

/**
 * Kirikiri Z（krkrz）入口：用现成开源运行时 Kirikiroid2 启动游戏。
 * 包名 org.tvp.kirikiri2（原版/Yuri 版），兼容 free 版包名。
 * 未安装时展示封包信息与下载指引（推荐去广告的 debloated 版）。
 */
class KrkrzActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dir = intent?.getStringExtra("krkrz_dir")?.let { File(it) }
        val title = intent?.getStringExtra("game_title").orEmpty()
        val xp3 = dir?.let { pickXp3(it) }

        if (launchExistingRuntime(dir, xp3)) {
            finish()
            return
        }

        val text = StringBuilder()
        text.appendLine("Kirikiri Z（krkrz）")
        if (title.isNotEmpty()) text.appendLine(title)
        text.appendLine()
        text.appendLine("自带 Kirikiroid2 运行时启动失败，以下是封包信息。")
        text.appendLine("推荐去广告版（支持新版 Android）：")
        text.appendLine("https://github.com/enaix/Kirikiroid2-debloated/releases")
        text.appendLine("或 Yuri 维护版：")
        text.appendLine("https://github.com/YuriSizuku/Kirikiroid2Yuri/releases")
        text.appendLine()
        if (dir == null || !dir.isDirectory) {
            text.appendLine("游戏目录不存在。")
        } else {
            val archives = KrkrzRuntime.archivesIn(dir)
            if (archives.isEmpty() && !File(dir, "startup.tjs").isFile) {
                text.appendLine("未找到 XP3 封包或 startup.tjs，这可能不是 Kirikiri 游戏。")
            }
            for (archive in archives) {
                text.appendLine(
                    "${archive.file.name}：${archive.entries.size} 个文件" +
                        if (archive.hasStartup) "，含 startup.tjs 入口" else ""
                )
            }
        }
        val view = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(48, 48, 48, 48)
            this.text = text.toString()
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(view)
        })
    }

    /**
     * 选主封包：顶层和一层子目录都找；优先含 startup.tjs 入口的封包，
     * 其次 data.xp3，再其次任意 .xp3。散文件游戏（只有 startup.tjs）
     * 返回 null，靠 game_dir 让引擎按文件夹启动。
     */
    private fun pickXp3(dir: File): File? {
        val top = dir.listFiles()?.filter { it.isFile }.orEmpty()
        val nested = dir.listFiles()?.filter { it.isDirectory }
            ?.flatMap { it.listFiles()?.filter { f -> f.isFile }.orEmpty() }.orEmpty()
        val xp3s = (top + nested).filter { it.name.endsWith(".xp3", true) }
        if (xp3s.isEmpty()) return null
        // 汉化补丁封包优先：patch_chs.xp3 / *_chs.xp3 带 startup 时先启动它，
        // 它会叠加原版封包；否则选带 startup 的原版封包。
        val patchXp3 = xp3s.firstOrNull {
            ChinesePatchExe.textEncoding(it.name.substringBeforeLast('.') + ".exe") != null &&
                KrkrzRuntime.parseXp3(it)?.hasStartup == true
        }
        if (patchXp3 != null) return patchXp3
        // 确定性选主封包，不按文件系统顺序碰运气：顶层 data.xp3（含入口）
        // 优先，其次顶层含入口的按名排序，再其次子目录含入口的。
        val withStartup = xp3s.filter { KrkrzRuntime.parseXp3(it)?.hasStartup == true }
        val topStartup = withStartup.filter { it.parentFile == dir }
        return topStartup.firstOrNull { it.name.equals("data.xp3", true) }
            ?: topStartup.sortedBy { it.name.lowercase() }.firstOrNull()
            ?: withStartup.sortedBy { it.absolutePath.lowercase() }.firstOrNull()
            ?: xp3s.firstOrNull { it.name.equals("data.xp3", true) }
            ?: xp3s.sortedBy { it.name.lowercase() }.first()
    }

    private fun launchExistingRuntime(dir: File?, xp3: File?): Boolean {
        // AaIi 自带 Kirikiroid2 运行时（vendor/kirikiroid2），进程内直接启动。
        val intent = Intent(Intent.ACTION_VIEW).apply {
            component = ComponentName(packageName, "org.tvp.kirikiri2_yuri_10309.Kirikiroid2")
            if (dir != null) putExtra("game_dir", dir.absolutePath)
            if (xp3 != null) {
                setDataAndType(Uri.fromFile(xp3), "application/octet-stream")
                putExtra("xp3_path", xp3.absolutePath)
            }
        }
        return try {
            startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
