package io.entisgls.launcher.sdl

import android.content.Context
import android.net.Uri
import android.os.Environment
import java.io.File

/**
 * Storage volumes and permission checks.
 *
 * Android exposes one app directory per mounted volume through
 * `getExternalFilesDirs()`: index 0 is the built-in storage, the rest are SD
 * cards / USB sticks / card readers. The library is scanned on all of them
 * (see [ResourceStore.storageRoots]), and a game folder can also be granted
 * directly through the system picker from any volume.
 */
object StorageVolumes {

    /** One volume: its app directory, a readable label and whether it is removable. */
    data class Volume(val root: File, val label: String, val removable: Boolean)

    fun all(context: Context): List<Volume> {
        val volumes = ArrayList<Volume>()
        context.getExternalFilesDirs(null)?.forEachIndexed { index, dir ->
            if (dir == null) return@forEachIndexed
            val removable = try {
                Environment.isExternalStorageRemovable(dir)
            } catch (_: Throwable) {
                false
            }
            val label = when {
                removable -> "SD 卡${if (index > 1) " ${index}" else ""}"
                index == 0 -> "内置存储"
                else -> "外置存储 ${index}"
            }
            volumes += Volume(dir, label, removable)
        }
        if (volumes.isEmpty()) volumes += Volume(context.filesDir, "内置存储", false)
        return volumes
    }

    fun labels(context: Context): List<String> = all(context).map { it.label }

    /** Roots scanned for library entries (external volumes first, internal last). */
    fun roots(context: Context): List<File> = all(context).map { it.root } + context.filesDir
}

/** One permission check result shown in the settings dialog. */
data class PermissionRow(val title: String, val ok: Boolean, val detail: String)

/**
 * Verifies what a game start depends on:
 *  * the granted SAF tree of every imported folder is still readable;
 *  * every local game directory can be listed;
 *  * each storage volume's app directory is writable (covers, registry, logs).
 */
object PermissionCheck {

    fun run(context: Context, games: List<ResourceStore.Game>): List<PermissionRow> {
        val rows = ArrayList<PermissionRow>()

        // 1. Storage volumes.
        StorageVolumes.all(context).forEach { volume ->
            val writable = volume.root.isDirectory || volume.root.mkdirs()
            rows += PermissionRow(
                volume.label,
                writable && volume.root.canWrite(),
                if (writable) volume.root.absolutePath else "不可写",
            )
        }

        // 2. Each game folder / SAF grant.
        games.forEach { game ->
            val tree: Uri? = game.tree
            if (tree != null) {
                val ok = try {
                    DocumentTreeAccess(context, tree).list("").isNotEmpty()
                } catch (_: Throwable) {
                    false
                }
                rows += PermissionRow(
                    game.name,
                    ok,
                    if (ok) "已授权" else "授权已失效，请重新添加该文件夹",
                )
            } else {
                val list = game.directory.listFiles()
                val ok = list != null && game.directory.canRead()
                rows += PermissionRow(game.name, ok, if (ok) "可读取" else "目录不可读")
            }
        }

        // 3. App-owned working directories (covers / registry / logs).
        listOf("covers", "registry", "logs").forEach { name ->
            val dir = File(context.filesDir, name)
            val ok = (dir.isDirectory || dir.mkdirs()) && dir.canWrite()
            rows += PermissionRow(dir.name, ok, dir.absolutePath)
        }
        return rows
    }
}
