package io.entisgls.launcher.sdl

import java.util.Locale

/**
 * Detects Chinese-patched game executables.
 *
 * Many patches ship not as a separate patch package but as a patched EXE placed
 * next to the original in the game directory, e.g. `euphoria_sc.exe` or
 * `SaDisticBlooD_chs.exe`. The launch config embedded in that EXE (EGLS
 * IDR_COTOMI and similar) points at the patched scripts and assets, so
 * preferring it at launch loads the translation without the user having to
 * switch "launch EXE" on the details page.
 *
 * Rules (top-level file names only; file contents are never read):
 * - A marker may carry a version number or suffix; anything after the marker is
 *   accepted: `SaDisticBlooD_chs.0110.exe`, `game_chs0110.exe`,
 *   `game_chs_v2.exe`, `game_chs-1.10.exe`, `game_chs_fix.exe`,
 *   `game[chs].exe`, `gameCHS.exe`, `游戏汉化版.exe`, `game_简体中文.exe` etc.
 * - Simplified markers chs / sc / gbk / gb2312 / zhs / cn / zh-cn; traditional
 *   markers cht / tc / big5 / zht / zh-tw; generic markers chinese / zh; Chinese
 *   words 汉化 / 简体 / 简中 / 繁体 / 繁中 / 中文. Short markers (sc / tc / cn /
 *   tw) need a separator in front, so `scene.exe` and `music.exe` are not
 *   mistaken for patched executables.
 * - Setup/install/config EXEs (setup / install / uninstall / config etc.) are
 *   not picked even when they carry a marker; they are not game entry points.
 * - With several candidates: first the one whose name, after removing marker
 *   and version, matches the original EXE (`euphoria.exe` + `euphoria_sc.exe`);
 *   then by marker strength; then by version number descending, computed
 *   automatically (a missing version counts as 0, so `_chs.0110` > `_chs.0001`
 *   > `_chs`, and `_chs_v1.10` > `_chs_v1.2`); finally by file name so the
 *   result is stable.
 */
object ChinesePatchExe {

    private enum class Kind { SIMPLIFIED, TRADITIONAL, GENERIC }

    /** One marker: text, script kind, strength, and whether it may sit directly on the game name. */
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

    /** Chinese markers that appear directly in the name, no token boundary required. */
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

    /** EXEs that are not game entry points; never auto-selected when a token matches. */
    private val EXCLUDED_TOKENS = setOf(
        "setup", "install", "installer", "uninstall", "uninstaller", "unins",
        "config", "settings", "update", "updater", "patcher",
    )
    private val EXCLUDED_WORDS = listOf("安装", "卸载")

    private val TOKEN_SEPARATORS = Regex("[_\\-.\\s\\[\\]()]+")

    /**
     * Version number after a marker: separator, optional v/ver, digit groups.
     * `chs.0110` -> [110], `chs_v1.10` -> [1, 10], `chs2` -> [2],
     * no version -> empty (counts as 0).
     */
    private val VERSION_AFTER_MARKER =
        Regex("^[ _\\-.]*(?:ver|version|v)?[ _\\-.]*(\\d+(?:[._-]\\d+)*)")

    /** One detection result: simplified/traditional, strength, version, base name without the marker. */
    private data class Analysis(
        val kind: Kind,
        val strength: Int,
        val version: List<Int>,
        val base: String,
    )

    /** Is [name] a top-level Chinese-patched launch EXE (e.g. `euphoria_sc.exe`). */
    fun isChinesePatchExe(name: String): Boolean = analyze(name) != null

    /**
     * Companion patch files of a Chinese-patched EXE: same stem plus .pack / .dll /
     * .noa / .ain (euphoria_sc.exe + euphoria_sc.pack + euphoria_sc.dll). Such an EXE
     * is only a small loader and the real patch data lives in these files. Reading
     * just the loader EXE as the launch config fails with "file load failed", after
     * which the original EXE is all that can be launched. Once the companions are
     * known, launch loads the patch as a patch.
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

    /** Original EXE for a patched EXE (euphoria_sc.exe -> euphoria.exe), null when not found. */
    fun originalExe(names: Collection<String>, patchExe: String): String? {
        val base = analyze(patchExe)?.base?.takeIf { it.isNotEmpty() } ?: return null
        return names.firstOrNull { name ->
            !name.contains('/') && stemOf(name)?.let { normalize(it) } == normalize(base)
        }
    }

    /**
     * Script text encoding hint for a patched EXE: `gbk` for simplified or generic,
     * `big5` for traditional, null when it is not a patched EXE. Used by runtimes
     * such as YU-RIS / BGI that read an encoding setting rather than the EXE: with
     * a patched EXE detected and the user encoding set to auto, load with this.
     */
    fun textEncoding(name: String): String? = when (analyze(name)?.kind) {
        Kind.TRADITIONAL -> "big5"
        Kind.SIMPLIFIED, Kind.GENERIC -> "gbk"
        null -> null
    }


    /** Patch data file extensions (patch and script packages for the supported engines). */
    private val PATCH_FILE_EXTS = setOf(
        ".ain", ".pack", ".noa", ".arc", ".ypf", ".dat", ".cpz", ".ald", ".fxf", ".xtx", ".xp3",
    )

    /** Known patch directory names: init2 is the SystemNNN patch script directory, the rest match by name. */
    private val PATCH_DIR_NAMES = setOf(
        "init2", "patch", "patches", "chs", "cht", "cn", "zh", "zh-cn", "zh-tw",
        "汉化", "汉化补丁", "中文补丁", "简体", "繁体",
    )

    /**
     * Detects patch data files, not just patched EXEs: top-level patch packages
     * carrying a marker (game_chs.ain / game_sc.pack / patch_chs.arc etc.) and
     * patch directories (init2/, patch/, 汉化补丁/, represented as "dirname/").
     * Many patches ship data files without an EXE, and these used to trigger no
     * patch loading at all.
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
                // Real SystemNNN patch layout: init2/*.fxf (28 scripts) plus
                // SaDisticBlooD_chs.0110.exe. Any .fxf under init2 marks it as a
                // patch script directory, which takes priority over the original
                // init/*.xtx at launch.
                if (dir == "init2" && lower.endsWith(".fxf") &&
                    out.none { it.equals("init2/", true) }
                ) {
                    out += "init2/"
                }
            }
        }
        return out.distinct().sorted()
    }

    /** Encoding hint for a patch file or directory: big5 for traditional markers, gbk otherwise. */
    fun patchFileEncoding(patchFile: String): String {
        val stem = patchFile.trimEnd('/').substringBeforeLast('.')
        return textEncoding(stem + ".exe") ?: "gbk"
    }

    /**
     * Picks a Chinese-patched launch EXE from the top-level file names of the game
     * directory; null when there is none. [names] may contain subdirectory paths and
     * non-EXE files, only top-level .exe files are considered.
     */
    fun detect(names: Collection<String>): String? {
        val exes = names.filter { !it.contains('/') && it.lowercase(Locale.ROOT).endsWith(".exe") }
        val siblingBases = exes.mapNotNull { stemOf(it) }.map { normalize(it) }.toSet()
        return exes
            .mapNotNull { name -> analyze(name)?.let { name to it } }
            .sortedWith(candidateComparator(siblingBases))
            .firstOrNull()?.first
    }

    /** Launch EXE candidate order: patched EXEs first (newer version first), the rest by file name. */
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
     * Candidate order: same base as the original first, then marker strength, then
     * higher version (computed, missing counts as 0), then file name. A negative
     * result means the left one sorts first.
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

    /** Compare version segments, missing ones count as 0: [1,10] > [1,2], [110] > [1] > []. */
    private fun compareVersions(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val diff = (a.getOrElse(i) { 0 }).compareTo(b.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }
        return 0
    }

    /** Lowercase stem of a top-level .exe, null for anything else. */
    private fun stemOf(name: String): String? {
        if (name.contains('/') || name.contains('\\')) return null
        val lower = name.lowercase(Locale.ROOT)
        if (!lower.endsWith(".exe")) return null
        return lower.dropLast(4).takeIf { it.isNotEmpty() }
    }

    /** Name normalization: separators collapse to _, so a base can be matched against the original EXE. */
    private fun normalize(stem: String): String =
        stem.split(TOKEN_SEPARATORS).filter { it.isNotEmpty() }.joinToString("_")

    private fun isExcluded(stem: String): Boolean {
        val tokens = stem.split(TOKEN_SEPARATORS).filter { it.isNotEmpty() }
        return tokens.any { it in EXCLUDED_TOKENS } || EXCLUDED_WORDS.any { it in stem }
    }

    /**
     * Checks whether a file name is a patched EXE. Finds every marker occurrence and
     * takes the one with the highest strength and newest version; suffixes such as a
     * version number, fix, final or 版 after the marker are accepted.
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

        // Latin and pinyin markers: chs, sc, gbk, zh-cn...
        for (marker in MARKERS) {
            var from = 0
            while (true) {
                val index = stem.indexOf(marker.text, from)
                if (index < 0) break
                from = index + 1
                val before = stem.getOrNull(index - 1)
                val afterIndex = index + marker.text.length
                val after = stem.getOrNull(afterIndex)
                // Before: start of name, separator, a Chinese char, or (for strong markers)
                // glued directly onto the game name.
                val beforeOk = before == null || !before.isAsciiLetterOrDigit() ||
                    (marker.allowAttached && before.isAsciiLetter())
                // After: end of name, separator, digit (version), or v plus a digit (v2).
                val afterOk = after == null || !after.isAsciiLetter() || after.isDigit() ||
                    (after == 'v' && stem.getOrNull(afterIndex + 1)?.isDigit() == true)
                if (!beforeOk || !afterOk) continue
                val suffix = stem.substring(afterIndex)
                val version = parseVersion(suffix)
                val base = normalize(stem.substring(0, index))
                consider(Analysis(marker.kind, marker.strength, version, base))
            }
        }

        // Chinese markers: 汉化, 简体, 繁中... may be followed by 版 and a version number.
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

    /** Pulls the version number out of the suffix after a marker; empty when there are no digits (counts as 0). */
    private fun parseVersion(suffix: String): List<Int> {
        val match = VERSION_AFTER_MARKER.find(suffix) ?: return emptyList()
        return match.groupValues[1]
            .split('.', '_', '-')
            .mapNotNull { it.toIntOrNull() }
    }

    private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z'
    private fun Char.isAsciiLetterOrDigit(): Boolean = isAsciiLetter() || isDigit()
}
