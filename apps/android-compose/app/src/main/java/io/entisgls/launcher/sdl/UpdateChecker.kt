package io.entisgls.launcher.sdl

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 更新系统：读取 GitHub 上的 update.json（版本号 + 更新内容），与本机
 * versionCode 比较。网络失败时静默返回 null，不影响启动。
 */
data class UpdateInfo(
    val version: String,
    val versionCode: Int,
    val notes: List<String>,
    val url: String,
)

object UpdateChecker {
    private const val MAX_BYTES = 128 * 1024
    private const val TIMEOUT_MS = 6000

    /** 镜像加速：直连失败依次换镜像。 */
    val MIRRORS = listOf(
        "",
        "https://gh-proxy.com/",
        "https://ghfast.top/",
        "https://mirror.ghproxy.com/",
    )

    fun mirrored(url: String, mirror: String): String =
        if (mirror.isEmpty()) url else mirror + url

    /** App 内下载 APK 并拉起安装。 */
    fun downloadAndInstall(context: Context, info: UpdateInfo, onProgress: (Int) -> Unit) {
        Thread {
            val apkUrl = "https://github.com/virginiauleec39/AaIi/releases/download/v" +
                info.version + "/AaIi-" + info.version + ".apk"
            var done = false
            for (mirror in MIRRORS) {
                if (done) break
                runCatching {
                    val conn = (URL(mirrored(apkUrl, mirror)).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 15000; readTimeout = 30000; instanceFollowRedirects = true
                    }
                    val total = conn.contentLengthLong
                    val file = java.io.File(context.cacheDir, "AaIi-update.apk")
                    conn.inputStream.use { input ->
                        file.outputStream().use { out ->
                            val buf = ByteArray(8192); var read: Int; var sum = 0L
                            while (input.read(buf).also { read = it } >= 0) {
                                out.write(buf, 0, read); sum += read
                                if (total > 0) onProgress((sum * 100 / total).toInt())
                            }
                        }
                    }
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        context, context.packageName + ".fileprovider", file)
                    context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                    done = true
                }
            }
            if (!done) openDownload(context, info)
        }.start()
    }

    /** 本机 versionCode（不依赖 BuildConfig）。 */
    @Suppress("DEPRECATION")
    fun installedVersionCode(context: Context): Int =
        context.packageManager.getPackageInfo(context.packageName, 0).versionCode

    /**
     * 拉取 update.json；有新版本返回 [UpdateInfo]，已是最新返回 null，
     * 网络错误抛出异常（调用方决定是否静默）。
     */
    fun fetch(): UpdateInfo? {
        val connection = (URL(EglsPrefs.UPDATE_MANIFEST_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            requestMethod = "GET"
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "EGLS-UpdateChecker")
        }
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            val bytes = connection.inputStream.use { input ->
                val buffer = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(4096)
                while (true) {
                    val read = input.read(chunk)
                    if (read < 0) break
                    buffer.write(chunk, 0, read)
                    if (buffer.size() > MAX_BYTES) throw IOException("update.json too large")
                }
                buffer.toByteArray()
            }
            val root = JSONObject(String(bytes, Charsets.UTF_8))
            val version = root.optString("version", "").trim()
            if (version.isEmpty()) return null
            val versionCode = root.optInt("versionCode", 0)
            val notes = ArrayList<String>()
            val array = root.optJSONArray("notes")
            if (array != null) {
                for (i in 0 until array.length()) array.optString(i).takeIf { it.isNotBlank() }?.let { notes += it }
            }
            val url = root.optString("url", "https://github.com/virginiauleec39/AaIi")
            return UpdateInfo(version, versionCode, notes, url)
        } finally {
            connection.disconnect()
        }
    }

    fun isNewer(info: UpdateInfo, installedCode: Int): Boolean = info.versionCode > installedCode

    fun openDownload(context: Context, info: UpdateInfo) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(info.url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }
}