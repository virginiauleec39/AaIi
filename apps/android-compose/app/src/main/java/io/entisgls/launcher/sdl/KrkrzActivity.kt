package io.entisgls.launcher.sdl

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

/**
 * 自研 Kirikiri Z（krkrz）引擎入口（第一阶段）。
 *
 * 目前完成：XP3 封包索引解析、入口脚本定位、文件清单展示。
 * TJS2 虚拟机与渲染正在内核侧自研（native/kernel/krkrz/），
 * 完成后这里会直接进入游戏画面。
 */
class KrkrzActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dir = intent?.getStringExtra("krkrz_dir")?.let { File(it) }
        val title = intent?.getStringExtra("game_title").orEmpty()
        val text = StringBuilder()
        text.appendLine("Kirikiri Z（krkrz）自研引擎 · 第一阶段")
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
            text.appendLine("XP3 解析完成。TJS2 虚拟机与渲染正在自研中，下一阶段进入游戏画面。")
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
