package io.entisgls.launcher.sdl

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

/**
 * Kirikiri Z（krkrz）入口：引擎用现成开源运行时（Kirikiroid2），
 * AaIi 负责识别、XP3 解析与汉化功能。装了 Kirikiroid2 时直接拉起，
 * 没装时展示封包信息并给出下载入口。
 */
class KrkrzActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 现成开源运行时：优先拉起已安装的 Kirikiroid2。
        for (pkg in listOf("org.tvp.kirikiri2", "org.yuri.kirikiroid2")) {
            val launch = packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                startActivity(launch)
                finish()
                return
            }
        }
        val dir = intent?.getStringExtra("krkrz_dir")?.let { File(it) }
        val title = intent?.getStringExtra("game_title").orEmpty()
        val text = StringBuilder()
        text.appendLine("Kirikiri Z（krkrz）· 开源运行时")
        if (title.isNotEmpty()) text.appendLine(title)
        text.appendLine()
        if (dir == null || !dir.isDirectory) {
            text.appendLine("游戏目录不存在。")
        } else {
            val archives = KrkrzRuntime.archivesIn(dir)
            val looseStartup = File(dir, "startup.tjs").isFile
            if (archives.isEmpty() && !looseStartup) {
                text.appendLine("未找到 XP3 封包或 startup.tjs，这可能不是 Kirikiri 游戏。")
            }
            for (archive in archives) {
                text.appendLine(
                    "${archive.file.name}：${archive.entries.size} 个文件" +
                        if (archive.hasStartup) "，含 startup.tjs 入口" else ""
                )
                archive.entries.take(40).forEach { entry ->
                    text.appendLine("  ${entry.name}  (${entry.originalSize} B)")
                }
                if (archive.entries.size > 40) {
                    text.appendLine("  … 其余 ${archive.entries.size - 40} 个文件")
                }
                text.appendLine()
            }
            if (looseStartup) text.appendLine("散盘入口：startup.tjs")
            text.appendLine()
            text.appendLine("XP3 解析完成。安装 Kirikiroid2 后可直接启动；AaIi 的 AI 汉化在设置里配置。")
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
}
