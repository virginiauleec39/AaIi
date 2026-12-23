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
 * 存档导入与 WebDAV 存档同步。
 *
 * 各引擎的存档基本都写在游戏目录里（`savedata/`、`save/` 等子目录，或顶层
 * 的 .sav 文件），所以存档包就是把这些文件按相对路径打成一个 zip：
 * - 导入存档：选一个 zip，解压回游戏目录（防路径穿越，覆盖同名文件）；
 * - WebDAV 上传：把当前游戏的存档 zip PUT 到服务器
 *   `<远程目录>/<游戏名>.zip`；
 * - WebDAV 下载：把服务器上的 zip 拉回来并导入。
 *
 * WebDAV 配置（服务器地址/账号/密码/远程目录）存在应用私有偏好里，
 * 在设置 → 存档同步 里填写。密码只存在本机，不随存档上传。
 */
object SaveSync {

    /** 认作存档目录的顶层子目录名（大小写不敏感）。 */
    private val SAVE_DIR_NAMES = setOf(
        "savedata", "save", "saves", "userdata", "save_data", "savedatas",
    )

    /** 认作存档文件的顶层扩展名。 */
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

    /** 游戏在磁盘上的真实目录；SAF 目录需要「所有文件访问」才能映射。 */
    fun gameDir(context: Context, game: ResourceStore.Game): File? {
        val tree = game.tree
        return if (tree == null) game.directory.takeIf { it.isDirectory }
        else AliceSoftRuntime.directPath(context, tree)
    }

    /** 游戏目录里认作存档的文件（相对路径列表）。 */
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

    /** 把游戏存档打成 zip 写到 [out]；返回打包的文件数，0 表示没找到存档。 */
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
     * 把存档 zip 解压进游戏目录，返回导入的文件数。
     * - 条目带目录（如 `savedata/xxx`）时按相对路径还原；
     * - 全是散文件时放进已有的存档目录（没有就放游戏根目录）。
     * 路径穿越（`../`）条目直接跳过，不写到游戏目录外。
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
            // 双保险：解压目标必须在游戏目录内。
            if (!target.canonicalPath.startsWith(dir.canonicalPath)) continue
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
            count++
        }
        return count
    }

    // --- WebDAV ---------------------------------------------------------------

    /** 远程存档文件名：游戏名清理掉路径非法字符。 */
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

    /** 测试连接：对远程目录发 PROPFIND，能通（2xx/207）或目录不存在（404）都算服务器可达。 */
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

    /** 逐级 MKCOL 建远程目录（已存在返回 405，忽略）。 */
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

    /** 上传该游戏存档到 WebDAV；返回结果说明。 */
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

    /** 从 WebDAV 下载该游戏存档并导入；返回结果说明。 */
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
