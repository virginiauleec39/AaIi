package io.entisgls.launcher.sdl

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/**
 * Custom fonts (EGLS 1.3).
 *
 * The user imports a TTF / OTF / TTC / OTC font through the system file picker;
 * the launcher copies it into the app-private `files/fonts/` and passes it to the
 * native runtime via `--user-font <path>`.
 *
 * The native side registers the font under its real family and points names such
 * as MsgFont / ＭＳ ゴシック at a fallback chain: the custom font first, and the
 * original CJK font for characters the custom font lacks. So switching fonts does
 * not turn uncovered characters into boxes.
 *
 * Only one font is stored as enabled; the rest stay in the list for switching.
 */
object CustomFonts {
    /** Font extensions we accept; FreeType reads all of them. */
    val EXTENSIONS = listOf("ttf", "otf", "ttc", "otc")

    /** Size cap for one font file; the native side applies the same 64 MB limit. */
    private const val MAX_BYTES = 48L * 1024L * 1024L

    private const val PREFS = "egls_fonts"
    private const val KEY_ENABLED = "enabled"

    /** Font storage directory: `files/fonts`. */
    fun directory(context: Context): File = File(context.filesDir, "fonts")

    /** Imported font files, sorted by name, skipping empty files and non-font extensions. */
    fun list(context: Context): List<File> =
        directory(context).listFiles()
            ?.filter { it.isFile && it.length() > 0 && it.extension.lowercase() in EXTENSIONS }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()

    /** The enabled font; null when none is enabled or its file was deleted. */
    fun enabled(context: Context): File? {
        val name = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ENABLED, null) ?: return null
        val file = File(directory(context), name)
        return if (file.isFile && file.length() > 0) file else null
    }

    /** Enable or disable one font; null disables all of them and returns to the engine font. */
    fun setEnabled(context: Context, file: File?) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .apply { if (file == null) remove(KEY_ENABLED) else putString(KEY_ENABLED, file.name) }
            .apply()
    }

    /**
     * Copies the font at [uri] into `files/fonts` and returns the copied file.
     * A wrong extension, an oversized file, or a failed copy throws
     * [IllegalArgumentException]; the UI shows that message directly.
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
        // De-duplicate the file name: an existing name gets a numeric suffix instead of
        // overwriting a font the user already imported.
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

    /** Deletes a font; if it is the enabled one, disables it as well. */
    fun remove(context: Context, file: File): Boolean {
        if (enabled(context)?.name == file.name) setEnabled(context, null)
        return file.delete() || !file.exists()
    }

    /** Compares content with an existing same-named file, so importing the same font again does not leave a copy. */
    private fun sameContent(context: Context, uri: Uri, existing: File): Boolean = try {
        val incoming = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        incoming != null && incoming.contentEquals(existing.readBytes())
    } catch (error: Exception) {
        false
    }
}
