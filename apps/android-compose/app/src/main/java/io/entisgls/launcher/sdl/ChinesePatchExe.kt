package io.entisgls.launcher.sdl

import java.util.Locale

/**
 * 汉化启动文件自动识别。
 *
 * 很多汉化版不单独给补丁包，而是给一个汉化 EXE，和原版 EXE 放在同一个
 * 游戏目录里，例如 `euphoria_sc.exe`、`SaDisticBlooD_chs.exe`。这个 EXE
 * 内嵌的启动配置（EGLS 的 IDR_COTOMI、AliceSoft 的同名 .ain 等）会指向
 * 汉化后的脚本/资源，所以启动时只要优先选它，汉化就自动加载了，不需要
 * 用户再去详情页手动切「启动 EXE」。
 *
 * 识别规则（只看游戏目录顶层文件名，不读文件内容）：
 * - 汉化标记可以带版本号或后缀，标记后面跟什么都认：
 *   `SaDisticBlooD_chs.0110.exe`、`game_chs0110.exe`、`game_chs_v2.exe`、
 *   `game_chs-1.10.exe`、`game_chs_fix.exe`、`game[chs].exe`、
 *   `gameCHS.exe`、`游戏汉化版.exe`、`game_简体中文.exe` 等。
 * - 简体标记 chs / sc / gbk / gb2312 / zhs / cn / zh-cn，繁体标记
 *   cht / tc / big5 / zht / zh-tw，通用标记 chinese / zh，以及中文词
 *   汉化 / 简体 / 简中 / 繁体 / 繁中 / 中文。短标记（sc / tc / cn / tw）
 *   要求前面有分隔符，避免把 `scene.exe`、`music.exe` 误判。
 * - 安装/卸载/配置类 EXE（setup / install / uninstall / config 等）即使
 *   带汉化标记也不选，它们不是游戏入口。
 * - 多个候选时：先选去掉标记和版本号后能与原版 EXE 对上的
 *   （`euphoria.exe` + `euphoria_sc.exe`）；其次按标记强度；再按版本号
 *   从高到低自动算（没写版本号按 0 算，`_chs.0110` > `_chs.0001` >
 *   `_chs`，`_chs_v1.10` > `_chs_v1.2`）；最后按文件名，保证结果稳定。
 */
object ChinesePatchExe {

    private enum class Kind { SIMPLIFIED, TRADITIONAL, GENERIC }

    /** 一个汉化标记：文本、简繁、强度、是否允许直接粘在游戏名后面。 */
    private data class Marker(
        val text: String,
        val kind: Kind,
        val strength: Int,
        val allowAttached: Boolean,
    )

    private val MARKERS = listOf(
        Marker("gb2312", Kind.SIMPLIFIED, 100, true),
        Marker("big5", Kind.TRADITIONAL, 100, true),
        Marker("chinese", Kind.GENERIC, 90, true),
        Marker("chs", Kind.SIMPLIFIED, 100, true),
        Marker("cht", Kind.TRADITIONAL, 100, true),
        Marker("gbk", Kind.SIMPLIFIED, 100, true),
        Marker("zhs", Kind.SIMPLIFIED, 95, true),
        Marker("zht", Kind.TRADITIONAL, 95, true),
        Marker("zh-cn", Kind.SIMPLIFIED, 95, false),
        Marker("zh-tw", Kind.TRADITIONAL, 95, false),
        Marker("zh_cn", Kind.SIMPLIFIED, 95, false),
        Marker("zh_tw", Kind.TRADITIONAL, 95, false),
        Marker("cn", Kind.SIMPLIFIED, 85, false),
        Marker("sc", Kind.SIMPLIFIED, 90, false),
        Marker("tc", Kind.TRADITIONAL, 90, false),
        Marker("tw", Kind.TRADITIONAL, 80, false),
        Marker("zh", Kind.GENERIC, 80, false),
    )

    /** 文件名里直接出现的中文标记（不要求词元边界）。 */
    private val WORD_MARKERS = listOf(
        "简体中文" to Kind.SIMPLIFIED,
        "繁体中文" to Kind.TRADITIONAL,
        "汉化" to Kind.SIMPLIFIED,
        "简体" to Kind.SIMPLIFIED,
        "简中" to Kind.SIMPLIFIED,
        "繁体" to Kind.TRADITIONAL,
        "繁中" to Kind.TRADITIONAL,
        "中文" to Kind.GENERIC,
    )

    /** 不是游戏入口的 EXE：带这些词元的一律不自动选。 */
    private val EXCLUDED_TOKENS = setOf(
        "setup", "install", "installer", "uninstall", "uninstaller", "unins",
        "config", "settings", "update", "updater", "patcher",
    )
    private val EXCLUDED_WORDS = listOf("安装", "卸载")

    private val TOKEN_SEPARATORS = Regex("[_\\-.\\s\\[\\]()]+")

    /**
     * 标记后面的版本号：分隔符 + 可选 v/ver + 数字组。
     * `chs.0110` → [110]，`chs_v1.10` → [1, 10]，`chs2` → [2]，
     * 没写版本号 → 空（按 0 算）。
     */
    private val VERSION_AFTER_MARKER =
        Regex("^[ _\\-.]*(?:ver|version|v)?[ _\\-.]*(\\d+(?:[._-]\\d+)*)")

    /** 一次识别结果：简繁、强度、版本号、去掉标记后的原版名。 */
    private data class Analysis(
        val kind: Kind,
        val strength: Int,
        val version: List<Int>,
        val base: String,
    )

    /** [name] 是不是顶层的汉化启动 EXE（例如 `euphoria_sc.exe`）。 */
    fun isChinesePatchExe(name: String): Boolean = analyze(name) != null

    /**
     * 汉化 EXE 的配套补丁文件：与汉化 EXE 同主名的 .pack / .dll / .noa /
     * .ain（如 euphoria_sc.exe + euphoria_sc.pack + euphoria_sc.dll）。
     * 这类汉化 EXE 本身只是个小加载器，真正的汉化数据在配套文件里；
     * 只把加载器 EXE 当启动配置读会报「文件加载失败」，然后就只能
     * 启动原版。识别出配套文件后，启动时按补丁方式加载。
     */
    fun companions(names: Collection<String>, patchExe: String): List<String> {
        val stem = patchExe.lowercase(Locale.ROOT).removeSuffix(".exe")
        return names.filter { name ->
            if (name.contains('/')) return@filter false
            val lower = name.lowercase(Locale.ROOT)
            val dot = lower.lastIndexOf('.')
            dot > 0 && lower.substring(0, dot) == stem &&
                lower.substring(dot) in setOf(".pack", ".dll", ".noa", ".ain")
        }.sorted()
    }

    /** 汉化 EXE 对应的原版 EXE（euphoria_sc.exe -> euphoria.exe），找不到返回 null。 */
    fun originalExe(names: Collection<String>, patchExe: String): String? {
        val base = analyze(patchExe)?.base?.takeIf { it.isNotEmpty() } ?: return null
        return names.firstOrNull { name ->
            !name.contains('/') && stemOf(name)?.let { normalize(it) } == normalize(base)
        }
    }

    /**
     * 汉化 EXE 对应的脚本文本编码提示：简体/通用为 `gbk`，繁体为 `big5`，
     * 不是汉化 EXE 返回 null。给 YU-RIS / BGI 这类不读 EXE、只认编码设置
     * 的运行时用：识别到汉化 EXE 且用户编码是 auto 时，按这个编码加载。
     */
    fun textEncoding(name: String): String? = when (analyze(name)?.kind) {
        Kind.TRADITIONAL -> "big5"
        Kind.SIMPLIFIED, Kind.GENERIC -> "gbk"
        null -> null
    }


    /** 汉化数据文件扩展名（各引擎的补丁包/脚本包）。 */
    private val PATCH_FILE_EXTS = setOf(
        ".ain", ".pack", ".noa", ".arc", ".ypf", ".dat", ".cpz", ".ald", ".fxf", ".xtx", ".xp3",
    )

    /** 已知汉化补丁目录：init2 是 SystemNNN 汉化脚本目录，其余按名字认。 */
    private val PATCH_DIR_NAMES = setOf(
        "init2", "patch", "patches", "chs", "cht", "cn", "zh", "zh-cn", "zh-tw",
        "汉化", "汉化补丁", "中文补丁", "简体", "繁体",
    )

    /**
     * 识别汉化数据文件（不只是汉化 EXE）：顶层带汉化标记的补丁包
     * （game_chs.ain / game_sc.pack / patch_chs.arc 等）和汉化补丁目录
     * （init2/、patch/、汉化补丁/，以 "目录名/" 表示）。很多汉化只给
     * 数据文件不给 EXE，以前这类完全不触发汉化加载。
     */
    fun patchFiles(names: Collection<String>): List<String> {
        val out = ArrayList<String>()
        for (name in names) {
            val lower = name.lowercase(Locale.ROOT)
            if (!name.contains('/')) {
                if (lower in PATCH_DIR_NAMES) {
                    out += "$name/"
                } else {
                    val dot = lower.lastIndexOf('.')
                    if (dot > 0 && lower.substring(dot) in PATCH_FILE_EXTS &&
                        analyze(lower.substring(0, dot) + ".exe") != null
                    ) {
                        out += name
                    }
                }
            } else {
                val dir = name.substringBefore('/').lowercase(Locale.ROOT)
                if (dir in PATCH_DIR_NAMES && out.none { it.equals("$dir/", true) }) {
                    out += name.substringBefore('/') + "/"
                }
                // SystemNNN 汉化补丁实测结构：init2/*.fxf（28 个脚本）+
                // SaDisticBlooD_chs.0110.exe。init2 里只要有 .fxf 就认定
                // 汉化脚本目录，启动时优先于原版 init/*.xtx。
                if (dir == "init2" && lower.endsWith(".fxf") &&
                    out.none { it.equals("init2/", true) }
                ) {
                    out += "init2/"
                }
            }
        }
        return out.distinct().sorted()
    }

    /** 汉化数据文件/目录的编码提示：繁体标记 big5，其余 gbk。 */
    fun patchFileEncoding(patchFile: String): String {
        val stem = patchFile.trimEnd('/').substringBeforeLast('.')
        return textEncoding(stem + ".exe") ?: "gbk"
    }

    /**
     * 从游戏目录顶层文件名里挑汉化启动 EXE；没有返回 null。
     * [names] 可以混有子目录路径和非 EXE 文件，只考虑顶层 .exe。
     */
    fun detect(names: Collection<String>): String? {
        val exes = names.filter { !it.contains('/') && it.lowercase(Locale.ROOT).endsWith(".exe") }
        val siblingBases = exes.mapNotNull { stemOf(it) }.map { normalize(it) }.toSet()
        return exes
            .mapNotNull { name -> analyze(name)?.let { name to it } }
            .sortedWith(candidateComparator(siblingBases))
            .firstOrNull()?.first
    }

    /** 启动 EXE 候选排序：汉化 EXE（新版本在前）排最前，其余按文件名。 */
    fun sortCandidates(exes: List<String>): List<String> {
        val siblingBases = exes.mapNotNull { stemOf(it) }.map { normalize(it) }.toSet()
        val analyses = exes.associateWith { analyze(it) }
        return exes.sortedWith { a, b ->
            val left = analyses[a]
            val right = analyses[b]
            when {
                left != null && right != null ->
                    candidateComparator(siblingBases).compare(a to left, b to right)
                left != null -> -1
                right != null -> 1
                else -> a.lowercase(Locale.ROOT).compareTo(b.lowercase(Locale.ROOT))
            }
        }
    }

    /**
     * 候选排序：与原版同名优先 → 标记强度 → 版本号高优先（自动算，
     * 没版本号按 0）→ 文件名。返回负数表示左边排前面。
     */
    private fun candidateComparator(siblingBases: Set<String>): Comparator<Pair<String, Analysis>> =
        Comparator { (nameA, a), (nameB, b) ->
            val matchA = if (a.base.isNotEmpty() && a.base in siblingBases) 1 else 0
            val matchB = if (b.base.isNotEmpty() && b.base in siblingBases) 1 else 0
            when {
                matchA != matchB -> matchB - matchA
                a.strength != b.strength -> b.strength - a.strength
                else -> {
                    val byVersion = compareVersions(b.version, a.version)
                    if (byVersion != 0) byVersion
                    else nameA.lowercase(Locale.ROOT).compareTo(nameB.lowercase(Locale.ROOT))
                }
            }
        }

    /** 版本号逐段比较，缺的段按 0：[1,10] > [1,2]，[110] > [1] > []。 */
    private fun compareVersions(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val diff = (a.getOrElse(i) { 0 }).compareTo(b.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }
        return 0
    }

    /** 顶层 .exe 的小写主名；不是顶层 .exe 返回 null。 */
    private fun stemOf(name: String): String? {
        if (name.contains('/') || name.contains('\\')) return null
        val lower = name.lowercase(Locale.ROOT)
        if (!lower.endsWith(".exe")) return null
        return lower.dropLast(4).takeIf { it.isNotEmpty() }
    }

    /** 名字归一化：分隔符统一成 _，方便与原版 EXE 对名。 */
    private fun normalize(stem: String): String =
        stem.split(TOKEN_SEPARATORS).filter { it.isNotEmpty() }.joinToString("_")

    private fun isExcluded(stem: String): Boolean {
        val tokens = stem.split(TOKEN_SEPARATORS).filter { it.isNotEmpty() }
        return tokens.any { it in EXCLUDED_TOKENS } || EXCLUDED_WORDS.any { it in stem }
    }

    /**
     * 分析一个文件名是不是汉化 EXE。找所有标记出现位置，取强度最高、
     * 版本号最新的那个；标记后面跟版本号、fix、final、版 等后缀都认。
     */
    private fun analyze(name: String): Analysis? {
        val stem = stemOf(name) ?: return null
        if (isExcluded(stem)) return null

        var best: Analysis? = null
        fun consider(candidate: Analysis) {
            val current = best
            if (current == null ||
                candidate.strength > current.strength ||
                (candidate.strength == current.strength &&
                    compareVersions(candidate.version, current.version) > 0)
            ) {
                best = candidate
            }
        }

        // 英文/拼音标记：chs、sc、gbk、zh-cn……
        for (marker in MARKERS) {
            var from = 0
            while (true) {
                val index = stem.indexOf(marker.text, from)
                if (index < 0) break
                from = index + 1
                val before = stem.getOrNull(index - 1)
                val afterIndex = index + marker.text.length
                val after = stem.getOrNull(afterIndex)
                // 前面：开头、分隔符、中文，或（强标记）直接粘在游戏名后。
                val beforeOk = before == null || !before.isAsciiLetterOrDigit() ||
                    (marker.allowAttached && before.isAsciiLetter())
                // 后面：结尾、分隔符、数字（版本号），或 v+数字（v2）。
                val afterOk = after == null || !after.isAsciiLetter() || after.isDigit() ||
                    (after == 'v' && stem.getOrNull(afterIndex + 1)?.isDigit() == true)
                if (!beforeOk || !afterOk) continue
                val suffix = stem.substring(afterIndex)
                val version = parseVersion(suffix)
                val base = normalize(stem.substring(0, index))
                consider(Analysis(marker.kind, marker.strength, version, base))
            }
        }

        // 中文标记：汉化、简体、繁中……后面可以跟「版」和版本号。
        for ((word, kind) in WORD_MARKERS) {
            var from = 0
            while (true) {
                val index = stem.indexOf(word, from)
                if (index < 0) break
                from = index + 1
                val suffix = stem.substring(index + word.length)
                    .removePrefix("版").removePrefix("补丁")
                val version = parseVersion(suffix)
                val base = normalize(stem.substring(0, index))
                consider(Analysis(kind, 95, version, base))
            }
        }

        return best
    }

    /** 从标记后面的后缀里抠版本号；没有数字返回空（按 0 算）。 */
    private fun parseVersion(suffix: String): List<Int> {
        val match = VERSION_AFTER_MARKER.find(suffix) ?: return emptyList()
        return match.groupValues[1]
            .split('.', '_', '-')
            .mapNotNull { it.toIntOrNull() }
    }

    private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z'
    private fun Char.isAsciiLetterOrDigit(): Boolean = isAsciiLetter() || isDigit()
}
