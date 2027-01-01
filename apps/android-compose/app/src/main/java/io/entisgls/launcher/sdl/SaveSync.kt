package io.entisgls.launcher.sdl

import android.content.Context
import android.util.Base64
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Save import and WebDAV save sync.
 *
 * Most engines keep saves inside the game directory (subdirectories such as `savedata/`
 * or `save/`, or top-level .sav files), so a save package is those files zipped under
 * their relative paths:
 * - Import: pick a zip and unpack it back into the game directory (path traversal
 *   entries are skipped, existing files are overwritten);
 * - WebDAV upload: PUT the current game's save zip to
 *   `<remote dir>/<game name>.zip`;
 * - WebDAV download: fetch that zip from the server and import it.
 *
 * WebDAV settings (server URL, account, password, remote dir) live in app-private
 * preferences and are edited under Settings > Save sync. The password stays on this
 * device and is never uploaded with the saves.
 */
object SaveSync {

    /** Top-level directory names treated as save directories (case-insensitive). */
    private val SAVE_DIR_NAMES = setOf(
        "savedata", "save", "saves", "userdata", "save_data", "savedatas",
    )

    /** Top-level file extensions treated as save files. */
    private val SAVE_FILE_EXTS = setOf("sav", "save")

    data class WebDavConfig(
        val url: String = "",
        val username: String = "",
        val password: String = "",
        val remoteDir: String = "/AaIi/saves",
    ) {
        val configured: Boolean get() = url.isNotBlank()
    }

    private const val PREFS = "egls_webdav"

    fun loadConfig(context: Context): WebDavConfig {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return WebDavConfig(
            url = prefs.getString("url", "") ?: "",
            username = prefs.getString("username", "") ?: "",
            password = prefs.getString("password", "") ?: "",
            remoteDir = prefs.getString("remote_dir", "/AaIi/saves") ?: "/AaIi/saves",
        )
    }

    fun saveConfig(context: Context, config: WebDavConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("url", config.url.trim())
            .putString("username", config.username.trim())
            .putString("password", config.password)
            .putString("remote_dir", config.remoteDir.trim().ifBlank { "/AaIi/saves" })
            .commit()
    }

    /** Real directory of the game on disk; SAF directories need "all files access" to map. */
    fun gameDir(context: Context, game: ResourceStore.Game): File? {
        val tree = game.tree
        return if (tree == null) game.directory.takeIf { it.isDirectory }
        else RuntimeSupport.directPath(context, tree)
    }

    /** Files inside the game directory treated as saves (relative paths). */
    fun saveFiles(dir: File): List<File> {
        val out = ArrayList<File>()
        for (child in dir.listFiles().orEmpty()) {
            when {
                child.isDirectory && child.name.lowercase() in SAVE_DIR_NAMES ->
                    child.walkTopDown().filter { it.isFile }.forEach { out += it }
                child.isFile && child.extension.lowercase() in SAVE_FILE_EXTS -> out += child
            }
        }
        return out
    }

    /** Zip the game saves to [out]; returns the file count, 0 when no saves were found. */
    fun exportZip(dir: File, out: OutputStream): Int {
        val files = saveFiles(dir)
        if (files.isEmpty()) return 0
        ZipOutputStream(out).use { zip ->
            for (file in files) {
                val relative = file.relativeTo(dir).path.replace('\\', '/')
                zip.putNextEntry(ZipEntry(relative))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return files.size
    }

    /**
     * Unpack a save zip into the game directory and return the imported file count.
     * - Entries with a directory prefix (such as `savedata/xxx`) are restored under that path.
     * - When every entry is a flat file, they go into an existing save directory (or the
     *   game root if there is none).
     * Entries with path traversal (`../`) are skipped, so nothing is written outside the
     * game directory.
     */
    fun importZip(dir: File, input: InputStream): Int {
        val entries = ArrayList<Pair<String, ByteArray>>()
        ZipInputStream(input).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val name = entry.name.replace('\\', '/').trimStart('/')
                    if (name.isNotEmpty() && !name.split('/').contains("..")) {
                        entries += name to zip.readBytes()
                    }
                }
                entry = zip.nextEntry
            }
        }
        if (entries.isEmpty()) return 0
        val flat = entries.all { '/' !in it.first }
        val existingSaveDir = dir.listFiles().orEmpty()
            .firstOrNull { it.isDirectory && it.name.lowercase() in SAVE_DIR_NAMES }
        val root = if (flat && existingSaveDir != null) existingSaveDir else dir
        var count = 0
        for ((name, bytes) in entries) {
            val target = File(root, name)
            // Second guard: the extraction target must stay inside the game directory.
            if (!target.canonicalPath.startsWith(dir.canonicalPath)) continue
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
            count++
        }
        return count
    }

    // WebDAV.

    /** Remote save file name: the game name with path-illegal characters removed. */
    private fun remoteFileName(game: ResourceStore.Game): String =
        game.name.replace(Regex("[/\\\\:*?\"<>|]"), "_").trim().ifBlank { "game" } + ".zip"

    private fun encodePath(path: String): String =
        path.split('/').joinToString("/") { segment ->
            URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
        }

    private fun remoteUrl(config: WebDavConfig, game: ResourceStore.Game? = null): String {
        val base = config.url.trim().trimEnd('/')
        val dir = "/" + config.remoteDir.trim().trim('/')
        val file = game?.let { "/" + remoteFileName(it) } ?: ""
        return base + encodePath(dir + file)
    }

    private fun open(config: WebDavConfig, url: String, method: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        if (config.username.isNotEmpty()) {
            val credentials = "${config.username}:${config.password}"
            val encoded = Base64.encodeToString(credentials.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            connection.setRequestProperty("Authorization", "Basic $encoded")
        }
        return connection
    }

    /** Connection test: PROPFIND the remote directory. 2xx or 207 means reachable; 404 also counts, since upload creates the directory. */
    fun testConnection(config: WebDavConfig): String {
        val connection = open(config, remoteUrl(config), "PROPFIND")
        connection.setRequestProperty("Depth", "0")
        val code = connection.responseCode
        connection.disconnect()
        return when {
            code in 200..299 || code == 207 -> "连接成功"
            code == 404 -> "连接成功（远程目录尚不存在，上传时会自动创建）"
            code == 401 || code == 403 -> "账号或密码不正确（HTTP $code）"
            else -> "服务器返回 HTTP $code"
        }
    }

    /** Create the remote directory one level at a time with MKCOL (405 means it already exists, ignore it). */
    private fun ensureRemoteDir(config: WebDavConfig) {
        val base = config.url.trim().trimEnd('/')
        var current = ""
        for (segment in config.remoteDir.trim().trim('/').split('/').filter { it.isNotEmpty() }) {
            current += "/" + segment
            val connection = open(config, base + encodePath(current), "MKCOL")
            connection.responseCode
            connection.disconnect()
        }
    }

    /** Upload this game's saves to WebDAV; returns a result message. */
    fun upload(context: Context, game: ResourceStore.Game): String {
        val config = loadConfig(context)
        if (!config.configured) return "还没配置 WebDAV，请到设置 → 存档同步 填写。"
        val dir = gameDir(context, game)
            ?: return "读不到游戏目录（SAF 目录需要「所有文件访问」权限）。"
        val temp = File.createTempFile("aaii-save-", ".zip", context.cacheDir)
        try {
            val count = temp.outputStream().use { exportZip(dir, it) }
            if (count == 0) return "没找到存档文件（savedata / save 目录或 .sav 文件）。"
            ensureRemoteDir(config)
            val connection = open(config, remoteUrl(config, game), "PUT")
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/zip")
            connection.setFixedLengthStreamingMode(temp.length())
            temp.inputStream().use { input ->
                connection.outputStream.use { input.copyTo(it) }
            }
            val code = connection.responseCode
            connection.disconnect()
            return if (code in 200..299) {
                "已上传 $count 个存档文件到 WebDAV（${remoteFileName(game)}）。"
            } else {
                "上传失败：服务器返回 HTTP $code。"
            }
        } finally {
            temp.delete()
        }
    }

    /** Download this game's saves from WebDAV and import them; returns a result message. */
    fun download(context: Context, game: ResourceStore.Game): String {
        val config = loadConfig(context)
        if (!config.configured) return "还没配置 WebDAV，请到设置 → 存档同步 填写。"
        val dir = gameDir(context, game)
            ?: return "读不到游戏目录（SAF 目录需要「所有文件访问」权限）。"
        val connection = open(config, remoteUrl(config, game), "GET")
        val code = connection.responseCode
        if (code == 404) {
            connection.disconnect()
            return "服务器上还没有这个游戏的存档（${remoteFileName(game)}）。"
        }
        if (code !in 200..299) {
            connection.disconnect()
            return "下载失败：服务器返回 HTTP $code。"
        }
        val count = connection.inputStream.use { importZip(dir, it) }
        connection.disconnect()
        return if (count > 0) "已从 WebDAV 下载并导入 $count 个存档文件。"
        else "下载到的存档包是空的，没有导入任何文件。"
    }
}
