package io.entisgls.launcher.sdl

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Built-in patch system: pulls patches from the AaIi-patch repo so the user does
 * not have to supply them.
 *
 * Index format (index.json):
 * {
 *   "version": 1,
 *   "patches": [{
 *     "game": "游戏名",
 *     "aliases": ["别名", "游戏目录名"],
 *     "files": [
 *       {"path": "patches/游戏名/init2/x.fxf", "target": "init2/x.fxf",
 *        "sha256": "...", "size": 12345}
 *     ]
 *   }]
 * }
 * A files entry may also be a plain path string; target is then the part after
 * patches/<game name>/.
 *
 * sync() blocks, so it must run on a background thread. The launch flow waits for
 * it to finish (or time out) before starting the game, so the patch is already in
 * the game directory on first launch.
 */
object BuiltinPatch {
    private const val INDEX_URL =
        "https://raw.githubusercontent.com/virginiauleec39/AaIi-patch/main/index.json"
    private const val BASE =
        "https://raw.githubusercontent.com/virginiauleec39/AaIi-patch/main/"
    private const val TAG = "AaIiPatch"

    /** Minimum interval between two network syncs for the same game; selecting a game pre-syncs, so launch usually hits the cache. */
    private const val FRESH_MS = 10 * 60 * 1000L

    data class Result(val matched: Boolean, val downloaded: Int, val error: String? = null)

    private fun normalize(name: String): String =
        name.lowercase().filter { it.isLetterOrDigit() }

    private fun prefs(context: Context) =
        context.getSharedPreferences("aaii_builtin_patch", Context.MODE_PRIVATE)

    /** Whether this game was synced recently; launch can skip the network instead of waiting on it every time. */
    fun isFresh(context: Context, gameDir: File): Boolean {
        val at = prefs(context).getLong("sync:${gameDir.absolutePath}", 0L)
        return at > 0 && System.currentTimeMillis() - at < FRESH_MS
    }

    private fun markSynced(context: Context, gameDir: File) {
        prefs(context).edit()
            .putLong("sync:${gameDir.absolutePath}", System.currentTimeMillis())
            .apply()
    }

    private fun open(url: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 4000
        conn.readTimeout = 20000
        conn.setRequestProperty("User-Agent", "AaIi")
        return conn
    }

    private fun fetchIndex(context: Context): String {
        val cache = File(context.filesDir, "builtin-patch-index.json")
        return try {
            val text = open(INDEX_URL).inputStream.use { it.readBytes().decodeToString() }
            runCatching { cache.writeText(text) }
            text
        } catch (e: Exception) {
            // Offline or repo temporarily unreachable: fall back to the cached index,
            // so at least the patches we already know about can still download.
            if (cache.isFile) {
                Log.w(TAG, "index fetch failed, using cache: ${e.message}")
                cache.readText()
            } else throw e
        }
    }

    private fun encodePath(path: String): String =
        path.split('/').joinToString("/") {
            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Syncs this game's built-in patch into its directory. Downloads only the single
     * index entry matching the game (game name / alias / directory name, ignoring
     * case and punctuation); never pulls in another game's patch.
     */
    fun sync(context: Context, gameName: String, gameDir: File): Result {
        if (isFresh(context, gameDir)) return Result(matched = false, downloaded = 0)
        return try {
            val index = JSONObject(fetchIndex(context))
            val patches: JSONArray = index.optJSONArray("patches") ?: JSONArray()
            val keys = setOf(normalize(gameName), normalize(gameDir.name))
                .filter { it.isNotEmpty() }.toSet()
            var entry: JSONObject? = null
            for (i in 0 until patches.length()) {
                val candidate = patches.optJSONObject(i) ?: continue
                val names = mutableListOf(candidate.optString("game"))
                val aliases = candidate.optJSONArray("aliases")
                if (aliases != null) {
                    for (j in 0 until aliases.length()) names += aliases.optString(j)
                }
                if (names.any { normalize(it) in keys }) {
                    entry = candidate
                    break
                }
            }
            if (entry == null) {
                markSynced(context, gameDir)
                Log.i(TAG, "no builtin patch for $gameName")
                return Result(matched = false, downloaded = 0)
            }
            val files = entry.optJSONArray("files") ?: JSONArray()
            val baseCanonical = gameDir.canonicalFile
            var downloaded = 0
            for (i in 0 until files.length()) {
                val item = files.opt(i)
                val path: String
                val targetRel: String
                val expectedSha: String
                val expectedSize: Long
                if (item is JSONObject) {
                    path = item.optString("path")
                    targetRel = item.optString("target")
                        .ifEmpty { path.removePrefix("patches/").substringAfter("/") }
                    expectedSha = item.optString("sha256").lowercase()
                    expectedSize = item.optLong("size", -1L)
                } else {
                    path = item.toString()
                    targetRel = path.removePrefix("patches/").substringAfter("/").removeSuffix(".b64")
                    expectedSha = ""
                    expectedSize = -1L
                }
                if (path.isEmpty() || targetRel.isEmpty()) continue
                val target = File(gameDir, targetRel).canonicalFile
                // Patch files may only land inside the game directory; a wrong or
                // tampered index must not escape it.
                if (!target.path.startsWith(baseCanonical.path + File.separator)) {
                    Log.w(TAG, "skip patch file outside game dir: $targetRel")
                    continue
                }
                if (target.isFile) {
                    val upToDate = when {
                        expectedSha.isNotEmpty() -> sha256(target) == expectedSha
                        expectedSize >= 0 -> target.length() == expectedSize
                        else -> true
                    }
                    if (upToDate) continue
                }
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, target.name + ".aaii-tmp")
                try {
                    val bytes = open(BASE + encodePath(path)).inputStream.readBytes()
                    val decoded = if (path.endsWith(".b64")) {
                        android.util.Base64.decode(String(bytes).trim(), android.util.Base64.DEFAULT)
                    } else bytes
                    tmp.writeBytes(decoded)
                    if (expectedSha.isNotEmpty() && sha256(tmp) != expectedSha) {
                        Log.w(TAG, "sha256 mismatch, discard $path")
                        tmp.delete()
                        continue
                    }
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    downloaded++
                    Log.i(TAG, "downloaded $path -> $target")
                } catch (e: Exception) {
                    // A partial file must never be left behind posing as a patch file.
                    tmp.delete()
                    throw e
                }
            }
            markSynced(context, gameDir)
            Log.i(TAG, "sync done game=$gameName downloaded=$downloaded")
            Result(matched = true, downloaded = downloaded)
        } catch (e: Exception) {
            Log.w(TAG, "sync failed for $gameName", e)
            Result(matched = false, downloaded = 0, error = e.message)
        }
    }
}
