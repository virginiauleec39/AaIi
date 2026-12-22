package io.entisgls.launcher.sdl

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException

/**
 * 自定义字体（EGLS 1.3）：用户从系统文件选择器导入一个 TTF / OTF / TTC / OTC
 * 字体，复制到应用私有目录 `files/fonts/` 并记住原文件名。GameActivity 启动
 * 游戏时通过 `--user-font <绝对路径>` 把它交给原生运行时，由 Win64x 应用为
 * 字体回退链：优先使用该字体的字形，它没有的字符回落到原来的 CJK 字体。
 */
object CustomFont {
    private const val PREFS = "egls_font"
    private const val KEY_PATH = "path"
    private const val KEY_NAME = "name"
    private const val MAX_BYTES = 64L * 1024L * 1024L
    private val EXTENSIONS = setOf("ttf", "otf", "ttc", "otc")

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun dir(context: Context): File = File(context.filesDir, "fonts")

    /** 当前生效的字体文件；用户没有导入或文件丢失时返回 null。 */
    fun file(context: Context): File? {
        val path = prefs(context).getString(KEY_PATH, null) ?: return null
        return File(path).takeIf { it.isFile }
    }

    /** 设置页显示的名字（原始文件名）；未设置时为 null。 */
    fun displayName(context: Context): String? =
        if (file(context) != null) prefs(context).getString(KEY_NAME, null) ?: "自定义字体" else null

    /**
     * 复制并校验用户选中的字体文件，成功返回文件名。失败抛异常，消息可直接显示。
     * 校验只看字体文件头（sfnt 的 0x00010000 / 'true' / 'OTTO' / 'ttcf'），
     * 不依赖系统字体引擎，避免坏文件拖到游戏启动时才报错。
     */
    fun import(context: Context, uri: Uri): String {
        val name = queryDisplayName(context, uri) ?: "font.ttf"
        val extension = name.substringAfterLast('.', "").lowercase()
        if (extension !in EXTENSIONS) throw IOException("只支持 TTF / OTF / TTC / OTC 字体文件")
        val target = dir(context)
        if (!target.isDirectory && !target.mkdirs()) throw IOException("无法创建字体目录")
        val temporary = File(target, "custom_font.tmp")
        var total = 0L
        context.contentResolver.openInputStream(uri)?.use { input ->
            temporary.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_BYTES) throw IOException("字体文件超过 64 MB 限制")
                    output.write(buffer, 0, read)
                }
            }
        } ?: throw IOException("无法读取所选字体文件")
        if (!looksLikeFont(temporary)) {
            temporary.delete()
            throw IOException("不是有效的字体文件")
        }
        // 只保留一份自定义字体，替换时先清掉旧文件。
        target.listFiles()?.forEach { if (it.name != temporary.name) it.delete() }
        val destination = File(target, "custom_font.$extension")
        if (destination.exists()) destination.delete()
        if (!temporary.renameTo(destination)) {
            temporary.delete()
            throw IOException("无法保存字体文件")
        }
        prefs(context).edit().putString(KEY_PATH, destination.absolutePath).putString(KEY_NAME, name).apply()
        return name
    }

    /** 移除自定义字体（下次启动游戏恢复原来的字体）。 */
    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_PATH).remove(KEY_NAME).apply()
        dir(context).listFiles()?.forEach { it.delete() }
    }

    private fun looksLikeFont(file: File): Boolean {
        if (!file.isFile || file.length() < 12) return false
        val header = ByteArray(4)
        file.inputStream().use { if (it.read(header) != 4) return false }
        val tag = String(header, Charsets.ISO_8859_1)
        return tag == "OTTO" || tag == "true" || tag == "ttcf" ||
            (header[0].toInt() == 0 && header[1].toInt() == 1 && header[2].toInt() == 0 && header[3].toInt() == 0)
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }
}