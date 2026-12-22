package io.entisgls.launcher.sdl

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/**
 * 自定义字体（EGLS 1.3）
 * ---------------------
 * 用户从系统文件选择器导入一个 TTF / OTF / TTC / OTC 字体，启动器把它复制到
 * 应用私有目录 `files/fonts/`，并通过 `--user-font <path>` 交给原生运行时。
 *
 * 原生端把字体按真实 family 注册，再让 MsgFont / ＭＳ ゴシック 这些字体名指向
 * 一个"回退链"：先用自定义字体，自定义字体缺字时回落到原来的 CJK 字体。因此
 * 换字体不会把没覆盖到的字符变成方框。
 *
 * 只保存"当前启用的一份"，其余文件留在列表里随时切换。
 */
object CustomFonts {
    /** 允许的字体扩展名（FreeType 都能读）。 */
    val EXTENSIONS = listOf("ttf", "otf", "ttc", "otc")

    /** 单个字体文件的大小上限（原生端同样限制 64 MB）。 */
    private const val MAX_BYTES = 48L * 1024L * 1024L

    private const val PREFS = "egls_fonts"
    private const val KEY_ENABLED = "enabled"

    /** 字体存放目录：`files/fonts`。 */
    fun directory(context: Context): File = File(context.filesDir, "fonts")

    /** 已导入的字体文件（按文件名排序，忽略空文件与非字体扩展名）。 */
    fun list(context: Context): List<File> =
        directory(context).listFiles()
            ?.filter { it.isFile && it.length() > 0 && it.extension.lowercase() in EXTENSIONS }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()

    /** 当前启用的字体；文件被删掉或没启用时返回 null。 */
    fun enabled(context: Context): File? {
        val name = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ENABLED, null) ?: return null
        val file = File(directory(context), name)
        return if (file.isFile && file.length() > 0) file else null
    }

    /** 启用 / 停用某份字体；传 null 表示全部停用（用回引擎原字体）。 */
    fun setEnabled(context: Context, file: File?) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .apply { if (file == null) remove(KEY_ENABLED) else putString(KEY_ENABLED, file.name) }
            .apply()
    }

    /**
     * 把 [uri] 指向的字体复制进 `files/fonts`，返回复制后的文件。
     * 扩展名不对、文件过大或复制失败会抛出 [IllegalArgumentException]，界面直接
     * 显示这条消息。
     */
    fun import(context: Context, uri: Uri): File {
        val resolver = context.contentResolver
        val displayName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        val fallbackName = uri.lastPathSegment?.substringAfterLast('/') ?: "font.ttf"
        val rawName = (displayName ?: fallbackName).substringAfterLast('/')
        val extension = rawName.substringAfterLast('.', "").lowercase()
        if (extension !in EXTENSIONS) throw IllegalArgumentException("只支持 TTF / OTF / TTC / OTC 字体文件")
        val directory = directory(context)
        if (!directory.isDirectory && !directory.mkdirs()) throw IllegalArgumentException("无法创建字体目录")
        // 文件名去重：同名已存在时追加序号，不覆盖用户已经导入的字体。
        val base = rawName.substringBeforeLast('.').ifBlank { "font" }
        var target = File(directory, "$base.$extension")
        var index = 2
        while (target.exists() && !sameContent(context, uri, target) && index < 100) {
            target = File(directory, "$base ($index).$extension")
            index++
        }
        val stream = resolver.openInputStream(uri) ?: throw IllegalArgumentException("无法读取所选字体文件")
        stream.use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_BYTES) {
                        target.delete()
                        throw IllegalArgumentException("字体文件过大（上限 48 MB）")
                    }
                    output.write(buffer, 0, read)
                }
            }
        }
        if (target.length() == 0L) {
            target.delete()
            throw IllegalArgumentException("字体文件是空的")
        }
        return target
    }

    /** 删除一份字体；如果它正被启用，一并停用。 */
    fun remove(context: Context, file: File): Boolean {
        if (enabled(context)?.name == file.name) setEnabled(context, null)
        return file.delete() || !file.exists()
    }

    /** 与已存在的同名文件比较内容，避免重复导入同一份字体时生成副本。 */
    private fun sameContent(context: Context, uri: Uri, existing: File): Boolean = try {
        val incoming = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        incoming != null && incoming.contentEquals(existing.readBytes())
    } catch (error: Exception) {
        false
    }
}
