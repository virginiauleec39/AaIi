package io.entisgls.launcher.sdl

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * State holder behind the Compose screens: the user-owned game library, the
 * selected game, background readiness checks (SAF access can be slow) and the
 * folder-import transaction. Kept outside composition so switching tabs never
 * restarts a check.
 */
class EglsController(private val app: Context) : ResourceImporter.Listener {

    enum class Check { CHECKING, READY, BLOCKED }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val libraryPrefs = app.getSharedPreferences("sdl_resources", Context.MODE_PRIVATE)
    private var readinessTask: Future<*>? = null
    private val patchWorker = Executors.newSingleThreadExecutor()
    private val patchSyncingIds = mutableSetOf<String>()
    private var pendingLaunchId: String? = null
    private var generation = 0
    private var started = false

    // Observable state
    var games by mutableStateOf<List<ResourceStore.Game>>(emptyList()); private set
    var selectedId by mutableStateOf<String?>(libraryPrefs.getString("selected_game", null)); private set
    var check by mutableStateOf(Check.CHECKING); private set
    var statusMessage by mutableStateOf(""); private set
    var importState by mutableStateOf<ResourceImporter.State?>(null); private set
    var driverImporting by mutableStateOf(false); private set

    /** The native runtime needs "all files access" to read a SAF folder directly (no copy); when true, show the guide dialog. */
    var needsAllFilesAccess by mutableStateOf(false)

    /** One-shot message shown above the library (PSB key saved, errors, ...). */
    var notice by mutableStateOf<String?>(null)

    /** Cover art loader: local folder art first, VNDB as the automatic fallback. */
    val covers = GameCoverLoader(app)

    /** Bumped after the registry file is deleted so the settings page refreshes. */
    var registryRevision by mutableIntStateOf(0); private set

    /** New version found remotely; null = no update or not checked yet. */
    var updateInfo by mutableStateOf<UpdateInfo?>(null); private set
    /** Check status shown on the "check for updates" row of the settings page. */
    var updateStatus by mutableStateOf<String?>(null); private set
    private var updateChecked = false

    /** Custom font (EGLS 1.3): the active font file name, null when unset. */
    var customFontName by mutableStateOf(CustomFont.displayName(app)); private set

    val selected: ResourceStore.Game? get() = games.firstOrNull { it.id == selectedId }

    /** Library entry by id, used by the detail page while it is open. */
    fun gameById(id: String?): ResourceStore.Game? = games.firstOrNull { it.id == id }
    val isImporting: Boolean get() = importState?.running == true
    val canLaunch: Boolean get() = check == Check.READY && selected != null && !isImporting && !driverImporting

    // Lifecycle

    /** Registers as importer listener and (re)reads the library. */
    fun attach() {
        ResourceImporter.attach(this)
        if (!started) {
            started = true
            reload()
            checkUpdates(manual = false)
        }
    }

    /**
     * Fetches update.json from GitHub. manual=true shows the status on the
     * settings page; the automatic check at start-up fails silently and only
     * prompts when a new version is found.
     */
    fun checkUpdates(manual: Boolean) {
        if (manual) updateStatus = "正在检查更新…"
        worker.submit {
            try {
                val info = UpdateChecker.fetch()
                    ?.takeIf { UpdateChecker.isNewer(it, UpdateChecker.installedVersionCode(app)) }
                main.post {
                    if (info != null) {
                        updateInfo = info
                        updateStatus = "发现新版本 ${info.version}"
                    } else {
                        updateStatus = if (manual) "已是最新版本" else null
                    }
                }
            } catch (_: Exception) {
                main.post { if (manual) updateStatus = "检查更新失败" }
            }
        }
    }

    fun dismissUpdate() { updateInfo = null }

    fun detach() {
        ResourceImporter.detach(this)
    }

    fun dispose() {
        cancelReadiness()
        covers.dispose()
        worker.shutdownNow()
    }

    /**
     * Re-reads the library directory; selects the first game when needed.
     *
     * The scan runs on the worker thread: at start-up the UI is painted
     * immediately with the previous selection instead of waiting for SAF
     * metadata, which is what keeps the first frame instant.
     */
    fun reload(message: String? = null) {
        val pendingNotice = message
        worker.submit {
            try {
                val found = ResourceStore.games(app)
                main.post {
                    games = found
                    if (selectedId == null || found.none { it.id == selectedId }) {
                        selectedId = found.firstOrNull()?.id
                    }
                    libraryPrefs.edit().putString("selected_game", selectedId).apply()
                    if (!pendingNotice.isNullOrEmpty()) notice = pendingNotice
                    checkReadiness()
                    // Kick off cover loading (local art, then VNDB fallback).
                    covers.retain(found.map { it.id }.toSet())
                    found.forEach { covers.request(it) }
                }
            } catch (error: IOException) {
                main.post {
                    check = Check.BLOCKED
                    statusMessage = error.message ?: "无法读取游戏库"
                }
            }
        }
    }

    /**
     * Deletes the selected game's Codes32 registry file. The runtime re-seeds
     * the Windows defaults on the next launch.
     */
    fun resetRegistry() {
        val target = selected ?: return
        val file = EglsPrefs.registryFile(app, target.id)
        file.delete()
        File(file.path + ".tmp").delete()
        markRegistryChanged()
        notice = "已重置「${target.name}」的注册表。"
    }

    /**
     * Manual registry: writes the Codes32 text from the editor back to the
     * selected game's registry file (write .tmp first, then swap it in
     * atomically). Returns null on success, or an error to show the user.
     */
    fun saveRegistry(text: String): String? {
        val target = selected ?: return "请先在首页选择一个游戏。"
        val file = EglsPrefs.registryFile(app, target.id)
        return try {
            file.parentFile?.mkdirs()
            val temporary = File(file.path + ".tmp")
            temporary.writeText(text, Charsets.UTF_8)
            if (file.exists() && !file.delete()) return "无法替换旧的注册表文件"
            if (!temporary.renameTo(file)) return "无法写入注册表文件"
            markRegistryChanged()
            null
        } catch (failure: IOException) {
            "保存失败：${failure.message ?: failure.javaClass.simpleName}"
        }
    }

    fun select(id: String) {
        if (id == selectedId) return
        selectedId = id
        libraryPrefs.edit().putString("selected_game", id).apply()
        notice = null
        checkReadiness()
    }

    // Library maintenance (detail page / long-press menu)

    /** Renames one library entry in place; returns an error text or null. */
    fun renameGame(id: String, name: String): String? {
        val failure = GameLibrary.rename(app, id, name)
        return if (failure == null) {
            reload("已重命名为「${name.trim()}」。")
            null
        } else {
            notice = failure
            failure
        }
    }

    /** Removes one entry from the library (the user's own folder stays untouched). */
    fun removeGame(id: String) {
        val target = gameById(id) ?: return
        if (id == selectedId) selectedId = null
        worker.submit {
            val failure = GameLibrary.remove(app, id)
            main.post {
                if (failure != null) {
                    notice = failure
                } else {
                    covers.forget(id)
                    reload("已移出「${target.name}」。")
                }
            }
        }
    }

    /** Stores a user-picked picture as the cover of one entry. */
    fun setCover(id: String, source: Uri) {
        val target = gameById(id) ?: return
        covers.setCustomCover(id, source, target.name)
    }

    // Folder import (SAF tree)

    /** Starts importing a folder the user picked through the system tree picker. */
    fun beginImport(tree: Uri) {
        if (isImporting) return
        notice = null
        ResourceImporter.begin(app, tree)
    }

    fun cancelImport() {
        ResourceImporter.cancel()
    }

    // Custom fonts

    /** Copies and enables the user-picked font file; writes a hint to [notice] on failure. */
    fun importCustomFont(source: Uri) {
        worker.submit {
            try {
                val name = CustomFont.import(app, source)
                main.post {
                    customFontName = name
                    notice = "已启用自定义字体「$name」，启动游戏生效。"
                }
            } catch (error: Exception) {
                main.post {
                    notice = "字体导入失败：${error.message ?: error.javaClass.simpleName}"
                }
            }
        }
    }

    /** Removes the custom font and goes back to the game's own font. */
    fun clearCustomFont() {
        CustomFont.clear(app)
        customFontName = null
        notice = "已移除自定义字体。"
    }

    /** Called by the manual registry editor after the store file changes. */
    fun markRegistryChanged() {
        registryRevision++
    }

    /** Called by [ResourceImporter] on the main thread whenever its state changes. */
    override fun onImportState(state: ResourceImporter.State) {
        importState = state
        if (state.running) {
            cancelReadiness()
            check = Check.CHECKING
            statusMessage = state.message
            return
        }
        val imported = state.importedId
        if (imported != null) {
            selectedId = imported
            libraryPrefs.edit().putString("selected_game", imported).apply()
            // Show the import result once as a notice; plain resumes stay quiet.
            reload(state.message)
        } else {
            reload()
        }
    }

    // E-mote driver supplement

    /** Copies a user-picked DLL into the selected game (data only, never executed). */
    fun importDriver(source: Uri) {
        val target = selected ?: return
        if (isImporting || driverImporting) return
        driverImporting = true
        cancelReadiness()
        check = Check.CHECKING
        statusMessage = "正在复制并检查 E-mote 驱动…"
        worker.submit {
            val message = try {
                EmoteDriverImport.copy(app, target.id, source)
                "驱动已补充到所选游戏。启动时会读取并校验参数；不会执行 DLL。"
            } catch (error: Exception) {
                "驱动导入失败：${error.message ?: error.javaClass.simpleName}"
            }
            main.post {
                driverImporting = false
                if (selected?.id == target.id) checkReadiness(message) else reload()
            }
        }
    }

    // PSB key override

    /** Validates and stores the per-game PSB key. Returns an error text or null. */
    fun savePsbKey(text: String): String? {
        val target = selected ?: return "请选择要设置的游戏。"
        return try {
            PsbKeySettings.write(app, target.id, text)
            notice = if (PsbKeySettings.normalize(text) == null) "已恢复自动参数来源。" else "已保存该游戏的手动 PSB 参数。"
            checkReadiness()
            null
        } catch (error: IOException) {
            error.message ?: "无法保存 PSB 参数，请重试。"
        }
    }

    // Readiness

    private fun cancelReadiness() {
        ++generation
        readinessTask?.cancel(true)
        readinessTask = null
    }

    /** Checks the selected game's folder on a worker thread (SAF IPC can block). */
    fun checkReadiness(message: String = "") {
        cancelReadiness()
        if (isImporting || driverImporting) return
        val target = selected
        if (target == null) {
            check = Check.BLOCKED
            statusMessage = message.ifEmpty { "还没有游戏。点击「添加游戏文件夹」导入你的游戏目录。" }
            return
        }
        check = Check.CHECKING
        statusMessage = message.ifEmpty { "正在检查资源…" }
        prefetchBuiltinPatch(target)
        val ticket = generation
        readinessTask = worker.submit {
            val names = runCatching { namesOf(target) }.getOrDefault(emptyList())
            val runtime = EglsPrefs.resolveRuntime(names, target, app)
            val problem = when (runtime) {
                EglsPrefs.RUNTIME_YURIS -> yurisReadiness(target, names)
                EglsPrefs.RUNTIME_SYSNNN -> systemNnnReadiness(target, names)
                EglsPrefs.RUNTIME_BGI -> bgiReadiness(target, names)
                EglsPrefs.RUNTIME_CMVS -> cmvsReadiness(target, names)
                else -> ResourceStore.readiness(app, target)
            }
            main.post {
                if (ticket != generation || selected?.id != target.id) return@post
                check = if (problem == null) Check.READY else Check.BLOCKED
                val source = if (target.tree == null || RuntimeSupport.hasAllFilesAccess()) {
                    "直接在原目录运行"
                } else {
                    "需要在设置中授予「所有文件访问」后直接运行原目录"
                }
                val base = problem ?: when (runtime) {
                    EglsPrefs.RUNTIME_YURIS -> "资源可读取，识别为 YU-RIS 游戏（yuris-kernel），$source。"
                    EglsPrefs.RUNTIME_SYSNNN -> "资源可读取，识别为 SystemNNN 游戏（Emberfall），$source。"
                    EglsPrefs.RUNTIME_BGI -> "资源可读取，识别为 Ethornell / BGI 游戏（ethornell-rs），$source。"
                    EglsPrefs.RUNTIME_CMVS -> "资源可读取，识别为 CMVS 游戏（cmvs-rs），$source。"
                    else -> "资源可读取，启动时将识别配置并检查兼容性。"
                }
                // Translated launch files such as euphoria_sc.exe or SaDisticBlooD_chs.exe:
                // with no launch EXE picked by hand, launch prefers it, so tell the user now.
                val manualExe = EglsPrefs.manualExe(app, target)
                val chineseExe = if (problem == null && manualExe.isBlank()) {
                    ChinesePatchExe.detect(names)
                } else {
                    null
                }
                val withChinese = if (chineseExe != null) {
                    "$base\n已自动识别汉化启动文件 $chineseExe，启动时优先加载。"
                } else {
                    base
                }
                statusMessage = if (message.isEmpty()) withChinese else "$message\n$withChinese"
            }
        }
    }

    /**
     * Top-level .exe candidates (translated EXE first, the rest sorted by
     * name). The "launch EXE" row on the detail page cycles through them, so a
     * folder holding both a.exe and b.exe lets the user pick before launch.
     * Without a manual pick, launch detects the translated EXE and prefers it.
     */
    fun exeCandidates(game: ResourceStore.Game): List<String> =
        ChinesePatchExe.sortCandidates(
            runCatching { namesOf(game) }
                .getOrDefault(emptyList())
                .filter { !it.contains('/') && it.lowercase().endsWith(".exe") }
        )

    /** Top-level file names: local folders are listed directly, SAF folders (anything added through the system folder picker) through the document tree. */
    private val namesCache = HashMap<String, List<String>>()

    fun namesOf(game: ResourceStore.Game): List<String> {
        namesCache[game.id]?.let { return it }
        val result = namesOfUncached(game)
        namesCache[game.id] = result
        return result
    }

    private fun namesOfUncached(game: ResourceStore.Game): List<String> {
        if (game.tree == null) {
            val out = ArrayList<String>()
            fun walk(dir: File, prefix: String, depth: Int) {
                for (child in dir.listFiles().orEmpty()) {
                    val rel = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
                    out += rel
                    if (child.isDirectory && depth < 1) walk(child, rel, depth + 1)
                }
            }
            walk(game.directory, "", 0)
            return out
        }
        val names = ArrayList<String>()
        collectNames(DocumentTreeAccess(app, game.tree), "", names, 0)
        return names
    }

    /** SAF folder: top level plus one level of subfolders (some games put .ain/.ald in a subfolder). */
    private fun collectNames(access: DocumentTreeAccess, relative: String, out: MutableList<String>, depth: Int) {
        for (name in access.list(relative)) {
            out += name
            val info = access.stat(if (relative.isEmpty()) name else "$relative/$name")
            if (info[0] == 2L && depth < 1) collectNames(access, if (relative.isEmpty()) name else "$relative/$name", out, depth + 1)
        }
    }

    /** YU-RIS readiness: *.ypf / ysbin markers; an unpacked folder without a ypf is checked for ysbin. */
    private fun yurisReadiness(game: ResourceStore.Game, names: List<String>): String? {
        if (game.tree == null && !game.directory.isDirectory) return "游戏目录不存在，请重新导入。"
        if (YuRisRuntime.markerNames(names)) return null
        val dir = if (game.tree == null) game.directory else RuntimeSupport.directPath(app, game.tree)
        if (dir != null && YuRisRuntime.markerDir(dir)) return null
        // Without "all files access" the SAF folder cannot be read, so leave the decision to native detection.
        if (game.tree != null && dir == null) return null
        return "未找到 YU-RIS 游戏文件（*.ypf / pac/*.ypf / ysbin）。"
    }

    /** SystemNNN readiness: spt/sys.spt must exist at the root. */
    private fun systemNnnReadiness(game: ResourceStore.Game, names: List<String>): String? {
        if (game.tree == null && !game.directory.isDirectory) return "游戏目录不存在，请重新导入。"
        if (SystemNnnRuntime.markerNames(names)) return null
        val dir = if (game.tree == null) game.directory else RuntimeSupport.directPath(app, game.tree)
        if (dir != null && SystemNnnRuntime.hasMarker(dir)) return null
        if (game.tree != null && dir == null) return null
        return "未找到 SystemNNN 游戏文件（spt/sys.spt）。"
    }

    /** Ethornell / BGI readiness: system.arc, sysprg.arc or a BGI series executable (including the translated BGI.chs.exe). */
    private fun bgiReadiness(game: ResourceStore.Game, names: List<String>): String? {
        if (game.tree == null && !game.directory.isDirectory) return "游戏目录不存在，请重新导入。"
        if (!BgiRuntime.markerNames(names)) {
            val dir = if (game.tree == null) game.directory else RuntimeSupport.directPath(app, game.tree)
            if (dir == null || !BgiRuntime.markerDir(dir)) {
                if (game.tree == null || dir != null) {
                    return "未找到 Ethornell / BGI 游戏文件（system.arc / sysprg.arc / BGI 系列可执行文件）。"
                }
            }
        }
        if (!BgiRuntime.isRuntimeAvailable(app)) {
            return "已识别为 Ethornell / BGI 游戏，但当前安装包缺少 ethornell-rs 原生宿主库（libethornell_mobile.so）。"
        }
        return null
    }

    /** CMVS / CVNS readiness: data/pack/start.ps3 (or ps2/pss) plus script.cpz, or cmvs*.exe / cvns.exe. */
    private fun cmvsReadiness(game: ResourceStore.Game, names: List<String>): String? {
        if (game.tree == null && !game.directory.isDirectory) return "游戏目录不存在，请重新导入。"
        val dir = if (game.tree == null) game.directory else RuntimeSupport.directPath(app, game.tree)
        val marker = CmvsRuntime.markerNames(names) || (dir != null && CmvsRuntime.markerDir(dir))
        if (!marker) return "未找到 CMVS 游戏文件（data/pack/start.ps3 + data/pack/script.cpz 或 cmvs.exe / cvns.exe）。"
        if (dir != null && !CmvsRuntime.hasStartData(dir) && names.any { it.lowercase().endsWith(".cpz") || it.lowercase().endsWith(".ps3") }) {
            // Loose SAF files are already in names; the native host makes the final call.
        }
        if (!CmvsRuntime.isRuntimeAvailable(app)) {
            return "已识别为 CMVS 游戏，但当前安装包缺少 cmvs-rs 原生库（libcmvs_android.so）。"
        }
        return null
    }

    /** After the engine settings page changes the runtime, re-check readiness if the changed game is the selected one. */
    fun refreshReadinessIfSelected(gameId: String) {
        if (selectedId == gameId) checkReadiness()
    }

    // Launch

    /**
     * Launches [id] from the detail page or the long-press menu: selects the
     * entry first, then explains (instead of silently ignoring) a refusal.
     */
    fun launchGame(id: String): Boolean {
        if (id != selectedId) select(id)
        if (!canLaunch) {
            notice = when {
                isImporting -> "导入进行中，请稍候。"
                driverImporting -> "正在处理 E-mote 驱动，请稍候。"
                check == Check.CHECKING -> "正在检查资源，请稍候再启动。"
                else -> statusMessage.ifEmpty { "该游戏暂时无法启动。" }
            }
            return false
        }
        return launch()
    }

    /**
     * Launches with the runtime chosen for this game: EGLS (SDL3 + EntisGLS
     * engine) by default; doLaunch dispatches the other runtimes.
     */
    /** The game's real directory: a SAF folder is mapped back to its original path, because patches must land where the runtime actually reads. */
    private fun realGameDir(target: ResourceStore.Game): File =
        if (target.tree == null) target.directory
        else RuntimeSupport.directPath(app, target.tree) ?: target.directory

    /**
     * Built-in patch pre-sync: fetches from the AaIi-patch repo in the
     * background when a game is selected or checked, so the patch is usually
     * already in the folder by the time launch is tapped and no network wait
     * is needed.
     */
    private fun prefetchBuiltinPatch(target: ResourceStore.Game) {
        val dir = realGameDir(target)
        if (target.id in patchSyncingIds || BuiltinPatch.isFresh(app, dir)) return
        patchSyncingIds += target.id
        patchWorker.submit {
            val result = BuiltinPatch.sync(app, target.name, dir)
            main.post {
                patchSyncingIds -= target.id
                if (result.downloaded > 0) {
                    namesCache.remove(target.id)
                    if (selected?.id == target.id) {
                        notice = "已同步内置汉化补丁（${result.downloaded} 个文件）。"
                        checkReadiness()
                    }
                }
                if (pendingLaunchId == target.id) {
                    pendingLaunchId = null
                    if (selected?.id == target.id && canLaunch) doLaunch(target)
                }
            }
        }
    }

    fun launch(): Boolean {
        val target = selected ?: return false
        if (!canLaunch) return false
        // Wait for the built-in patch sync to finish first. Launching before
        // the patch is in the folder means the translation never loads; the old
        // async download did not wait, so the first launch always missed it.
        val dir = realGameDir(target)
        if (!BuiltinPatch.isFresh(app, dir)) {
            pendingLaunchId = target.id
            notice = "正在同步内置汉化补丁…"
            prefetchBuiltinPatch(target)
            // When the pre-sync is already running, the call above returns at
            // once and the completion callback launches. If the sync just
            // finished (race), launch here as a fallback.
            if (target.id !in patchSyncingIds && pendingLaunchId == target.id) {
                pendingLaunchId = null
                return doLaunch(target)
            }
            return true
        }
        return doLaunch(target)
    }

    private fun doLaunch(target: ResourceStore.Game): Boolean {
        return try {
            val names = runCatching { namesOf(target) }.getOrDefault(emptyList())
            val runtime = EglsPrefs.resolveRuntime(names, target, app)
            // Write the auto-detected runtime back to the game's settings (the
            // runtime row then no longer shows "auto"); when a translated BGI
            // EXE was picked by hand, switch the text encoding to GBK too.
            val engine = EglsPrefs.readEngineForGame(app, target)
            if (engine.runtime != runtime) {
                var updated = engine.copy(runtime = runtime)
                if (runtime == EglsPrefs.RUNTIME_BGI && EglsPrefs.bgiWantsGbk(engine.bgi)) {
                    updated = updated.copy(bgi = engine.bgi.copy(textEncoding = "gbk"))
                }
                EglsPrefs.writeEngineForGame(app, target, updated)
            }
            // On auto, prefer a translated launch file (a translated EXE such as
            // euphoria_sc.exe or SaDisticBlooD_chs.exe sitting next to the
            // original). Every runtime gets the same game_exe: EGLS reads its
            // embedded launch config, YU-RIS / BGI switch text encoding to
            // GBK/Big5 from it. A manual pick wins.
            // A manual pick matches the real file name case-insensitively (store
            // euphoria_sc.exe and the folder holds Euphoria_SC.EXE and it still
            // matches); if the picked file is missing, fall back to the detected
            // translated EXE rather than the original.
            // Translation loading goes through PatchLoader (rewritten in 1.0.3):
            // it works out the launch EXE, the original EXE, companion patches and
            // the encoding hint in one pass, and each runtime just executes the Plan.
            val plan = PatchLoader.resolve(names, EglsPrefs.manualExe(app, target))
            val chosenExe = plan.exe
            val patchCompanions = (plan.companions + plan.patchFiles).distinct()
            val patchOriginal = plan.originalExe
            // Translation text encoding hint (gbk / big5): upstream xsystem4 needs --encoding to read scripts as GBK.
            val patchEncoding = plan.textEncoding.orEmpty()
            if (runtime == EglsPrefs.RUNTIME_EGLS) {
                // Re-validate the stored PSB override before handing over to SDL.
                PsbKeySettings.read(app, target.id)
                app.startActivity(Intent(app, GameActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("game_id", target.id)
                    .putExtra("game_exe", chosenExe)
                    .putExtra("game_patch", patchCompanions.joinToString(","))
                    .putExtra("game_patch_original", patchOriginal)
                    .putExtra("game_patch_encoding", patchEncoding))
                return true
            }
            // The native runtimes (YU-RIS / SystemNNN) take POSIX paths only: a
            // local folder is used as is; a SAF folder (anything added through the
            // system folder picker) maps to its original path under "all files
            // access", so the game always runs in place and is never copied. When
            // access is not granted, show the guide instead of copying.
            val tree = target.tree
            val directory = if (tree == null) target.directory else RuntimeSupport.directPath(app, tree)
            if (directory == null) {
                needsAllFilesAccess = true
                return true
            }
            when (runtime) {
                EglsPrefs.RUNTIME_YURIS -> app.startActivity(Intent(app, org.yuris.kernel.YuRisActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("game_id", target.id)
                    .putExtra("yuris_dir", directory.absolutePath)
                    .putExtra("game_exe", chosenExe)
                    .putExtra("game_patch", patchCompanions.joinToString(","))
                    .putExtra("game_patch_encoding", patchEncoding))
                EglsPrefs.RUNTIME_SYSNNN -> app.startActivity(SystemNnnRuntime.launchIntent(
                    app, directory, target.name, EglsPrefs.readEngineForGame(app, target).systemnnn)
                    .putExtra("game_exe", chosenExe)
                    .putExtra("game_patch", patchCompanions.joinToString(","))
                    .putExtra("game_patch_encoding", patchEncoding))
                EglsPrefs.RUNTIME_BGI -> app.startActivity(Intent(app, EthornellActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("game_id", target.id)
                    .putExtra("bgi_dir", directory.absolutePath)
                    .putExtra("game_exe", chosenExe)
                    .putExtra("game_patch", patchCompanions.joinToString(","))
                    .putExtra("game_patch_encoding", patchEncoding))
                EglsPrefs.RUNTIME_CMVS -> {
                    // cmvs-rs native host: write the game directory, font and scale to launch.cfg before launch.
                    writeCmvsLaunchConfig(app, directory, target.id)
                    app.startActivity(Intent(app, CmvsGameActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                EglsPrefs.RUNTIME_XSYSTEM4 -> app.startActivity(Intent(app, XSystem4Activity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("game_id", target.id)
                    .putExtra("xsys4_dir", directory.absolutePath)
                    .putExtra("game_exe", chosenExe)
                    .putExtra("game_patch", patchCompanions.joinToString(","))
                    .putExtra("game_patch_encoding", patchEncoding))
            }
            true
        } catch (error: Exception) {
            statusMessage = error.message ?: "无法启动游戏。"
            check = Check.BLOCKED
            false
        }
    }
}