package io.entisgls.launcher.sdl

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException

/**
 * Custom font (EGLS 1.3): the user imports a TTF / OTF / TTC / OTC font through the
 * system file picker; it is copied into the app-private `files/fonts/` and the
 * original file name is remembered. GameActivity passes it to the native runtime as
 * `--user-font <absolute path>` on game start, and Win64x applies it as a font
 * fallback chain: glyphs from this font first, the original CJK font for characters
 * it lacks.
 */
object CustomFont {
    private const val PREFS = "egls_font"
    private const val KEY_PATH = "path"
    private const val KEY_NAME = "name"
    private const val MAX_BYTES = 64L * 1024L * 1024L
    private val EXTENSIONS = setOf("ttf", "otf", "ttc", "otc")

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun dir(context: Context): File = File(context.filesDir, "fonts")

    /** The font file currently in effect; null when nothing is imported or the file is gone. */
    fun file(context: Context): File? {
        val path = prefs(context).getString(KEY_PATH, null) ?: return null
        return File(path).takeIf { it.isFile }
    }

    /** Name shown on the settings page (original file name); null when none is set. */
    fun displayName(context: Context): String? =
        if (file(context) != null) prefs(context).getString(KEY_NAME, null) ?: "自定义字体" else null

    /**
     * Copies and validates the font the user picked; returns the file name on success.
     * Failures throw with a message that can be shown as is. Validation only looks at
     * the font header (sfnt 0x00010000 / 'true' / 'OTTO' / 'ttcf') and does not rely on
     * the system font engine, so a bad file is rejected here instead of at game start.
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
        // Only one custom font is kept; clear the old files first when replacing.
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

    /** Removes the custom font; the next game launch goes back to the original font. */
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