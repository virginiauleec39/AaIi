package io.entisgls.launcher.sdl

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/**
 * Library maintenance actions behind the game detail page and its long-press
 * menu: rename an entry, remove it from the library and replace its cover.
 *
 * A library entry is a directory `library/<id>/` holding `entry.json`. It can
 * live either in the app's private storage or on external app storage (older
 * installs), so both roots are looked up.
 */
object GameLibrary {

    /** Directory holding `entry.json` for [id], or null when it is missing. */
    fun entryDirectory(context: Context, id: String): File? {
        // Entries may live on any volume (internal, SD card, USB / card reader).
        return StorageVolumes.roots(context)
            .map { File(File(it, "library"), id) }
            .firstOrNull { it.isDirectory }
    }

    /**
     * Renames the library entry. The folder name id stays the same, only the
     * display name inside `entry.json` changes.
     */
    fun rename(context: Context, id: String, name: String): String? {
        val trimmed = name.trim().replace(Regex("\\s+"), " ")
        if (trimmed.isEmpty()) return "名字不能为空。"
        if (trimmed.length > 60) return "名字最长 60 个字符。"
        val directory = entryDirectory(context, id) ?: return "找不到这个游戏的记录，请重新添加。"
        val metadata = File(directory, ResourceStore.ENTRY)
        if (!metadata.isFile) return "找不到这个游戏的记录，请重新添加。"
        return try {
            val entry = JSONObject(metadata.readText(Charsets.UTF_8))
            entry.put("name", trimmed)
            ResourceImporter.writeAtomically(metadata, entry.toString(2))
            null
        } catch (error: Exception) {
            "改名失败：${error.message ?: error.javaClass.simpleName}"
        }
    }

    /**
     * Removes the entry from the library together with its Codes32 registry and
     * cached cover. The user's own game folder is never touched — only the
     * `library/<id>` bookkeeping directory and app-owned files are deleted.
     */
    fun remove(context: Context, id: String): String? {
        if (id == ResourceStore.LEGACY_ID) return "旧版内置资源不能移除。"
        val directory = entryDirectory(context, id)
        return try {
            directory?.let { deleteTree(it) }
            EglsPrefs.registryFile(context, id).delete()
            File(EglsPrefs.registryFile(context, id).path + ".tmp").delete()
            File(File(context.filesDir, "covers"), "$id.cover").delete()
            null
        } catch (error: IOException) {
            "移除失败：${error.message ?: error.javaClass.simpleName}"
        }
    }

    /** True when this entry points at a SAF tree the user granted. */
    fun isSafTree(context: Context, id: String): Boolean = try {
        val directory = entryDirectory(context, id)
        val metadata = directory?.let { File(it, ResourceStore.ENTRY) }
        metadata != null && metadata.isFile &&
            JSONObject(metadata.readText(Charsets.UTF_8)).optString("source_tree", "").isNotEmpty()
    } catch (_: Exception) {
        false
    }

    /**
     * Copies a picture the user picked into the cover cache of [id] and returns
     * the decoded bitmap, so the UI can swap it in without another scan.
     */
    fun copyCover(context: Context, id: String, source: Uri) {
        val covers = File(context.filesDir, "covers").apply { if (!isDirectory) mkdirs() }
        val target = File(covers, "$id.cover")
        val temp = File(covers, "$id.cover.tmp")
        val input = context.contentResolver.openInputStream(source)
            ?: throw IOException("无法读取所选图片。")
        input.use { stream ->
            FileOutputStream(temp).use { output -> stream.copyTo(output) }
        }
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
    }

    /** Reads a cover straight from a local file (used by tests / debugging). */
    fun readCover(context: Context, id: String): ByteArray? = try {
        FileInputStream(File(File(context.filesDir, "covers"), "$id.cover")).use { it.readBytes() }
    } catch (_: IOException) {
        null
    }

    private fun deleteTree(target: File) {
        if (target.isDirectory) target.listFiles()?.forEach { deleteTree(it) }
        if (!target.delete() && target.exists()) throw IOException("无法删除 ${target.name}")
    }
}
