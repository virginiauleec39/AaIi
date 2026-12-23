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
 * - 文件名（去掉 .exe）按 `_`、`-`、`.`、空格、括号切成词元；
 * - 词元命中简体标记（chs / sc / gbk / gb2312 / zhs / cn / zh-cn 等）、
 *   繁体标记（cht / tc / big5 / zht / zh-tw 等）或通用标记
 *   （chinese / zh），或文件名里直接带「汉化 / 中文 / 简体 / 繁体 / 简中 / 繁中」，
 *   就认定为汉化启动文件。要求词元边界是为了避免把 `scene.exe`、
 *   `music.exe` 这类普通名字误判成带 sc 标记。
 * - 安装/卸载/配置类 EXE（setup / install / uninstall / config 等）即使
 *   带汉化标记也不选，它们不是游戏入口。
 * - 多个候选时优先选与原版 EXE 同名加标记的那个
 *   （`euphoria.exe` + `euphoria_sc.exe`），其次按标记强度、文件名排序，
 *   结果确定，不随目录枚举顺序变化。
 */
object ChinesePatchExe {

    /** 简体中文标记词元。 */
    private val SIMPLIFIED_TOKENS = setOf("chs", "sc", "gbk", "gb2312", "zhs", "cn")

    /** 繁体中文标记词元。 */
    private val TRADITIONAL_TOKENS = setOf("cht", "tc", "big5", "zht", "tw")

    /** 不区分简繁的中文标记词元。 */
    private val GENERIC_TOKENS = setOf("chinese", "zh")

    /** 文件名里直接出现的中文标记（不要求词元边界）。 */
    private val SIMPLIFIED_WORDS = listOf("汉化", "简体", "简中")
    private val TRADITIONAL_WORDS = listOf("繁体", "繁中")
    private val GENERIC_WORDS = listOf("中文")

    /** 不是游戏入口的 EXE：带这些词元的一律不自动选。 */
    private val EXCLUDED_TOKENS = setOf(
        "setup", "install", "installer", "uninstall", "uninstaller", "unins",
        "config", "settings", "update", "updater", "patcher",
    )
    private val EXCLUDED_WORDS = listOf("安装", "卸载")

    private val TOKEN_SEPARATORS = Regex("[_\\-.\\s\\[\\]()]+")

    /** [name] 是不是顶层的汉化启动 EXE（例如 `euphoria_sc.exe`）。 */
    fun isChinesePatchExe(name: String): Boolean = score(name) > 0

    /**
     * 汉化 EXE 对应的脚本文本编码提示：简体/通用为 `gbk`，繁体为 `big5`，
     * 不是汉化 EXE 返回 null。给 YU-RIS / BGI 这类不读 EXE、只认编码设置
     * 的运行时用：识别到汉化 EXE 且用户编码是 auto 时，按这个编码加载。
     */
    fun textEncoding(name: String): String? {
        val stem = stemOf(name) ?: return null
        val tokens = tokensOf(stem)
        if (isExcluded(stem, tokens)) return null
        return when {
            tokens.any { it in TRADITIONAL_TOKENS } ||
                TRADITIONAL_WORDS.any { it in stem } -> "big5"
            tokens.any { it in SIMPLIFIED_TOKENS || it in GENERIC_TOKENS } ||
                SIMPLIFIED_WORDS.any { it in stem } ||
                GENERIC_WORDS.any { it in stem } -> "gbk"
            else -> null
        }
    }

    /**
     * 从游戏目录顶层文件名里挑汉化启动 EXE；没有返回 null。
     * [names] 可以混有子目录路径和非 EXE 文件，只考虑顶层 .exe。
     */
    fun detect(names: Collection<String>): String? {
        val exes = names.filter { !it.contains('/') && it.lowercase(Locale.ROOT).endsWith(".exe") }
        val stems = exes.mapNotNull { stemOf(it) }.toSet()
        return exes
            .map { it to score(it, stems) }
            .filter { it.second > 0 }
            .sortedWith(
                compareByDescending<Pair<String, Int>> { it.second }
                    .thenBy { it.first.lowercase(Locale.ROOT) }
            )
            .firstOrNull()?.first
    }

    /** 启动 EXE 候选排序：汉化 EXE 排最前，其余按文件名。 */
    fun sortCandidates(exes: List<String>): List<String> {
        val stems = exes.mapNotNull { stemOf(it) }.toSet()
        return exes.sortedWith(
            compareByDescending<String> { score(it, stems) }
                .thenBy { it.lowercase(Locale.ROOT) }
        )
    }

    /** 顶层 .exe 的小写主名；不是顶层 .exe 返回 null。 */
    private fun stemOf(name: String): String? {
        if (name.contains('/') || name.contains('\\')) return null
        val lower = name.lowercase(Locale.ROOT)
        if (!lower.endsWith(".exe")) return null
        return lower.dropLast(4).takeIf { it.isNotEmpty() }
    }

    private fun tokensOf(stem: String): List<String> =
        stem.split(TOKEN_SEPARATORS).filter { it.isNotEmpty() }

    private fun isExcluded(stem: String, tokens: List<String>): Boolean =
        tokens.any { it in EXCLUDED_TOKENS } || EXCLUDED_WORDS.any { it in stem }

    /**
     * 汉化标记强度，0 = 不是汉化 EXE。[siblingStems] 是同目录其他 EXE 的
     * 主名集合：去掉汉化标记后能对上原版 EXE 的额外加分。
     */
    private fun score(name: String, siblingStems: Set<String> = emptySet()): Int {
        val stem = stemOf(name) ?: return 0
        val tokens = tokensOf(stem)
        if (isExcluded(stem, tokens)) return 0
        var score = when {
            tokens.any { it in SIMPLIFIED_TOKENS || it in TRADITIONAL_TOKENS } -> 100
            SIMPLIFIED_WORDS.any { it in stem } || TRADITIONAL_WORDS.any { it in stem } -> 90
            tokens.any { it in GENERIC_TOKENS } || GENERIC_WORDS.any { it in stem } -> 80
            else -> return 0
        }
        // euphoria_sc 去掉标记词元后是 euphoria，与原版 euphoria.exe 对得上。
        val base = tokens.filterNot {
            it in SIMPLIFIED_TOKENS || it in TRADITIONAL_TOKENS || it in GENERIC_TOKENS
        }.joinToString("_")
        if (base.isNotEmpty() && base != stem && base in siblingStems) score += 20
        return score
    }
}
