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

    // --- Observable state ---------------------------------------------------
    var games by mutableStateOf<List<ResourceStore.Game>>(emptyList()); private set
    var selectedId by mutableStateOf<String?>(libraryPrefs.getString("selected_game", null)); private set
    var check by mutableStateOf(Check.CHECKING); private set
    var statusMessage by mutableStateOf(""); private set
    var importState by mutableStateOf<ResourceImporter.State?>(null); private set
    var driverImporting by mutableStateOf(false); private set

    /** AliceSoft 运行时需要「所有文件访问」才能直接读取 SAF 目录（不复制）；true 时弹引导对话框。 */
    var needsAllFilesAccess by mutableStateOf(false)

    /** One-shot message shown above the library (PSB key saved, errors, ...). */
    var notice by mutableStateOf<String?>(null)

    /** Cover art loader: local folder art first, VNDB as the automatic fallback. */
    val covers = GameCoverLoader(app)

    /** Bumped after the registry file is deleted so the settings page refreshes. */
    var registryRevision by mutableIntStateOf(0); private set

    /** 更新系统：远端发现的新版本（null = 无更新或尚未检查）。 */
    var updateInfo by mutableStateOf<UpdateInfo?>(null); private set
    /** 设置页「检查更新」一行显示的检查状态。 */
    var updateStatus by mutableStateOf<String?>(null); private set
    private var updateChecked = false

    /** 自定义字体（EGLS 1.3）：当前生效的字体文件名，null 表示未设置。 */
    var customFontName by mutableStateOf(CustomFont.displayName(app)); private set

    val selected: ResourceStore.Game? get() = games.firstOrNull { it.id == selectedId }

    /** Library entry by id, used by the detail page while it is open. */
    fun gameById(id: String?): ResourceStore.Game? = games.firstOrNull { it.id == id }
    val isImporting: Boolean get() = importState?.running == true
    val canLaunch: Boolean get() = check == Check.READY && selected != null && !isImporting && !driverImporting

    // --- Lifecycle ----------------------------------------------------------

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
     * 拉取 GitHub 上的 update.json。manual=true 时把状态显示在设置页；
     * 启动时的自动检查失败完全静默，只有发现新版本才弹更新提示。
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
     * 手动注册表：把编辑器里的 Codes32 文本写回所选游戏的注册表文件
     * （先写 .tmp 再原子替换）。成功返回 null，失败返回给用户看的错误。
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

    // --- Library maintenance (detail page / long-press menu) -------------------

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

    // --- Folder import (SAF tree) --------------------------------------------

    /** Starts importing a folder the user picked through the system tree picker. */
    fun beginImport(tree: Uri) {
        if (isImporting) return
        notice = null
        ResourceImporter.begin(app, tree)
    }

    fun cancelImport() {
        ResourceImporter.cancel()
    }

    // --- 自定义字体 -------------------------------------------------------------

    /** 复制并启用用户选的字体文件；出错时写入 [notice] 提示。 */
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

    /** 移除自定义字体，恢复游戏自带字体。 */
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

    // --- E-mote driver supplement ---------------------------------------------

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

    // --- PSB key override -------------------------------------------------------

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

    // --- Readiness --------------------------------------------------------------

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
                EglsPrefs.RUNTIME_ALICE -> aliceReadiness(target, names)
                EglsPrefs.RUNTIME_YURIS -> yurisReadiness(target, names)
                EglsPrefs.RUNTIME_SYSNNN -> systemNnnReadiness(target, names)
                EglsPrefs.RUNTIME_BGI -> bgiReadiness(target, names)
                EglsPrefs.RUNTIME_CMVS -> cmvsReadiness(target, names)
                EglsPrefs.RUNTIME_KRKZ -> krkrzReadiness(target, names)
                else -> ResourceStore.readiness(app, target)
            }
            main.post {
                if (ticket != generation || selected?.id != target.id) return@post
                check = if (problem == null) Check.READY else Check.BLOCKED
                val source = if (target.tree == null || AliceSoftRuntime.hasAllFilesAccess()) {
                    "直接在原目录运行"
                } else {
                    "需要在设置中授予「所有文件访问」后直接运行原目录"
                }
                val base = problem ?: when (runtime) {
                    EglsPrefs.RUNTIME_ALICE -> {
                        val engine = AliceSoftRuntime.detectEngineNames(names) ?: AliceSoftRuntime.ENGINE_SYSTEM4
                        "资源可读取，识别为 AliceSoft 游戏（${AliceSoftRuntime.engineLabel(engine)}），$source。"
                    }
                    EglsPrefs.RUNTIME_YURIS -> "资源可读取，识别为 YU-RIS 游戏（yuris-kernel），$source。"
                    EglsPrefs.RUNTIME_SYSNNN -> "资源可读取，识别为 SystemNNN 游戏（Emberfall），$source。"
                    EglsPrefs.RUNTIME_BGI -> "资源可读取，识别为 Ethornell / BGI 游戏（openbgi），$source。"
                    EglsPrefs.RUNTIME_CMVS -> "资源可读取，识别为 CMVS 游戏（cmvs-rs），$source。"
                    EglsPrefs.RUNTIME_KRKZ -> "资源可读取，识别为 Kirikiri Z 游戏（krkrz 开源运行时），$source。"
                    else -> "资源可读取，启动时将识别配置并检查兼容性。"
                }
                // 汉化启动文件（euphoria_sc.exe / SaDisticBlooD_chs.exe 这类）：
                // 没手动选启动 EXE 时启动会自动优先加载它，先在这里告诉用户。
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
     * 游戏目录顶层的 .exe 候选（汉化 EXE 排最前，其余按名字排序）。详情页
     * 「启动 EXE」一行用它做切换环，例如目录里同时有 a.exe / b.exe 时可以
     * 在启动前选要用的那个；不手动选时启动会自动识别汉化 EXE 并优先加载。
     */
    fun exeCandidates(game: ResourceStore.Game): List<String> =
        ChinesePatchExe.sortCandidates(
            runCatching { namesOf(game) }
                .getOrDefault(emptyList())
                .filter { !it.contains('/') && it.lowercase().endsWith(".exe") }
        )

    /** 顶层文件名：本地目录直接列出，SAF 目录（系统文件夹选择器加入的都算）通过文档树读取。 */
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

    /** SAF 目录：顶层 + 一层子目录（有些游戏把 .ain/.ald 放在子目录里）。 */
    private fun collectNames(access: DocumentTreeAccess, relative: String, out: MutableList<String>, depth: Int) {
        for (name in access.list(relative)) {
            out += name
            val info = access.stat(if (relative.isEmpty()) name else "$relative/$name")
            if (info[0] == 2L && depth < 1) collectNames(access, if (relative.isEmpty()) name else "$relative/$name", out, depth + 1)
        }
    }

    /** Kirikiri Z 检查：根目录要有 *.xp3 封包或 startup.tjs。 */
    private fun krkrzReadiness(game: ResourceStore.Game, names: List<String>): String? {
        if (game.tree == null && !game.directory.isDirectory) return "游戏目录不存在，请重新导入。"
        if (!KrkrzRuntime.markerNames(names)) return "未找到 Kirikiri 游戏文件（*.xp3 封包或 startup.tjs）。"
        return null
    }

    /** AliceSoft 运行时检查：目录里要有 AliceSoft 引擎的标记文件；SAF 目录可以复制或直连。 */
    private fun aliceReadiness(game: ResourceStore.Game, names: List<String>): String? {
        if (game.tree == null && !game.directory.isDirectory) return "游戏目录不存在，请重新导入。"
        if (AliceSoftRuntime.detectEngineNames(names) == null) return "未找到 AliceSoft 游戏文件（.ain / .ald / System*.ini）。"
        return null
    }

    /** YU-RIS 运行时检查：*.ypf / ysbin 标记；散盘目录里没有 ypf 时按 ysbin。 */
    private fun yurisReadiness(game: ResourceStore.Game, names: List<String>): String? {
        if (game.tree == null && !game.directory.isDirectory) return "游戏目录不存在，请重新导入。"
        if (YuRisRuntime.markerNames(names)) return null
        val dir = if (game.tree == null) game.directory else AliceSoftRuntime.directPath(app, game.tree)
        if (dir != null && YuRisRuntime.markerDir(dir)) return null
        // 无「所有文件访问」时读不到 SAF 目录里的文件，交给原生探测判定
        if (game.tree != null && dir == null) return null
        return "未找到 YU-RIS 游戏文件（*.ypf / pac/*.ypf / ysbin）。"
    }

    /** SystemNNN 运行时检查：根目录必须有 spt/sys.spt。 */
    private fun systemNnnReadiness(game: ResourceStore.Game, names: List<String>): String? {
        if (game.tree == null && !game.directory.isDirectory) return "游戏目录不存在，请重新导入。"
        if (SystemNnnRuntime.markerNames(names)) return null
        val dir = if (game.tree == null) game.directory else AliceSoftRuntime.directPath(app, game.tree)
        if (dir != null && SystemNnnRuntime.hasMarker(dir)) return null
        if (game.tree != null && dir == null) return null
        return "未找到 SystemNNN 游戏文件（spt/sys.spt）。"
    }

    /** Ethornell / BGI 运行时检查：system.arc / sysprg.arc / BGI.exe。 */
    private fun bgiReadiness(game: ResourceStore.Game, names: List<String>): String? {
        if (game.tree == null && !game.directory.isDirectory) return "游戏目录不存在，请重新导入。"
        if (!BgiRuntime.markerNames(names)) {
            val dir = if (game.tree == null) game.directory else AliceSoftRuntime.directPath(app, game.tree)
            if (dir == null || !BgiRuntime.markerDir(dir)) {
                if (game.tree == null || dir != null) {
                    return "未找到 Ethornell / BGI 游戏文件（system.arc / sysprg.arc / BGI.exe）。"
                }
            }
        }
        if (!BgiRuntime.isRuntimeAvailable(app)) {
            return "已识别为 Ethornell / BGI 游戏，但当前安装包缺少 openbgi 原生宿主库（libopenbgi_host.so）。"
        }
        return null
    }

    /** CMVS / CVNS 运行时检查：data/pack/start.ps3（或 ps2/pss）+ script.cpz，或 cmvs*.exe / cvns.exe。 */
    private fun cmvsReadiness(game: ResourceStore.Game, names: List<String>): String? {
        if (game.tree == null && !game.directory.isDirectory) return "游戏目录不存在，请重新导入。"
        val dir = if (game.tree == null) game.directory else AliceSoftRuntime.directPath(app, game.tree)
        val marker = CmvsRuntime.markerNames(names) || (dir != null && CmvsRuntime.markerDir(dir))
        if (!marker) return "未找到 CMVS 游戏文件（data/pack/start.ps3 + data/pack/script.cpz 或 cmvs.exe / cvns.exe）。"
        if (dir != null && !CmvsRuntime.hasStartData(dir) && names.any { it.lowercase().endsWith(".cpz") || it.lowercase().endsWith(".ps3") }) {
            // 散层 SAF 文件已在 names 里，交给原生宿主做最终识别。
        }
        if (!CmvsRuntime.isRuntimeAvailable(app)) {
            return "已识别为 CMVS 游戏，但当前安装包缺少 cmvs-host 原生库（libcmvs_host.so）。"
        }
        return null
    }

    private fun launchAlice(
        gameId: String, directory: File, chosenExe: String = "",
        patchFiles: String = "", patchEncoding: String = "",
    ) {
        app.startActivity(Intent(app, AliceSoftActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("game_id", gameId)
            .putExtra("alice_dir", directory.absolutePath)
            .putExtra("game_exe", chosenExe)
            .putExtra("game_patch", patchFiles)
            .putExtra("game_patch_encoding", patchEncoding))
    }

    /** 引擎设置页改了运行时后，如果改的是当前选中的游戏就重新检查就绪状态。 */
    fun refreshReadinessIfSelected(gameId: String) {
        if (selectedId == gameId) checkReadiness()
    }

    // --- Launch -------------------------------------------------------------------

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
     * 按该游戏选择的运行时启动：默认进入 EGLS（SDL3 + EntisGLS 引擎）；
     * 选择 AliceSoft 时进入 [AliceSoftActivity]（SDL2 + system3/xsystem35/xsystem4）。
     */
    /** 游戏真实目录：SAF 目录映射回原路径，补丁必须下到运行时真正读的地方。 */
    private fun realGameDir(target: ResourceStore.Game): File =
        if (target.tree == null) target.directory
        else AliceSoftRuntime.directPath(app, target.tree) ?: target.directory

    /**
     * 内置补丁预同步：选中/检查游戏时后台从 AaIi-patch 仓库拉，
     * 这样点启动时补丁通常已经在目录里，不用等网络。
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
        // 内置补丁还没同步完就先等它：补丁没进目录就启动，
        // 汉化必然不加载（旧版异步下载不等完成，第一次启动永远赶不上）。
        val dir = realGameDir(target)
        if (!BuiltinPatch.isFresh(app, dir)) {
            pendingLaunchId = target.id
            notice = "正在同步内置汉化补丁…"
            prefetchBuiltinPatch(target)
            // 预同步已在跑时上面的调用会直接返回，等它完成回调里启动；
            // 若同步刚结束（竞态），这里兜底直接启动。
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
            // 启动页选的 EXE：必须是目录顶层真实存在的 .exe，否则按「自动」处理。
            // 自动时优先识别汉化启动文件（euphoria_sc.exe / SaDisticBlooD_chs.exe
            // 这类与原版 EXE 放在同一目录的汉化 EXE），所有运行时都传同一个
            // game_exe：EGLS 读它内嵌的启动配置，AliceSoft 找同名 .ain，
            // YU-RIS / BGI 按它把文本编码切到 GBK/Big5。手动选过则以手动为准。
            // 手动选择按大小写不敏感匹配目录里的真实文件名（存的是
            // euphoria_sc.exe、目录里是 Euphoria_SC.EXE 也要认）；手动选的
            // 文件不存在时回退到自动识别的汉化 EXE，而不是原版 EXE。
            // 汉化加载统一走 PatchLoader（1.0.3 重写）：一次算出启动 EXE、
            // 原版 EXE、配套补丁、编码提示，各运行时只执行 Plan。
            val plan = PatchLoader.resolve(names, EglsPrefs.manualExe(app, target))
            val chosenExe = plan.exe
            val patchCompanions = (plan.companions + plan.patchFiles + DvloRust.scan(names)).distinct()
            val patchOriginal = plan.originalExe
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
            // 原生运行时（AliceSoft / YU-RIS / SystemNNN）只认 POSIX 路径：本地目录直接用；
            // SAF 目录（系统文件夹选择器加入的目录）在「所有文件访问」下映射为原路径，游戏
            // 始终在原目录运行，不复制。未授权时弹出引导而不是复制。
            val tree = target.tree
            val directory = if (tree == null) target.directory else AliceSoftRuntime.directPath(app, tree)
            if (directory == null) {
                needsAllFilesAccess = true
                return true
            }
            when (runtime) {
                EglsPrefs.RUNTIME_ALICE -> launchAlice(target.id, directory, chosenExe, patchCompanions.joinToString(","), patchEncoding)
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
                EglsPrefs.RUNTIME_BGI -> app.startActivity(Intent(app, OpenBgiActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("game_id", target.id)
                    .putExtra("bgi_dir", directory.absolutePath)
                    .putExtra("game_exe", chosenExe)
                    .putExtra("game_patch", patchCompanions.joinToString(","))
                    .putExtra("game_patch_encoding", patchEncoding))
                EglsPrefs.RUNTIME_CMVS -> app.startActivity(Intent(app, CmvsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("game_id", target.id)
                    .putExtra("cmvs_dir", directory.absolutePath)
                    .putExtra("game_exe", chosenExe)
                    .putExtra("game_patch", patchCompanions.joinToString(","))
                    .putExtra("game_patch_encoding", patchEncoding))
                EglsPrefs.RUNTIME_KRKZ -> app.startActivity(Intent(app, KrkrzActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("game_id", target.id)
                    .putExtra("krkrz_dir", directory.absolutePath)
                    .putExtra("game_title", target.name)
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