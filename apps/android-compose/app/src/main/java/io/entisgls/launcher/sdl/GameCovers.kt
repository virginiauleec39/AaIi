package io.entisgls.launcher.sdl

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Cover art for library entries.
 *
 * Resolution order for a game:
 *  1. the already downloaded / extracted cache (`files/covers/<id>.cover`);
 *  2. a cover image shipped inside the game folder itself (cover.jpg,
 *     folder.png, …) — both SAF trees and plain directories are checked;
 *  3. the VNDB public API (https://api.vndb.org/kana/vn), searching by the
 *     game's display name, then downloading the first matching cover art.
 *
 * Network and disk work happen on a small background pool; [images] is
 * Compose state so rows update as soon as a bitmap is decoded.
 */
class GameCoverLoader(private val app: Context) {

    /** Decoded covers keyed by game id. Missing key = still loading / no cover. */
    var images by mutableStateOf<Map<String, ImageBitmap>>(emptyMap())
        private set

    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(2)
    private val inFlight = HashSet<String>()
    private val directory: File = File(app.filesDir, "covers").apply { if (!isDirectory) mkdirs() }

    /** Starts loading the cover for [game] once; repeated calls are ignored. */
    fun request(game: ResourceStore.Game) {
        synchronized(inFlight) {
            if (images.containsKey(game.id) || !inFlight.add(game.id)) return
        }
        pool.execute {
            val bitmap = try {
                load(game)
            } catch (_: Throwable) {
                null
            }
            main.post {
                synchronized(inFlight) { inFlight.remove(game.id) }
                if (bitmap != null) images = images + (game.id to bitmap)
            }
        }
    }

    /** Drops cached bitmaps of games that are no longer in the library. */
    fun retain(ids: Set<String>) {
        if (images.keys.any { it !in ids }) images = images.filterKeys { it in ids }
    }

    fun dispose() {
        pool.shutdownNow()
    }

    /**
     * Replaces the cover of [id] with a picture the user picked (detail page →
     * 编辑游戏 → 更换封面). The file is written to the same cache the loader
     * reads, so the choice survives restarts.
     */
    fun setCustomCover(id: String, source: Uri, gameName: String) {
        pool.execute {
            val bitmap = try {
                GameLibrary.copyCover(app, id, source)
                decode(File(directory, "$id.cover"))
            } catch (_: Throwable) {
                null
            }
            main.post {
                if (bitmap != null) images = images + (id to bitmap)
            }
        }
    }

    /** Drops the cached bitmap of one entry so the next request reloads it. */
    fun forget(id: String) {
        if (images.containsKey(id)) images = images - id
        synchronized(inFlight) { inFlight.remove(id) }
    }

    // ------------------------------------------------------------------ loading

    private fun load(game: ResourceStore.Game): ImageBitmap? {
        val cache = File(directory, "${game.id}.cover")
        if (cache.isFile && cache.length() > 0) {
            decode(cache)?.let { return it }
        }
        if (extractLocalCover(game, cache)) {
            decode(cache)?.let { return it }
        }
        if (fetchVndbCover(game.name, cache)) {
            decode(cache)?.let { return it }
        }
        return null
    }

    private fun decode(file: File): ImageBitmap? = try {
        BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
    } catch (_: Throwable) {
        null
    }

    // --------------------------------------------------------------- local art

    /** File names (without extension) treated as cover art inside a game folder. */
    private val coverStems = setOf("cover", "folder", "icon", "thumb", "thumbnail", "poster", "package", "boxart", "jacket", "logo")
    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "bmp")

    private fun isCoverName(name: String): Boolean {
        val lower = name.lowercase()
        val dot = lower.lastIndexOf('.')
        if (dot <= 0) return false
        return lower.substring(dot + 1) in imageExtensions && lower.substring(0, dot) in coverStems
    }

    /** Copies a local cover image (if one exists) into the cache file. */
    private fun extractLocalCover(game: ResourceStore.Game, cache: File): Boolean {
        return try {
            if (game.tree != null) {
                val access = DocumentTreeAccess(app, game.tree)
                val match = access.list("").firstOrNull { isCoverName(it) } ?: return false
                val info = access.stat(match)
                if (info[0] != 1L) return false
                val fd = access.open(match, "r")
                ParcelFileDescriptor.adoptFd(fd).use { descriptor ->
                    FileInputStream(descriptor.fileDescriptor).use { input ->
                        writeCache(input, cache)
                    }
                }
                true
            } else {
                val files = game.directory.listFiles() ?: return false
                val match = files.firstOrNull { it.isFile && isCoverName(it.name) } ?: return false
                FileInputStream(match).use { input -> writeCache(input, cache) }
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun writeCache(input: InputStream, cache: File) {
        val temp = File(cache.parentFile, cache.name + ".tmp")
        FileOutputStream(temp).use { output -> input.copyTo(output) }
        if (!temp.renameTo(cache)) {
            temp.copyTo(cache, overwrite = true)
            temp.delete()
        }
    }

    // -------------------------------------------------------------------- VNDB

    private fun queryVariants(name: String): List<String> {
        val variants = LinkedHashSet<String>()
        val base = name.trim()
        if (base.isNotEmpty()) variants += base
        // Strip bracketed suffixes such as "（汉化版）" or "[Repack]".
        val noBracket = base.replace(Regex("[（(\\[【].*?[）)\\]】]"), " ").replace(Regex("\\s+"), " ").trim()
        if (noBracket.isNotEmpty()) variants += noBracket
        val dashed = base.substringBefore(" - ").trim()
        if (dashed.isNotEmpty()) variants += dashed
        return variants.toList()
    }

    private fun fetchVndbCover(name: String, cache: File): Boolean {
        seenQueries.clear()
        for (query in queryVariants(name)) {
            val url = searchVndb(query) ?: continue
            if (download(url, cache)) return true
        }
        return false
    }

    private val seenQueries = HashSet<String>()

    /** Queries VNDB Kana `POST /vn` and returns the best cover URL, if any. */
    private fun searchVndb(query: String): String? {
        if (!seenQueries.add(query.lowercase())) return null
        var connection: HttpURLConnection? = null
        try {
            connection = (URL("https://api.vndb.org/kana/vn").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8000
                readTimeout = 10000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", "AaIi/${EglsPrefs.VERSION}")
            }
            val body = JSONObject()
                .put("filters", org.json.JSONArray().put("search").put("=").put(query))
                .put("fields", "title,alttitle,image.url")
                .put("results", 5)
                .toString()
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (connection.responseCode !in 200..299) return null
            val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val results = JSONObject(text).optJSONArray("results") ?: return null
            var firstWithImage: String? = null
            for (index in 0 until results.length()) {
                val entry = results.optJSONObject(index) ?: continue
                val image = entry.optJSONObject("image") ?: continue
                val url = image.optString("url", "")
                if (url.isEmpty()) continue
                if (firstWithImage == null) firstWithImage = url
                val title = entry.optString("title", "")
                val alt = entry.optString("alttitle", "")
                if (title.equals(query, ignoreCase = true) || alt.equals(query, ignoreCase = true) ||
                    title.contains(query, ignoreCase = true) || alt.contains(query, ignoreCase = true)
                ) {
                    return url
                }
            }
            return firstWithImage
        } catch (_: Throwable) {
            return null
        } finally {
            connection?.disconnect()
        }
    }

    private fun download(url: String, cache: File): Boolean {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 15000
                instanceFollowRedirects = true
                // t.vndb.org sits behind a CDN that rejects non-browser agents.
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36",
                )
            }
            if (connection.responseCode !in 200..299) return false
            connection.inputStream.use { input -> writeCache(input, cache) }
            return cache.length() > 0
        } catch (_: Throwable) {
            return false
        } finally {
            connection?.disconnect()
        }
    }
}